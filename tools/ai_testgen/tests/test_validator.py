# -*- coding: utf-8 -*-
"""校验器与检索器的离线自测（pytest，无网络）。"""
import validator as V
from retriever import BM25Index

CONTRACT = V.load_contract(str(__import__("pathlib").Path(__file__).resolve().parents[1] / "contract.json"))
RETRIEVED = {"API-12", "API-16", "DEF-01"}


def good_case():
    return {
        "title": "非任课教师审批返回 403 越权",
        "method": "POST",
        "path": "/enroll/approve",
        "role": "teacher",
        "request": {"query": {"applyId": 1, "comment": "ok"}},
        "expectedStatus": 403,
        "assertions": ["响应 code=403", "msg 包含「越权」", "申请单状态仍为 PENDING"],
        "basedOn": ["API-16"],
    }


def test_valid_case_passes():
    ok, reasons, sig = V.validate_case(good_case(), CONTRACT, RETRIEVED)
    assert ok and reasons == [] and sig


def test_missing_field_rejected():
    c = good_case()
    c.pop("assertions")
    ok, reasons, _ = V.validate_case(c, CONTRACT, RETRIEVED)
    assert not ok and "missing:assertions" in reasons


def test_path_mismatch_is_unknown_endpoint():
    c = good_case()
    c["path"] = "/enroll/approval"
    ok, reasons, _ = V.validate_case(c, CONTRACT, RETRIEVED)
    assert not ok and "unknown_endpoint" in reasons


def test_role_not_allowed_for_endpoint():
    c = good_case()
    c["role"] = "student"  # /enroll/approve 只允许 teacher/admin
    ok, reasons, _ = V.validate_case(c, CONTRACT, RETRIEVED)
    assert not ok and "role_not_allowed" in reasons


def test_status_out_of_contract_flagged_as_conflict():
    c = good_case()
    c["expectedStatus"] = 201
    ok, reasons, _ = V.validate_case(c, CONTRACT, RETRIEVED)
    assert not ok and reasons == ["status_out_of_contract"]
    s = V.summarize([{"ok": ok, "reasons": reasons}])
    assert s["conflicts"] == 1 and s["valid"] == 0


def test_unknown_citation_rejected():
    c = good_case()
    c["basedOn"] = ["API-99"]
    ok, reasons, _ = V.validate_case(c, CONTRACT, RETRIEVED)
    assert not ok and reasons == ["citations_unknown"]


def test_empty_or_weak_assertions_rejected():
    c = good_case()
    c["assertions"] = []
    ok, reasons, _ = V.validate_case(c, CONTRACT, RETRIEVED)
    assert not ok and "assertions_empty" in reasons
    c["assertions"] = ["ok"]
    ok, reasons, _ = V.validate_case(c, CONTRACT, RETRIEVED)
    assert not ok and "assertions_weak" in reasons


def test_duplicate_in_batch_detected():
    seen = set()
    c1 = good_case()
    c2 = good_case()
    c2["title"] = "换个标题的同一条用例"
    c2["request"] = {"query": {"comment": "ok", "applyId": 1}}  # 键序不同，归一化后应判重
    ok1, r1, _ = V.validate_case(c1, CONTRACT, RETRIEVED, seen)
    ok2, r2, _ = V.validate_case(c2, CONTRACT, RETRIEVED, seen)
    assert ok1 and not ok2 and "duplicate" in r2


def test_summary_valid_rate():
    ok = V.validate_case(good_case(), CONTRACT, RETRIEVED)[0]
    bad = V.validate_case(dict(good_case(), expectedStatus=201), CONTRACT, RETRIEVED)[0]
    s = V.summarize([{"ok": ok, "reasons": []}, {"ok": bad, "reasons": ["status_out_of_contract"]}])
    assert s["total"] == 2 and s["valid"] == 1 and s["validRate"] == 0.5 and s["conflicts"] == 1


def test_retriever_returns_related_case():
    docs = [
        {"id": "API-12", "title": "选课时间冲突", "text": "选课冲突返回 code=409，选课时间冲突校验"},
        {"id": "API-01", "title": "未登录重定向", "text": "未登录访问返回 302 跳转登录页"},
        {"id": "DEF-01", "title": "选课时间冲突校验失效", "text": "选两门同为周五1-2节课程时间冲突校验失效"},
    ]
    idx = BM25Index(docs)
    hits = idx.search("选课时间冲突应该返回409", k=2)
    assert {h["doc"]["id"] for h in hits} == {"API-12", "DEF-01"}
