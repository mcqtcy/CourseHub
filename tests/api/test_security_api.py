# -*- coding: utf-8 -*-
"""CourseHub 安全与权限接口自动化（pytest + requests）。

覆盖：未登录拦截（GET/POST）、登出后会话失效、登录 SQL 注入尝试、连续失败锁定、
教师访问管理员接口 403、申请参数防篡改与越权查询（sid/status 被忽略）、
存储型 XSS 转义、查询参数 SQL 注入无效、改密校验（原密码/强度）与敏感字段不外泄、
教师写接口跨课程归属越权 403（成绩增改删与课程更新）及已有成绩不允许删除。
前置同 test_enroll_approval_api.py：8081 测试实例已启动（验证码关闭），每个用例自清理。
"""
import re
import uuid

import pytest
import requests

pytestmark = pytest.mark.api

CAPTCHA = "0000"
ADMIN = ("admin", "123456")
STUDENT = ("20240001", "123456")
TEACHER_ML = ("T2024012", "123456")
CLEAN_CIDS = (9, 15)


def login(base_url, username, password):
    s = requests.Session()
    resp = s.post(base_url + "/login",
                  data={"username": username, "password": password, "captcha": CAPTCHA}, timeout=10)
    assert resp.status_code == 200, resp.text[:200]
    return s, resp.json()


def cleanup_student_data(session, base_url):
    mine = session.get(base_url + "/enroll/api/my", timeout=10)
    if mine.status_code == 200:
        for a in mine.json().get("list", []):
            if a.get("status") in ("PENDING", "DRAFT"):
                session.post(base_url + "/enroll/withdraw", params={"applyId": a["id"]}, timeout=10)
    for cid in CLEAN_CIDS:
        session.post(base_url + "/sc/drop", params={"cid": cid}, timeout=10)


def selected_count(html):
    m = re.search(r"已选课程（\s*(?:<[^>]+>)?\s*(\d+)", html)
    assert m, "未找到已选课程计数"
    return int(m.group(1))


def post_json(session, url, **kwargs):
    resp = session.post(url, timeout=15, **kwargs)
    assert resp.status_code == 200, (url, resp.status_code, resp.text[:200])
    return resp.json()


@pytest.fixture
def admin(base_url):
    s, data = login(base_url, *ADMIN)
    assert data.get("code") == 200, data
    return s


@pytest.fixture
def student(base_url):
    s, data = login(base_url, *STUDENT)
    assert data.get("code") == 200, data
    cleanup_student_data(s, base_url)
    yield s
    cleanup_student_data(s, base_url)


@pytest.fixture
def teacher_ml(base_url):
    s, data = login(base_url, *TEACHER_ML)
    assert data.get("code") == 200, data
    return s


def test_anonymous_requests_redirect_to_login(anon, base_url):
    get_paths = ("/enroll/my", "/enroll/api/my", "/enroll/pending", "/enroll/admin/config",
                 "/integration/outbox", "/integration/api/outbox", "/user/list",
                 "/sc/myCourses", "/log/operationList", "/account/changePassword")
    for path in get_paths:
        resp = anon.get(base_url + path, allow_redirects=False, timeout=10)
        assert resp.status_code in (302, 401, 403), (path, resp.status_code)
        if resp.status_code == 302:
            assert "/login" in resp.headers.get("Location", ""), (path, resp.headers.get("Location"))
    post_paths = ("/enroll/apply", "/enroll/approve", "/enroll/admin/config",
                  "/integration/dispatch", "/sc/enroll", "/account/changePassword")
    for path in post_paths:
        resp = anon.post(base_url + path, params={"cid": 9, "applyId": 1},
                         allow_redirects=False, timeout=10)
        assert resp.status_code in (302, 401, 403), (path, resp.status_code)
        if resp.status_code == 302:
            assert "/login" in resp.headers.get("Location", ""), (path, resp.headers.get("Location"))
        assert '"code":200' not in resp.text


def test_logout_invalidates_session(base_url):
    s, data = login(base_url, *STUDENT)
    assert data.get("code") == 200, data
    assert s.get(base_url + "/enroll/api/my", timeout=10).status_code == 200

    out = s.get(base_url + "/logout", allow_redirects=False, timeout=10)
    assert out.status_code == 302
    after = s.get(base_url + "/enroll/api/my", allow_redirects=False, timeout=10)
    assert after.status_code in (302, 401, 403), after.status_code
    if after.status_code == 302:
        assert "/login" in after.headers.get("Location", "")


def test_login_sql_injection_payload_rejected(base_url):
    tag = uuid.uuid4().hex[:6]
    attempts = (("admin' OR '1'='1' -- " + tag, "whatever"),
                ("nouser_" + tag, "' OR '1'='1"))
    for username, password in attempts:
        s = requests.Session()
        resp = s.post(base_url + "/login",
                      data={"username": username, "password": password, "captcha": CAPTCHA}, timeout=10)
        assert resp.status_code == 200
        data = resp.json()
        assert data.get("code") != 200, (username, data)
        home = s.get(base_url + "/home", allow_redirects=False, timeout=10)
        assert home.status_code in (302, 401, 403), (username, home.status_code)


def test_login_lockout_after_five_failures(base_url):
    uname = "lock_" + uuid.uuid4().hex[:8]
    s = requests.Session()
    for i in range(4):
        r = s.post(base_url + "/login",
                   data={"username": uname, "password": "bad-%d" % i, "captcha": CAPTCHA},
                   timeout=10).json()
        assert r["code"] == 500 and "剩余" in r["msg"], r
    fifth = s.post(base_url + "/login",
                   data={"username": uname, "password": "bad-5", "captcha": CAPTCHA}, timeout=10).json()
    assert fifth["code"] == 429 and "锁定" in fifth["msg"], fifth
    later = s.post(base_url + "/login",
                   data={"username": uname, "password": "bad-6", "captcha": CAPTCHA}, timeout=10).json()
    assert later["code"] == 429 and "锁定" in later["msg"], later

    # 锁定只作用于该账号，其他账号仍可正常登录
    _, data = login(base_url, *STUDENT)
    assert data.get("code") == 200, data


def test_teacher_blocked_from_admin_only_endpoints(teacher_ml, admin, base_url):
    for path in ("/enroll/admin/config", "/integration/outbox", "/integration/api/outbox",
                 "/user/list", "/log/operationList"):
        resp = teacher_ml.get(base_url + path, timeout=10)
        assert resp.status_code == 403, (path, resp.status_code)
    blocked_post = teacher_ml.post(base_url + "/enroll/admin/config",
                                   data={"enroll.approval.required": "1"}, timeout=10)
    assert blocked_post.status_code == 403
    for path in ("/integration/retry", "/integration/dispatch"):
        resp = teacher_ml.post(base_url + path, params={"id": 1}, timeout=10)
        assert resp.status_code == 403, (path, resp.status_code)

    # 教师本岗的审批页仍可访问；管理员配置页正常
    assert teacher_ml.get(base_url + "/enroll/pending", timeout=10).status_code == 200
    assert admin.get(base_url + "/enroll/admin/config", timeout=10).status_code == 200
    assert admin.get(base_url + "/integration/outbox", timeout=10).status_code == 200


def test_apply_params_tampering_ignored_and_own_scope(student, base_url):
    assert selected_count(student.get(base_url + "/sc/myCourses", timeout=10).text) == 4
    r = post_json(student, base_url + "/enroll/apply", params={
        "cid": 9, "reason": "参数防篡改验证",
        "status": "APPROVED", "sid": 999, "reviewerId": 1, "role": "admin",
    })
    assert r["code"] == 200 and r["status"] == "PENDING", r
    apply_id = r["applyId"]

    # 传入 sid=999 查“我的申请”：仍只返回本人数据，且状态未被参数篡改为 APPROVED
    mine = student.get(base_url + "/enroll/api/my", params={"sid": 999}, timeout=10).json()["list"]
    row = next(a for a in mine if a["id"] == apply_id)
    own_sid = row.get("sid")
    assert own_sid not in (None, 999), row
    assert row["status"] == "PENDING", row
    assert all(a.get("sid") == own_sid for a in mine), mine

    # 传入别人的 sid 看课程列表：仍只返回本人已选课程，选课数未因参数变化
    courses = student.get(base_url + "/sc/myCourses", params={"sid": 999}, timeout=10)
    assert courses.status_code == 200
    assert selected_count(courses.text) == 4
    assert "Java程序设计" in courses.text


def test_stored_xss_reason_is_escaped(student, teacher_ml, base_url):
    payload = "<img src=x onerror=alert(1)>"
    r = post_json(student, base_url + "/enroll/apply", params={"cid": 9, "reason": payload})
    assert r["code"] == 200, r

    my_page = student.get(base_url + "/enroll/my", timeout=10)
    assert my_page.status_code == 200
    assert payload not in my_page.text and "<img src=x" not in my_page.text
    assert "&lt;img src=x onerror=alert(1)&gt;" in my_page.text

    pending = teacher_ml.get(base_url + "/enroll/pending", params={"status": "PENDING"}, timeout=10)
    assert pending.status_code == 200
    assert payload not in pending.text and "<img src=x" not in pending.text
    assert "&lt;img src=x onerror=alert(1)&gt;" in pending.text


def test_search_sql_injection_is_inert(teacher_ml, admin, base_url):
    payload = "' OR '1'='1"
    zero = re.compile(r"共\s*<b>\s*0\s*</b>\s*条")
    for session in (teacher_ml, admin):
        resp = session.get(base_url + "/sc/list", params={"sName": payload}, timeout=10)
        assert resp.status_code == 200, resp.status_code
        text = resp.text
        assert zero.search(text), "注入串被当成查询条件生效（未返回 0 条）"
        assert "BadSqlGrammarException" not in text and "SQLSyntaxErrorException" not in text


def test_change_password_checks_old_password_and_strength(student, base_url):
    wrong = post_json(student, base_url + "/account/changePassword",
                      data={"oldPassword": "wrong-old", "newPassword": "NewPass123",
                            "confirmPassword": "NewPass123"})
    assert wrong["code"] == 500 and "原密码错误" in wrong["msg"], wrong
    weak = post_json(student, base_url + "/account/changePassword",
                     data={"oldPassword": "123456", "newPassword": "123", "confirmPassword": "123"})
    assert weak["code"] == 500 and "6 位" in weak["msg"], weak
    # 原密码仍可正常登录，说明两次失败尝试都未改动密码
    _, data = login(base_url, *STUDENT)
    assert data.get("code") == 200, data


def test_sensitive_fields_not_exposed(student, admin, base_url):
    mine = student.get(base_url + "/enroll/api/my", timeout=10).text
    outbox = admin.get(base_url + "/integration/api/outbox", timeout=10).text
    for text in (mine, outbox):
        low = text.lower()
        for word in ("password", "salt", "secret"):
            assert word not in low, (word, text[:200])


# ===== 教师课程归属校验（P0-2）：T2024012 教 cid=9/13，cid=1 属 T2024001 =====
def _score_1_java(admin, base_url):
    """管理员视角查学生 1 的 Java 程序设计成绩，确认跨教师写操作未改动数据。"""
    resp = admin.get(base_url + "/sc/list", params={"sName": "冯明", "cname": "Java程序设计"}, timeout=10)
    assert resp.status_code == 200
    return resp.text


def test_teacher_cannot_add_score_for_other_teacher_course(teacher_ml, admin, base_url):
    before = _score_1_java(admin, base_url)
    assert "73.0" in before
    resp = teacher_ml.post(base_url + "/sc/add",
                           data={"sid": 1, "cid": 1, "score": 88.5}, timeout=10)
    assert resp.status_code == 403, (resp.status_code, resp.text[:200])
    assert "73.0" in _score_1_java(admin, base_url)


def test_teacher_cannot_update_score_for_other_teacher_course(teacher_ml, admin, base_url):
    before = _score_1_java(admin, base_url)
    assert "73.0" in before
    resp = teacher_ml.post(base_url + "/sc/update",
                           data={"sid": 1, "cid": 1, "score": 99.9}, timeout=10)
    assert resp.status_code == 403, (resp.status_code, resp.text[:200])
    assert "73.0" in _score_1_java(admin, base_url)


def test_teacher_cannot_delete_score_for_other_teacher_course(teacher_ml, admin, base_url):
    before = _score_1_java(admin, base_url)
    assert "73.0" in before
    # 跨教师删除：403 归属拦截
    resp = teacher_ml.get(base_url + "/sc/delete", params={"sid": 1, "cid": 1}, timeout=10)
    assert resp.status_code == 403, (resp.status_code, resp.text[:200])
    # 本教师删除已有成绩：复用 drop() 的「已有成绩不允许删」规则，409 拒绝
    teacher_java, _ = login(base_url, "T2024001", "123456")
    conflict = teacher_java.get(base_url + "/sc/delete", params={"sid": 1, "cid": 1}, timeout=10)
    assert conflict.status_code == 409, (conflict.status_code, conflict.text[:200])
    assert "73.0" in _score_1_java(admin, base_url)


def test_teacher_cannot_update_other_teacher_course(teacher_ml, base_url):
    other_form = {
        "cid": 1, "cname": "Java程序设计", "credit": "4.0", "tid": 1,
        "dayOfWeek": 1, "startSection": 1, "endSection": 2, "capacity": 50,
    }
    resp = teacher_ml.post(base_url + "/course/update", data=other_form, timeout=10)
    assert resp.status_code == 403, (resp.status_code, resp.text[:200])
    # 教师更新本人课程仍放行
    own_form = dict(other_form, cid=9, cname="机器学习导论", credit="3.0", tid=12,
                    dayOfWeek=5, startSection=1, endSection=2)
    allowed = teacher_ml.post(base_url + "/course/update", data=own_form, timeout=10)
    assert allowed.status_code == 200, (allowed.status_code, allowed.text[:200])
