# -*- coding: utf-8 -*-
"""课程容量与防超卖接口测试（pytest + requests）。

用 10 个种子学生并发抢 cid=9 机器学习导论的 3 个名额：
- 恰好 3 个选课成功，其余 7 个返回 409「课程容量已满」
- 不允许出现 500 或第 4 个成功
用例前后都清理这 10 个学生的 cid=9 选课，并把容量恢复为 50。
"""
import threading

import pytest
import requests

pytestmark = pytest.mark.api

CAPTCHA = "0000"
CID = 9
TEACHER_9 = ("T2024012", "123456")
STUDENTS = ["202400%02d" % i for i in range(2, 12)]
CAPACITY_FORM = {
    "cid": CID,
    "cname": "机器学习导论",
    "credit": "3.0",
    "tid": 12,
    "dayOfWeek": 5,
    "startSection": 1,
    "endSection": 2,
}


def login(base_url, username, password):
    s = requests.Session()
    resp = s.post(
        base_url + "/login",
        data={"username": username, "password": password, "captcha": CAPTCHA},
        timeout=10,
    )
    assert resp.status_code == 200, resp.text[:200]
    data = resp.json()
    assert data.get("code") == 200, data
    return s


def _set_capacity(teacher, base_url, capacity):
    form = dict(CAPACITY_FORM, capacity=capacity)
    resp = teacher.post(base_url + "/course/update", data=form, timeout=10)
    assert resp.status_code == 200, resp.text[:200]


def _drop_all(sessions, base_url):
    for session in sessions:
        try:
            session.post(base_url + "/sc/drop", params={"cid": CID}, timeout=10)
        except requests.RequestException:
            pass


def test_capacity_blocks_oversell_concurrent_enroll(base_url):
    teacher = login(base_url, *TEACHER_9)
    sessions = [login(base_url, s, "123456") for s in STUDENTS]
    _drop_all(sessions, base_url)
    _set_capacity(teacher, base_url, 3)
    try:
        barrier = threading.Barrier(len(sessions))
        results = [None] * len(sessions)

        def worker(i):
            barrier.wait(timeout=10)
            try:
                resp = sessions[i].post(
                    base_url + "/sc/enroll", params={"cid": CID}, timeout=15
                )
                results[i] = (resp.status_code, resp.json())
            except Exception as exc:  # noqa: BLE001
                results[i] = (0, {"code": -1, "msg": str(exc)})

        threads = [threading.Thread(target=worker, args=(i,)) for i in range(len(sessions))]
        for t in threads:
            t.start()
        for t in threads:
            t.join(timeout=30)

        assert all(r and r[0] == 200 for r in results), results
        codes = [r[1].get("code") for r in results]
        assert codes.count(200) == 3, results
        assert codes.count(409) == 7, results
        assert all(c in (200, 409) for c in codes), results
        full_msgs = [r[1].get("msg", "") for r in results if r[1].get("code") == 409]
        assert all("课程容量已满" in m for m in full_msgs), full_msgs

        # 已选满 3 人：第 4 个学生再选也拒绝
        extra = login(base_url, "20240012", "123456")
        try:
            resp = extra.post(base_url + "/sc/enroll", params={"cid": CID}, timeout=10)
            assert resp.status_code == 200
            body = resp.json()
            assert body.get("code") == 409 and "课程容量已满" in body.get("msg", ""), body
        finally:
            _drop_all([extra], base_url)
    finally:
        _drop_all(sessions, base_url)
        _set_capacity(teacher, base_url, 50)