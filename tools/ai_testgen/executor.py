#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""AI 生成用例的执行适配器：把规则校验通过的 JSON 用例在运行实例上执行，比较预期与实际状态码。

输入是 `validator.py` 判为合法的用例（`valid_cases.jsonl`），输出是可复跑的执行报告
（Markdown + JSON）。只负责「按用例发出请求并判定状态码」，不做断言文本的语义判定，
也不清理业务数据——请对独立测试实例（8081 + 测试库）运行。

判定口径来自 `contract.json` 每个接口的 `kind`：
  - kind=json：比较响应体 JSON 的 `code` 字段（HTTP 多为 200）
  - kind=page：比较 HTTP 状态码（不跟随重定向，302/403/200 原样记录）

用法（仓库根目录）：
  python tools/ai_testgen/executor.py \
      --base-url http://127.0.0.1:8081 \
      --cases tools/ai_testgen/runs/2026-12-18/valid_cases.jsonl \
      --out tools/ai_testgen/runs/2026-12-19_exec/exec_report.md \
      --json tools/ai_testgen/runs/2026-12-19_exec/exec_report.json
"""
import argparse
import json
import sys
import urllib.error
import urllib.parse
import urllib.request
from collections import Counter
from datetime import datetime, timedelta, timezone
from http.cookiejar import CookieJar
from pathlib import Path

ROOT = Path(__file__).resolve().parent
CN_TZ = timezone(timedelta(hours=8))

DEFAULT_ACCOUNTS = {
    "student": ["20240001", "123456"],
    "teacher": ["T2024012", "123456"],   # 孙老师，教 cid=9 机器学习导论
    "admin": ["admin", "123456"],
}
ID_KEYS = ("cid", "applyid", "sid", "reviewerid", "role")


class NoRedirect(urllib.request.HTTPRedirectHandler):
    """不跟随重定向，保留 301/302/303/307/308 作为可观测状态码。"""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def load_jsonl(path):
    items = []
    for line in Path(path).read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line:
            items.append(json.loads(line))
    return items


def load_contract(path):
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    return data.get("endpoints", [])


def kind_map(endpoints):
    """(method, path) -> kind（json / page）。"""
    out = {}
    for ep in endpoints:
        kind = str(ep.get("kind", "json")).lower()
        if kind not in ("json", "page"):
            kind = "json"
        out[(str(ep.get("method", "")).upper(), ep.get("path", ""))] = kind
    return out


def substitute(value, bindings):
    """把占位符（精确匹配的字符串值）替换成绑定值；递归处理 list / dict。"""
    if isinstance(value, dict):
        return {k: substitute(v, bindings) for k, v in value.items()}
    if isinstance(value, list):
        return [substitute(v, bindings) for v in value]
    if isinstance(value, str) and value in bindings:
        return bindings[value]
    return value


def find_placeholders(request, bindings=None):
    """找出尚未绑定的 id 类占位符（如 valid_course_id、已有成绩课程ID）。"""
    bindings = bindings or {}
    found = []

    def walk(obj):
        if isinstance(obj, dict):
            for k, v in obj.items():
                if isinstance(v, str):
                    key = str(k).lower()
                    looks_id = key in ID_KEYS or key.endswith("id") or "id" in key
                    if (looks_id and v not in bindings and not v.strip().lstrip("-").isdigit()
                            and v.strip() != ""):
                        found.append("%s=%s" % (k, v))
                else:
                    walk(v)
        elif isinstance(obj, list):
            for v in obj:
                walk(v)

    walk(request)
    return found


class Session(object):
    def __init__(self, base_url, timeout=15):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self.opener = urllib.request.build_opener(
            urllib.request.HTTPCookieProcessor(CookieJar()), NoRedirect())

    def _do(self, method, path, query=None, form=None, json_body=None):
        url = self.base_url + path
        if query:
            url += "?" + urllib.parse.urlencode(query, doseq=True)
        data = None
        headers = {"User-Agent": "ai_testgen-executor/1.0"}
        if form is not None:
            data = urllib.parse.urlencode(form, doseq=True).encode("utf-8")
            headers["Content-Type"] = "application/x-www-form-urlencoded"
        elif json_body is not None:
            data = json.dumps(json_body, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = "application/json"
        req = urllib.request.Request(url, data=data, headers=headers, method=method.upper())
        try:
            with self.opener.open(req, timeout=self.timeout) as resp:
                return resp.status, resp.read().decode("utf-8", "replace")
        except urllib.error.HTTPError as e:
            body = ""
            try:
                body = e.read().decode("utf-8", "replace")
            except Exception:  # noqa: BLE001
                pass
            return e.code, body
        except Exception as e:  # 连接失败 / 超时
            return 0, "REQUEST_ERROR: %s" % e

    def login(self, username, password, captcha="0000"):
        status, body = self._do("POST", "/login", form={
            "username": username, "password": password, "captcha": captcha})
        if status != 200:
            return False, "login_http_%s" % status
        try:
            data = json.loads(body)
        except ValueError:
            return False, "login_non_json"
        if data.get("code") != 200:
            return False, "login_code_%s" % data.get("code")
        return True, "ok"


def build_query(query, form, json_body):
    """校验 request 的三类载荷只应出现一种；查询参数统一转字符串。"""
    present = [name for name, val in (("query", query), ("form", form), ("json", json_body)) if val is not None]
    if len(present) > 1:
        raise ValueError("request 同时包含多种载荷: %s" % ",".join(present))
    if query is not None:
        return {k: ("" if v is None else str(v)) for k, v in query.items()}, None, None
    return None, form, json_body


def execute_case(sessions, base_url, case, kinds, bindings, timeout=15):
    """执行单条用例，返回结果字典。"""
    method = str(case.get("method", "")).upper()
    path = case.get("path", "")
    role = case.get("role", "")
    expected = case.get("expectedStatus")
    kind = kinds.get((method, path), "json")
    request = substitute(case.get("request") or {}, bindings)
    placeholders = find_placeholders(request, bindings)
    result = {
        "title": case.get("title", ""),
        "method": method,
        "path": path,
        "role": role,
        "kind": kind,
        "expected": expected,
        "observed": None,
        "httpStatus": None,
        "matched": False,
        "placeholder": placeholders,
        "note": "",
    }
    if role == "anonymous":
        sess = Session(base_url, timeout)
    else:
        sess = sessions.get(role)
        if sess is None:
            result["note"] = "login_failed"
            return result
    try:
        query, form, json_body = build_query(request.get("query"), request.get("form"), request.get("json"))
    except ValueError as e:
        result["note"] = "bad_request: %s" % e
        return result
    status, body = sess._do(method, path, query=query, form=form, json_body=json_body)
    result["httpStatus"] = status
    if status == 0:
        result["note"] = "request_error"
        return result
    if kind == "page":
        result["observed"] = status
    else:
        try:
            data = json.loads(body)
        except ValueError:
            data = None
        if isinstance(data, dict) and "code" in data:
            result["observed"] = data.get("code")
        else:
            result["note"] = "non_json_body(http=%s)" % status
    result["matched"] = (result["observed"] == expected)
    if not result["matched"] and not result["note"]:
        result["note"] = "status_mismatch"
    return result


def run(base_url, cases, endpoints, accounts=None, bindings=None, timeout=15):
    """登录各角色会话并逐条执行。返回 (results, summary)。"""
    accounts = accounts or DEFAULT_ACCOUNTS
    bindings = bindings or {}
    kinds = kind_map(endpoints)
    sessions, login_errors = {}, {}
    for role, (username, password) in accounts.items():
        sess = Session(base_url, timeout)
        ok, why = sess.login(username, password)
        if ok:
            sessions[role] = sess
        else:
            login_errors[role] = why
    results = []
    for item in cases:
        case = item.get("case", item)
        res = execute_case(sessions, base_url, case, kinds, bindings, timeout)
        res["endpoint"] = item.get("endpoint", "")
        res["caseIndex"] = item.get("index")
        res["basedOn"] = case.get("basedOn", [])
        results.append(res)
    summary = summarize(results, login_errors)
    return results, summary


def summarize(results, login_errors=None):
    login_errors = login_errors or {}
    total = len(results)
    matched = sum(1 for r in results if r["matched"])
    reasons = Counter(r["note"].split("(")[0] for r in results if not r["matched"])
    return {
        "total": total,
        "matched": matched,
        "mismatched": total - matched,
        "matchRate": round(matched / total, 4) if total else 0.0,
        "placeholderCases": sum(1 for r in results if r["placeholder"]),
        "loginErrors": login_errors,
        "mismatchReasons": dict(reasons),
    }


def render_markdown(results, summary, base_url):
    now = datetime.now(CN_TZ).strftime("%Y-%m-%d %H:%M:%S")
    lines = [
        "# AI 生成用例执行报告",
        "",
        "| 项 | 值 |",
        "|---|---|",
        "| 目标实例 | `%s` |" % base_url,
        "| 生成时间 | %s |" % now,
        "| 用例来源 | `valid_cases.jsonl`（规则校验通过） |",
        "| 判定口径 | 契约 kind=json 比响应体 `code`；kind=page 比 HTTP 状态码（不跟随重定向） |",
        "| 执行结果 | 共 %d 条：状态码符合 %d、不符合 %d、符合率 %.1f%% |" % (
            summary["total"], summary["matched"], summary["mismatched"], summary["matchRate"] * 100),
        "| 含未绑定占位符 | %d 条 |" % summary["placeholderCases"],
        "",
        "> 只判定状态码；断言文本（如 GPA 数值、提示文案）不在自动判定范围内。每条用例只执行一次，未做前置数据编排与执行后清理，请对独立测试库运行。",
        "",
        "## 明细",
        "",
        "| # | 接口 | 用例 | 角色 | 预期 | 实际 | 符合 | 备注 |",
        "|---|---|---|---|---|---|---|---|",
    ]
    for i, r in enumerate(results, 1):
        note = r["note"] or ""
        if r["placeholder"]:
            note = (note + "；" if note else "") + "占位符:" + ",".join(r["placeholder"])
        lines.append("| %d | %s %s | %s | %s | %s | %s | %s | %s |" % (
            i, r["method"], r["path"], r.get("endpoint", ""), r["role"],
            r["expected"], "—" if r["observed"] is None else r["observed"],
            "✅" if r["matched"] else "❌", note.replace("|", "/")))
    lines.append("")
    lines.append("## 不符合项归类")
    lines.append("")
    lines.append("| 原因 | 条数 |")
    lines.append("|---|---|")
    if summary["mismatchReasons"]:
        for reason, n in sorted(summary["mismatchReasons"].items(), key=lambda kv: (-kv[1], kv[0])):
            lines.append("| %s | %d |" % (reason, n))
    else:
        lines.append("| — | 0 |")
    lines.append("")
    return "\n".join(lines)


def main(argv=None):
    ap = argparse.ArgumentParser(description="执行校验通过的 AI 用例并输出状态码符合报告")
    ap.add_argument("--base-url", default="http://127.0.0.1:8081")
    ap.add_argument("--cases", default=str(ROOT / "runs" / "2026-12-18" / "valid_cases.jsonl"))
    ap.add_argument("--contract", default=str(ROOT / "contract.json"))
    ap.add_argument("--accounts", help="角色账号 JSON 文件（role -> [username, password]）")
    ap.add_argument("--bindings", help="占位符绑定 JSON 文件（如 {\"valid_course_id\": 9}）")
    ap.add_argument("--out", help="Markdown 报告输出路径")
    ap.add_argument("--json", dest="json_out", help="JSON 报告输出路径")
    ap.add_argument("--timeout", type=int, default=15)
    ap.add_argument("--title", default="")
    args = ap.parse_args(argv)

    cases = load_jsonl(args.cases)
    endpoints = load_contract(args.contract)
    accounts = DEFAULT_ACCOUNTS
    if args.accounts:
        accounts = json.loads(Path(args.accounts).read_text(encoding="utf-8"))
    bindings = {}
    if args.bindings:
        bindings = json.loads(Path(args.bindings).read_text(encoding="utf-8"))
    results, summary = run(args.base_url, cases, endpoints, accounts, bindings, args.timeout)
    summary["target"] = args.base_url
    summary["title"] = args.title
    md = render_markdown(results, summary, args.base_url)
    print("执行 %d 条：符合 %d、不符合 %d、符合率 %.1f%%；含占位符 %d 条" % (
        summary["total"], summary["matched"], summary["mismatched"],
        summary["matchRate"] * 100, summary["placeholderCases"]))
    if summary["loginErrors"]:
        print("登录失败角色:", summary["loginErrors"])
    if args.out:
        Path(args.out).parent.mkdir(parents=True, exist_ok=True)
        Path(args.out).write_text(md, encoding="utf-8")
    if args.json_out:
        Path(args.json_out).parent.mkdir(parents=True, exist_ok=True)
        Path(args.json_out).write_text(json.dumps({
            "summary": summary,
            "results": results,
        }, ensure_ascii=False, indent=2), encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
