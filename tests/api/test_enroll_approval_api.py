# -*- coding: utf-8 -*-
"""CourseHub 选课申请审批 / 客户化配置 / 集成 outbox 接口自动化（pytest + requests）。

覆盖：申请-教师审批-落选课、重复申请拦截、草稿提交、驳回、并发重复审批只生效一次、
越权审批拦截、审批模式开关、时间窗/门数上限即时生效、冲突校验开关、outbox 记录与管理员页面权限。
前置：测试实例（8081）已启动并执行过启动迁移；每个用例前后恢复默认配置并清理 cid 9/15 数据。
"""
import re
import threading

import pytest
import requests

pytestmark = pytest.mark.api

CAPTCHA = "0000"
ADMIN = ("admin", "123456")
STUDENT = ("20240001", "123456")
TEACHER_ML = ("T2024012", "123456")   # 孙老师，教 cid=9 机器学习导论
TEACHER_OTHER = ("T2024001", "123456")  # 张教授，不教 cid=9
CLEAN_CIDS = (9, 15)

DEFAULT_CONFIG = {
    "enroll.conflict_check.enabled": "1",
    "enroll.window.start": "",
    "enroll.window.end": "",
    "enroll.max_courses": "0",
    "enroll.approval.required": "0",
}


def login(base_url, username, password):
    s = requests.Session()
    resp = s.post(base_url + "/login",
                  data={"username": username, "password": password, "captcha": CAPTCHA}, timeout=10)
    assert resp.status_code == 200, resp.text[:200]
    data = resp.json()
    assert data.get("code") == 200, data
    return s


def selected_count(html):
    m = re.search(r"已选课程（\s*(?:<[^>]+>)?\s*(\d+)", html)
    assert m, "未找到已选课程计数"
    return int(m.group(1))


def post_json(session, url, **kwargs):
    resp = session.post(url, timeout=15, **kwargs)
    assert resp.status_code == 200, (url, resp.status_code, resp.text[:200])
    return resp.json()


def set_config(admin, base_url, **overrides):
    cfg = dict(DEFAULT_CONFIG)
    cfg.update(overrides)
    data = post_json(admin, base_url + "/enroll/admin/config", data=cfg)
    assert data["code"] == 200, data
    return data


def cleanup_student_data(student, base_url):
    mine = student.get(base_url + "/enroll/api/my", timeout=10).json()
    for a in mine.get("list", []):
        if a.get("status") in ("PENDING", "DRAFT"):
            student.post(base_url + "/enroll/withdraw", params={"applyId": a["id"]}, timeout=10)
    for cid in CLEAN_CIDS:
        student.post(base_url + "/sc/drop", params={"cid": cid}, timeout=10)


@pytest.fixture
def admin(base_url):
    return login(base_url, *ADMIN)


@pytest.fixture
def student(base_url):
    s = login(base_url, *STUDENT)
    cleanup_student_data(s, base_url)
    yield s
    cleanup_student_data(s, base_url)


@pytest.fixture
def teacher_ml(base_url):
    return login(base_url, *TEACHER_ML)


@pytest.fixture
def teacher_other(base_url):
    return login(base_url, *TEACHER_OTHER)


@pytest.fixture
def clean_config(admin, base_url):
    set_config(admin, base_url)
    yield
    set_config(admin, base_url)


@pytest.fixture
def outbox_items(admin, base_url):
    return admin.get(base_url + "/integration/api/outbox", timeout=10).json()["items"]


def apply_for(student, base_url, cid, reason="选课申请"):
    return post_json(student, base_url + "/enroll/apply", params={"cid": cid, "reason": reason})


def test_apply_then_teacher_approve_enrolls_and_logs(admin, student, teacher_ml, teacher_other, base_url,
                                                      clean_config):
    r = apply_for(student, base_url, 9, "想学机器学习")
    assert r["code"] == 200, r
    apply_id = r["applyId"]
    assert r["status"] == "PENDING"

    mine = student.get(base_url + "/enroll/api/my", timeout=10).json()["list"]
    row = next(a for a in mine if a["id"] == apply_id)
    assert row["status"] == "PENDING" and row["cid"] == 9

    # 审批页：任课教师能看到申请；非任课教师看不到该课程的申请
    page_ml = teacher_ml.get(base_url + "/enroll/pending", params={"status": "PENDING"}, timeout=10)
    assert page_ml.status_code == 200
    assert "冯明" in page_ml.text and "机器学习导论" in page_ml.text
    page_other = teacher_other.get(base_url + "/enroll/pending", params={"status": "PENDING"}, timeout=10)
    assert page_other.status_code == 200
    assert "机器学习导论" not in page_other.text

    approved = post_json(teacher_ml, base_url + "/enroll/approve",
                         params={"applyId": apply_id, "comment": "同意"})
    assert approved["code"] == 200 and approved["status"] == "APPROVED", approved

    courses = student.get(base_url + "/sc/myCourses", timeout=10).text
    assert selected_count(courses) == 5
    assert "机器学习导论" in courses

    # 审批日志：SUBMIT → APPROVE，审批人记为教师姓名
    logs = teacher_ml.get(base_url + "/enroll/pending/logs", params={"applyId": apply_id}, timeout=10).json()["list"]
    assert [x["action"] for x in logs] == ["SUBMIT", "APPROVE"], logs
    assert logs[-1]["toStatus"] == "APPROVED" and logs[-1]["operatorName"] == "孙老师"

    # 审批结果同事务写入 outbox，幂等键为 ENROLL_APPROVED:{applyId}
    items = admin.get(base_url + "/integration/api/outbox", timeout=10).json()["items"]
    ob = next(o for o in items if o["eventId"] == "ENROLL_APPROVED:%d" % apply_id)
    assert ob["eventType"] == "ENROLL_APPROVED"
    assert '"applyId":%d' % apply_id in ob["payload"] and '"status":"APPROVED"' in ob["payload"]
    assert ob["status"] in ("PENDING", "SENT", "DEAD")


def test_duplicate_pending_rejected_and_withdraw_allows_reapply(student, base_url, clean_config):
    first = apply_for(student, base_url, 9)
    assert first["code"] == 200
    dup = apply_for(student, base_url, 9)
    assert dup["code"] == 409 and "待处理" in dup["msg"], dup

    w = post_json(student, base_url + "/enroll/withdraw", params={"applyId": first["applyId"]})
    assert w["code"] == 200 and w["status"] == "WITHDRAWN", w

    mine = student.get(base_url + "/enroll/api/my", timeout=10).json()["list"]
    assert next(a for a in mine if a["id"] == first["applyId"])["status"] == "WITHDRAWN"

    again = apply_for(student, base_url, 9, "撤回后重新申请")
    assert again["code"] == 200 and again["applyId"] != first["applyId"]


def test_draft_then_submit_and_admin_approve(student, admin, base_url, clean_config):
    d = post_json(student, base_url + "/enroll/draft", params={"cid": 9, "reason": "先存草稿"})
    assert d["code"] == 200 and d["status"] == "DRAFT", d
    draft_id = d["applyId"]

    # 草稿也占用待处理名额，直接再提交申请应被拒
    dup = apply_for(student, base_url, 9)
    assert dup["code"] == 409, dup
    # 草稿未提交时不能审批
    early = post_json(admin, base_url + "/enroll/approve", params={"applyId": draft_id})
    assert early["code"] == 409, early

    s = post_json(student, base_url + "/enroll/submitDraft", params={"applyId": draft_id})
    assert s["code"] == 200 and s["status"] == "PENDING", s

    ok = post_json(admin, base_url + "/enroll/approve", params={"applyId": draft_id, "comment": "管理员通过"})
    assert ok["code"] == 200 and ok["status"] == "APPROVED", ok
    assert selected_count(student.get(base_url + "/sc/myCourses", timeout=10).text) == 5


def test_reject_does_not_enroll_and_writes_outbox(student, teacher_ml, admin, base_url, clean_config):
    r = apply_for(student, base_url, 9)
    apply_id = r["applyId"]
    rej = post_json(teacher_ml, base_url + "/enroll/reject",
                    params={"applyId": apply_id, "comment": "本学期名额已满"})
    assert rej["code"] == 200 and rej["status"] == "REJECTED", rej

    mine = student.get(base_url + "/enroll/api/my", timeout=10).json()["list"]
    row = next(a for a in mine if a["id"] == apply_id)
    assert row["status"] == "REJECTED" and row["reviewComment"] == "本学期名额已满"
    assert selected_count(student.get(base_url + "/sc/myCourses", timeout=10).text) == 4

    items = admin.get(base_url + "/integration/api/outbox", timeout=10).json()["items"]
    ob = next(o for o in items if o["eventId"] == "ENROLL_REJECTED:%d" % apply_id)
    assert ob["eventType"] == "ENROLL_REJECTED"
    assert "本学期名额已满" in ob["payload"]

    # 已终结的申请单不能再审批或撤回
    again = post_json(teacher_ml, base_url + "/enroll/approve", params={"applyId": apply_id})
    assert again["code"] == 409, again
    w = post_json(student, base_url + "/enroll/withdraw", params={"applyId": apply_id})
    assert w["code"] == 409, w


def test_concurrent_approve_only_one_effective(student, teacher_ml, admin, base_url, clean_config):
    apply_id = apply_for(student, base_url, 9)["applyId"]
    barrier = threading.Barrier(2)
    results = []

    def worker():
        barrier.wait(timeout=5)
        try:
            resp = requests.post(base_url + "/enroll/approve",
                                 params={"applyId": apply_id, "comment": "并发通过"},
                                 cookies=teacher_ml.cookies, timeout=15)
            results.append((resp.status_code, resp.json()))
        except Exception as e:  # noqa: BLE001
            results.append((0, {"error": str(e)}))

    threads = [threading.Thread(target=worker) for _ in range(2)]
    for t in threads:
        t.start()
    for t in threads:
        t.join(timeout=20)

    assert len(results) == 2 and all(st == 200 for st, _ in results), results
    codes = sorted(body.get("code") for _, body in results)
    assert codes == [200, 409], results
    assert selected_count(student.get(base_url + "/sc/myCourses", timeout=10).text) == 5

    logs = teacher_ml.get(base_url + "/enroll/pending/logs", params={"applyId": apply_id}, timeout=10).json()["list"]
    assert [x["action"] for x in logs].count("APPROVE") == 1, logs
    items = admin.get(base_url + "/integration/api/outbox", timeout=10).json()["items"]
    assert sum(1 for o in items if o["eventId"] == "ENROLL_APPROVED:%d" % apply_id) == 1


def test_other_teacher_and_student_cannot_approve(student, teacher_other, teacher_ml, base_url, clean_config):
    apply_id = apply_for(student, base_url, 9)["applyId"]

    denied = post_json(teacher_other, base_url + "/enroll/approve", params={"applyId": apply_id})
    assert denied["code"] == 403 and "越权" in denied["msg"], denied

    # 学生没有 /enroll/approve 的写权限，被 MenuAuthorizationFilter 直接拦截为 403
    blocked = student.post(base_url + "/enroll/approve", params={"applyId": apply_id}, timeout=10)
    assert blocked.status_code == 403
    resp = student.get(base_url + "/enroll/pending", timeout=10)
    assert resp.status_code == 403

    # 被越权尝试后申请单仍是 PENDING，任课教师可正常通过
    mine = student.get(base_url + "/enroll/api/my", timeout=10).json()["list"]
    assert next(a for a in mine if a["id"] == apply_id)["status"] == "PENDING"
    ok = post_json(teacher_ml, base_url + "/enroll/approve", params={"applyId": apply_id})
    assert ok["code"] == 200 and ok["status"] == "APPROVED", ok


def test_approval_mode_blocks_direct_enroll(student, admin, teacher_ml, base_url, clean_config):
    set_config(admin, base_url, **{"enroll.approval.required": "1"})

    direct = post_json(student, base_url + "/sc/enroll", params={"cid": 9})
    assert direct["code"] == 409 and "审批" in direct["msg"], direct
    assert selected_count(student.get(base_url + "/sc/myCourses", timeout=10).text) == 4

    apply_id = apply_for(student, base_url, 9)["applyId"]
    ok = post_json(teacher_ml, base_url + "/enroll/approve", params={"applyId": apply_id})
    assert ok["code"] == 200 and ok["status"] == "APPROVED", ok
    assert selected_count(student.get(base_url + "/sc/myCourses", timeout=10).text) == 5

    # 关闭审批模式后恢复直接选课（先退掉 cid 9 再测）
    post_json(student, base_url + "/sc/drop", params={"cid": 9})
    set_config(admin, base_url, **{"enroll.approval.required": "0"})
    again = post_json(student, base_url + "/sc/enroll", params={"cid": 9})
    assert again["code"] == 200, again


def test_window_max_courses_and_invalid_config(student, admin, base_url, clean_config):
    set_config(admin, base_url, **{
        "enroll.window.start": "2099-01-01 00:00:00",
        "enroll.window.end": "2099-12-31 23:59:59",
    })
    closed = post_json(student, base_url + "/sc/enroll", params={"cid": 9})
    assert closed["code"] == 409 and "时间窗" in closed["msg"], closed

    set_config(admin, base_url, **{"enroll.max_courses": "4"})
    limited = post_json(student, base_url + "/sc/enroll", params={"cid": 9})
    assert limited["code"] == 409 and "上限" in limited["msg"], limited

    bad = post_json(admin, base_url + "/enroll/admin/config", data={
        "enroll.window.start": "2099-12-31 00:00:00",
        "enroll.window.end": "2099-01-01 00:00:00",
    })
    assert bad["code"] == 400 and "不能早于" in bad["msg"], bad

    set_config(admin, base_url)
    ok = post_json(student, base_url + "/sc/enroll", params={"cid": 9})
    assert ok["code"] == 200, ok


def test_conflict_check_toggle(student, admin, base_url, clean_config):
    set_config(admin, base_url, **{"enroll.conflict_check.enabled": "0"})
    assert post_json(student, base_url + "/sc/enroll", params={"cid": 9})["code"] == 200
    # cid 15 线性代数与 cid 9 机器学习导论同一时段（周五 1-2 节）：关闭校验时可选上
    second = post_json(student, base_url + "/sc/enroll", params={"cid": 15})
    assert second["code"] == 200, second
    assert selected_count(student.get(base_url + "/sc/myCourses", timeout=10).text) == 6

    cleanup_student_data(student, base_url)
    set_config(admin, base_url, **{"enroll.conflict_check.enabled": "1"})
    assert post_json(student, base_url + "/sc/enroll", params={"cid": 9})["code"] == 200
    conflict = post_json(student, base_url + "/sc/enroll", params={"cid": 15})
    assert conflict["code"] == 409 and "冲突" in conflict["msg"], conflict


def test_integration_outbox_access_and_pages(student, teacher_ml, admin, base_url, clean_config):
    assert student.get(base_url + "/integration/api/outbox", timeout=10).status_code == 403
    assert teacher_ml.get(base_url + "/integration/api/outbox", timeout=10).status_code == 403
    assert student.get(base_url + "/enroll/admin/config", timeout=10).status_code == 403

    data = admin.get(base_url + "/integration/api/outbox", timeout=10).json()
    assert data["code"] == 200
    for key in ("PENDING", "SENT", "DEAD", "total"):
        assert key in data["summary"], data["summary"]
    assert isinstance(data["items"], list)

    page = admin.get(base_url + "/integration/outbox", timeout=10)
    assert page.status_code == 200 and "集成对账" in page.text
    cfg_page = admin.get(base_url + "/enroll/admin/config", timeout=10)
    assert cfg_page.status_code == 200 and "业务规则配置" in cfg_page.text
    my_page = student.get(base_url + "/enroll/my", timeout=10)
    assert my_page.status_code == 200 and "我的选课申请" in my_page.text

    dispatched = post_json(admin, base_url + "/integration/dispatch")
    assert dispatched["code"] == 200 and isinstance(dispatched["processed"], int), dispatched
