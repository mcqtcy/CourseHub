# -*- coding: utf-8 -*-
"""CourseHub 接口自动化测试（pytest + requests）。

覆盖认证、权限、选课/退课/冲突、成绩校验、GPA 成绩单与并发选课。
每个用例独立清理测试选课数据（cid 9/15），保证可重复执行。
"""
import re
import threading
import uuid

import pytest
import requests

pytestmark = pytest.mark.api


def _json_post(session, url, **kwargs):
    resp = session.post(url, timeout=10, **kwargs)
    assert resp.status_code == 200, resp.text[:200]
    return resp.json()


def selected_count(html):
    m = re.search(r"已选课程（\s*(?:<[^>]+>)?\s*(\d+)", html)
    assert m, "未找到已选课程计数"
    return int(m.group(1))


def test_unauthenticated_redirects_to_login(anon, base_url):
    resp = anon.get(base_url + "/sc/myCourses", allow_redirects=False, timeout=10)
    assert resp.status_code in (302, 401, 403)
    if resp.status_code == 302:
        assert "/login" in resp.headers.get("Location", "")


def test_login_rejects_unknown_user(anon, base_url):
    username = "api_unknown_" + uuid.uuid4().hex[:8]
    data = _json_post(
        anon,
        base_url + "/login",
        data={"username": username, "password": "wrong", "captcha": "0000"},
    )
    assert data["code"] != 200
    assert "密码错误" in data["msg"] or "锁定" in data["msg"]


def test_student_login_and_home(student, base_url):
    home = student.get(base_url + "/home", timeout=10)
    assert home.status_code == 200
    assert "冯明" in home.text


def test_student_forbidden_admin_pages(student, base_url):
    for path in ("/student/list", "/teacher/list", "/sc/add", "/log/operationList"):
        resp = student.get(base_url + path, timeout=10)
        assert resp.status_code == 403, (path, resp.status_code)


def test_student_cannot_batch_input_score(student, base_url):
    # 学生无 /sc/batchInput 菜单权限，被 MenuAuthorizationFilter 直接拦截为 403
    resp = student.post(
        base_url + "/sc/batchInput",
        params={"cid": 1, "lines": "1,90"},
        timeout=10,
    )
    assert resp.status_code == 403
    assert "403 没有权限" in resp.text


def test_my_courses_and_report(student, base_url):
    courses = student.get(base_url + "/sc/myCourses", timeout=10)
    assert courses.status_code == 200
    assert selected_count(courses.text) == 4
    assert "Java程序设计" in courses.text
    assert "已出成绩不可退" in courses.text

    report = student.get(base_url + "/sc/report", timeout=10)
    assert report.status_code == 200
    for kw in ("加权均分", "平均绩点 GPA", "已修学分", "年级排名", "Java程序设计"):
        assert kw in report.text, kw


def test_enroll_conflict_and_drop_flow(student, base_url):
    first = _json_post(student, base_url + "/sc/enroll", params={"cid": 9})
    assert first["code"] == 200, first

    after = student.get(base_url + "/sc/myCourses", timeout=10)
    assert selected_count(after.text) == 5
    assert "机器学习导论" in after.text

    conflict = _json_post(student, base_url + "/sc/enroll", params={"cid": 15})
    assert conflict["code"] == 409, conflict
    assert "选课时间冲突" in conflict["msg"]

    dropped = _json_post(student, base_url + "/sc/drop", params={"cid": 9})
    assert dropped["code"] == 200, dropped
    final_page = student.get(base_url + "/sc/myCourses", timeout=10)
    assert selected_count(final_page.text) == 4


def test_repeat_enroll_same_course_is_idempotent(student, base_url):
    assert _json_post(student, base_url + "/sc/enroll", params={"cid": 9})["code"] == 200
    again = _json_post(student, base_url + "/sc/enroll", params={"cid": 9})
    assert again["code"] == 500
    assert "已选过" in again["msg"]


def test_enroll_nonexistent_course(student, base_url):
    data = _json_post(student, base_url + "/sc/enroll", params={"cid": 99999})
    assert data["code"] == 500
    assert "课程不存在" in data["msg"]


def test_drop_scored_course_forbidden(student, base_url):
    data = _json_post(student, base_url + "/sc/drop", params={"cid": 1})
    assert data["code"] == 500
    assert "已有成绩不可退" in data["msg"]


def test_concurrent_duplicate_enroll_only_one_succeeds(student, base_url):
    results = []
    barrier = threading.Barrier(5)

    def worker():
        barrier.wait(timeout=5)
        try:
            resp = requests.post(
                base_url + "/sc/enroll",
                params={"cid": 9},
                cookies=student.cookies,
                timeout=15,
            )
            results.append((resp.status_code, resp.json()))
        except Exception as e:  # noqa: BLE001
            results.append((0, {"error": str(e)}))

    threads = [threading.Thread(target=worker) for _ in range(5)]
    for t in threads:
        t.start()
    for t in threads:
        t.join(timeout=20)

    assert len(results) == 5
    assert all(status == 200 for status, _ in results), results
    codes = [body.get("code") for _, body in results]
    assert codes.count(200) == 1, codes
    assert all(c in (200, 500) for c in codes), codes
    page = student.get(base_url + "/sc/myCourses", timeout=10)
    assert selected_count(page.text) == 5


def test_concurrent_conflicting_enroll_only_one_wins(student, base_url):
    results = {}
    barrier = threading.Barrier(2)

    def worker(cid):
        barrier.wait(timeout=5)
        try:
            resp = requests.post(
                base_url + "/sc/enroll",
                params={"cid": cid},
                cookies=student.cookies,
                timeout=15,
            )
            results[cid] = (resp.status_code, resp.json())
        except Exception as e:  # noqa: BLE001
            results[cid] = (0, {"error": str(e)})

    t9 = threading.Thread(target=worker, args=(9,))
    t15 = threading.Thread(target=worker, args=(15,))
    t9.start()
    t15.start()
    t9.join(timeout=20)
    t15.join(timeout=20)

    assert set(results) == {9, 15}
    assert all(status == 200 for status, _ in results.values()), results
    codes = sorted(body.get("code") for _, body in results.values())
    assert codes == [200, 409], results
    page = student.get(base_url + "/sc/myCourses", timeout=10)
    assert selected_count(page.text) == 5


def test_teacher_score_view_and_batch_input_validation(teacher, base_url):
    page = teacher.get(base_url + "/sc/list", params={"sName": "冯明"}, timeout=10)
    assert page.status_code == 200
    assert "冯明" in page.text and "Java程序设计" in page.text

    # 分数越界被跳过，不修改数据库
    invalid = _json_post(
        teacher,
        base_url + "/sc/batchInput",
        params={"cid": 1, "lines": "1,120\nbad-line"},
    )
    assert invalid["code"] == 200
    assert invalid["added"] == 0 and invalid["updated"] == 0
    assert len(invalid["errors"]) == 2

    # cid=2 由李老师任教，张教授越权录入应被 403 拦截
    forbidden = _json_post(
        teacher,
        base_url + "/sc/batchInput",
        params={"cid": 2, "lines": "1,90"},
    )
    assert forbidden["code"] == 403
    assert "越权拦截" in forbidden["msg"]
