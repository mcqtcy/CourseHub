# -*- coding: utf-8 -*-
"""AI 生成测试用例的规则校验器（纯标准库）。

校验内容：必填字段、方法/路径与契约一致、角色合法、预期状态码在契约允许集合内、
断言具体、引用编号来自本次检索召回的用例/缺陷、同一批次不重复。
返回的 reasons 使用固定编码，便于统计合法率与冲突数。
"""
import json
from pathlib import Path

REQUIRED = ("title", "method", "path", "role", "request", "expectedStatus", "assertions", "basedOn")


def load_contract(path):
    return json.loads(Path(path).read_text(encoding="utf-8"))


def find_endpoint(contract, method, path):
    for ep in contract.get("endpoints", []):
        if str(method).upper() == ep["method"].upper() and path == ep["path"]:
            return ep
    return None


def normalize_request(req):
    """把 request 归一化成稳定的字符串（键排序、去空白、转小写），用于查重。"""
    try:
        return json.dumps(req, ensure_ascii=False, sort_keys=True, separators=(",", ":")).lower()
    except (TypeError, ValueError):
        return repr(req).lower()


def case_signature(case):
    req = case.get("request") if isinstance(case, dict) else None
    return "|".join([
        str(case.get("method", "")).upper(),
        str(case.get("path", "")),
        str(case.get("role", "")),
        str(case.get("expectedStatus", "")),
        normalize_request(req),
    ])


def validate_case(case, contract, retrieved_ids, seen=None):
    """校验单条用例。返回 (ok, reasons, signature)。

    seen: 已通过校验的 signature 集合（用于批次内查重），传入时会就地更新。
    """
    reasons = []
    if not isinstance(case, dict):
        return False, ["not_object"], None
    for k in REQUIRED:
        if k not in case:
            reasons.append("missing:" + k)
    if reasons:
        return False, reasons, None

    title = case["title"]
    if not isinstance(title, str) or len(title.strip()) < 4:
        reasons.append("title_too_short")

    ep = find_endpoint(contract, case["method"], case["path"])
    if ep is None:
        reasons.append("unknown_endpoint")

    role = case["role"]
    if not isinstance(role, str) or role not in contract.get("roles", []):
        reasons.append("role_unknown")
    elif ep is not None and role not in ep.get("roles", []):
        reasons.append("role_not_allowed")

    status = case["expectedStatus"]
    if isinstance(status, bool) or not isinstance(status, int):
        reasons.append("status_not_int")
    elif ep is not None and status not in ep.get("allowedValues", []):
        reasons.append("status_out_of_contract")

    if not isinstance(case["request"], dict):
        reasons.append("request_not_object")

    asserts = case["assertions"]
    if (not isinstance(asserts, list) or not asserts
            or any((not isinstance(a, str)) or not a.strip() for a in asserts)):
        reasons.append("assertions_empty")
    elif len("".join(a.strip() for a in asserts)) < 8:
        reasons.append("assertions_weak")

    based = case["basedOn"]
    if not isinstance(based, list) or not based or any(not isinstance(b, str) or not b for b in based):
        reasons.append("citations_empty")
    elif any(b not in retrieved_ids for b in based):
        reasons.append("citations_unknown")

    sig = case_signature(case)
    if seen is not None:
        if sig in seen:
            reasons.append("duplicate")
        else:
            seen.add(sig)
    return (len(reasons) == 0), reasons, sig


def summarize(results):
    """results: [{'ok': bool, 'reasons': [...]}] -> 统计字典。"""
    total = len(results)
    valid = sum(1 for r in results if r["ok"])
    by_reason = {}
    for r in results:
        for code in r["reasons"]:
            by_reason[code] = by_reason.get(code, 0) + 1
    return {
        "total": total,
        "valid": valid,
        "invalid": total - valid,
        "validRate": round(valid / total, 4) if total else 0.0,
        "conflicts": by_reason.get("status_out_of_contract", 0),
        "duplicates": by_reason.get("duplicate", 0),
        "citationErrors": by_reason.get("citations_unknown", 0) + by_reason.get("citations_empty", 0),
        "invalidByReason": by_reason,
    }
