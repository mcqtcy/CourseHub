#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""CourseHub 流量录制回放与比对工具（纯标准库，零第三方依赖）。

record：按场景文件（角色账号 + 请求列表）依次登录并发请求，把状态码、内容类型、响应体
        写入 traffic.jsonl，作为回归基线（等价于“录一次线上/测试环境流量”）。
replay：用同一批请求重新登录、重放，把实际响应与基线逐条比对：
        - 状态码必须一致；
        - 内容类型族（JSON / 文本）必须一致；
        - JSON 响应先剔除易变字段（时间、请求 ID 等，可 --ignore 追加）再按字段路径比对；
        - 非 JSON 响应按空白归一化后的文本比对。
        输出 Markdown + JSON 报告；默认有差异退出码 1、登录/连接失败退出码 2，可接 CI。

边界：只覆盖 JSON / 表单 / 查询参数 / 文本页面，不做并发压测、不处理文件上传与
WebSocket；基线里的易变字段需要靠 --ignore 声明，工具不做自动学习。
"""
from __future__ import annotations

import argparse
import http.cookiejar
import json
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timezone

DEFAULT_IGNORED = (
    "timestamp", "createTime", "updateTime", "createTimeStr", "updateTimeStr",
    "serverTime", "traceId", "requestId", "token", "sessionId", "csrf",
)
MAX_BODY_CHARS = 200_000
CAPTCHA_PLACEHOLDER = "0000"


class TrafficError(RuntimeError):
    pass


class Session:
    """带 Cookie 的最小 HTTP 会话（urllib + CookieJar）。"""

    def __init__(self, base_url: str, timeout: float = 15.0):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))

    def request(self, method: str, path: str, query=None, form=None, json_body=None):
        url = self.base_url + path
        if query:
            url += ("&" if "?" in url else "?") + urllib.parse.urlencode(query)
        headers = {"User-Agent": "coursehub-traffic-replay/1.0"}
        data = None
        if form is not None:
            data = urllib.parse.urlencode(form).encode("utf-8")
            headers["Content-Type"] = "application/x-www-form-urlencoded"
        elif json_body is not None:
            data = json.dumps(json_body, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = "application/json"
        req = urllib.request.Request(url, data=data, method=method.upper(), headers=headers)
        try:
            with self.opener.open(req, timeout=self.timeout) as resp:
                raw = resp.read(MAX_BODY_CHARS)
                status, ctype = resp.status, resp.headers.get("Content-Type", "")
        except urllib.error.HTTPError as exc:
            raw = exc.read(MAX_BODY_CHARS)
            status, ctype = exc.code, exc.headers.get("Content-Type", "") if exc.headers else ""
        except Exception as exc:  # 连接拒绝、超时等
            raise TrafficError("请求 %s %s 失败：%s" % (method.upper(), path, exc))
        return status, ctype, raw.decode("utf-8", "replace")


def login(session: Session, user: dict) -> None:
    status, _ctype, body = session.request(
        "POST", "/login",
        form={"username": user["username"], "password": user["password"], "captcha": CAPTCHA_PLACEHOLDER},
    )
    try:
        data = json.loads(body)
    except ValueError:
        data = {}
    if status != 200 or not isinstance(data, dict) or data.get("code") != 200:
        raise TrafficError("角色 %s 登录失败：HTTP %s / %s（需关闭图形验证码的测试实例）"
                           % (user.get("label", user["username"]), status, (data or {}).get("code")))


def content_kind(ctype: str, body: str) -> str:
    if "json" in (ctype or "").lower():
        return "json"
    stripped = body.lstrip()
    if stripped[:1] in "{[":
        try:
            json.loads(body)
            return "json"
        except ValueError:
            pass
    return "text"


def strip_ignored(value, ignored):
    """递归剔除易变字段；返回新对象。"""
    if isinstance(value, dict):
        return {k: strip_ignored(v, ignored) for k, v in value.items() if k not in ignored}
    if isinstance(value, list):
        return [strip_ignored(v, ignored) for v in value]
    return value


def diff_json(expected, actual, path: str = "$", limit: int = 8, out=None):
    """按字段路径列出差异（最多 limit 条）；返回 [(路径, 基线摘要, 实际摘要)]。"""
    out = [] if out is None else out
    if len(out) >= limit:
        return out
    if type(expected) is not type(actual) and not (isinstance(expected, (int, float)) and isinstance(actual, (int, float))):
        out.append((path, _short(expected), _short(actual)))
        return out
    if isinstance(expected, dict):
        for key in sorted(set(expected) | set(actual)):
            if len(out) >= limit:
                break
            if key not in expected:
                out.append(("%s.%s" % (path, key), "<缺失>", _short(actual[key])))
            elif key not in actual:
                out.append(("%s.%s" % (path, key), _short(expected[key]), "<缺失>"))
            else:
                diff_json(expected[key], actual[key], "%s.%s" % (path, key), limit, out)
        return out
    if isinstance(expected, list):
        if len(expected) != len(actual):
            out.append(("%s.length" % path, str(len(expected)), str(len(actual))))
        for i, (a, b) in enumerate(zip(expected, actual)):
            if len(out) >= limit:
                break
            diff_json(a, b, "%s[%d]" % (path, i), limit, out)
        return out
    if expected != actual:
        out.append((path, _short(expected), _short(actual)))
    return out


def _short(value, n: int = 80) -> str:
    text = json.dumps(value, ensure_ascii=False) if not isinstance(value, str) else value
    return text if len(text) <= n else text[: n - 1] + "…"


def normalize_text(text: str) -> str:
    return re.sub(r"\s+", " ", text or "").strip()


def load_scenario(path: str) -> dict:
    with open(path, encoding="utf-8") as fh:
        scenario = json.load(fh)
    if not isinstance(scenario.get("steps"), list) or not scenario["steps"]:
        raise TrafficError("场景文件缺少 steps")
    return scenario


def _request_args(step: dict):
    return (
        step.get("method", "GET"),
        step["path"],
        step.get("query"),
        step.get("form"),
        step.get("json"),
    )


def record(base_url: str, scenario: dict, out_path: str) -> dict:
    sessions = {}
    records = []
    for index, step in enumerate(scenario["steps"], 1):
        role = step.get("role", "anonymous")
        if role not in sessions:
            sess = Session(base_url)
            if role != "anonymous":
                users = scenario.get("users", {})
                if role not in users:
                    raise TrafficError("场景文件未定义角色 %s 的账号" % role)
                user = dict(users[role], label=role)
                login(sess, user)
            sessions[role] = sess
        method, path, query, form, json_body = _request_args(step)
        status, ctype, body = sessions[role].request(method, path, query, form, json_body)
        records.append({
            "type": "exchange", "index": index, "name": step.get("name") or "%s %s" % (method, path),
            "role": role, "method": method.upper(), "path": path, "query": query, "form": form,
            "json": json_body, "status": status, "content_type": ctype,
            "kind": content_kind(ctype, body), "body": body[:MAX_BODY_CHARS],
        })
    meta = {
        "type": "meta", "tool": "coursehub-traffic-replay/1", "scenario": scenario.get("name", ""),
        "captured_at": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "base_url": base_url, "users": scenario.get("users", {}), "steps": len(records),
    }
    with open(out_path, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(json.dumps(meta, ensure_ascii=False) + "\n")
        for rec in records:
            fh.write(json.dumps(rec, ensure_ascii=False) + "\n")
    return {"meta": meta, "exchanges": len(records), "out": out_path}


def load_traffic(path: str):
    meta, exchanges = None, []
    with open(path, encoding="utf-8") as fh:
        for line in fh:
            line = line.strip()
            if not line:
                continue
            item = json.loads(line)
            if item.get("type") == "meta":
                meta = item
            elif item.get("type") == "exchange":
                exchanges.append(item)
    if not exchanges:
        raise TrafficError("流量文件没有 exchange 记录：%s" % path)
    return meta or {}, exchanges


def compare_exchange(expected: dict, actual: dict, ignored) -> dict:
    """比对单条响应；返回 verdict/diffs/详情。"""
    expected_status = expected.get("status")
    actual_status = actual["status"]
    status_match = expected_status == actual_status
    exp_kind = expected.get("kind") or content_kind(expected.get("content_type", ""), expected.get("body", ""))
    act_kind = content_kind(actual["content_type"], actual["body"])
    diffs = []
    if exp_kind != act_kind:
        diffs.append(("$content-type", exp_kind, act_kind))
    elif exp_kind == "json":
        try:
            base_obj = json.loads(expected["body"])
            act_obj = json.loads(actual["body"])
            diff_json(strip_ignored(base_obj, ignored), strip_ignored(act_obj, ignored), "$", 8, diffs)
        except ValueError as exc:
            diffs.append(("$json", "可解析", "解析失败：%s" % exc))
    else:
        if normalize_text(expected["body"]) != normalize_text(actual["body"]):
            diffs.append(("$text", _short(normalize_text(expected["body"])), _short(normalize_text(actual["body"]))))
    if not status_match:
        diffs.insert(0, ("$status", str(expected_status), str(actual_status)))
    return {"statusMatch": status_match, "diffs": diffs, "verdict": "PASS" if not diffs else "DIFF"}


def replay(base_url: str, meta: dict, exchanges: list, ignored, timeout: float = 15.0):
    users = meta.get("users", {})
    sessions = {}
    results = []
    for exchange in exchanges:
        role = exchange.get("role", "anonymous")
        base = {"index": exchange.get("index"), "name": exchange.get("name"), "role": role,
                "method": exchange.get("method", "GET"), "path": exchange.get("path")}
        try:
            if role not in sessions:
                sess = Session(base_url, timeout)
                if role != "anonymous":
                    if role not in users:
                        raise TrafficError("流量文件 meta 缺少角色 %s 的账号，无法重放" % role)
                    login(sess, dict(users[role], label=role))
                sessions[role] = sess
            actual_status, actual_ctype, actual_body = sessions[role].request(
                exchange.get("method", "GET"), exchange["path"], exchange.get("query"),
                exchange.get("form"), exchange.get("json"))
            actual = {"status": actual_status, "content_type": actual_ctype, "body": actual_body}
            outcome = compare_exchange(exchange, actual, ignored)
            results.append(dict(base, expectedStatus=exchange.get("status"), actualStatus=actual_status,
                                statusMatch=outcome["statusMatch"], diffs=outcome["diffs"],
                                verdict=outcome["verdict"], error=None))
        except TrafficError as exc:
            results.append(dict(base, expectedStatus=exchange.get("status"), actualStatus=None,
                                statusMatch=False, diffs=[], verdict="ERROR", error=str(exc)))
    summary = {
        "total": len(results),
        "pass": sum(1 for r in results if r["verdict"] == "PASS"),
        "diff": sum(1 for r in results if r["verdict"] == "DIFF"),
        "error": sum(1 for r in results if r["verdict"] == "ERROR"),
    }
    return results, summary


def exit_code_for(summary: dict) -> int:
    if summary["error"]:
        return 2
    if summary["diff"]:
        return 1
    return 0


def render_report(meta: dict, target: str, results: list, summary: dict, ignored) -> str:
    lines = [
        "# 流量回放比对报告", "",
        "- 基线场景：%s（录制于 %s，%s 条）" % (meta.get("scenario") or "-", meta.get("captured_at") or "-", summary["total"]),
        "- 回放目标：%s" % target,
        "- 忽略字段：`%s`" % "`, `".join(ignored) if ignored else "- 忽略字段：无",
        "",
        "## 汇总", "",
        "| 总数 | 通过 | 有差异 | 失败 | 结论 |", "|---|---|---|---|---|",
        "| %d | %d | %d | %d | %s |" % (
            summary["total"], summary["pass"], summary["diff"], summary["error"],
            "全部一致" if summary["pass"] == summary["total"] else "存在回归，需排查"),
        "", "## 逐条结果", "",
        "| # | 结果 | 名称 | 角色 | 请求 | 状态码（基线→回放） | 差异摘要 |", "|---|---|---|---|---|---|---|",
    ]
    for r in results:
        mark = {"PASS": "✅ 通过", "DIFF": "❌ 差异", "ERROR": "⚠️ 失败"}[r["verdict"]]
        summary_text = "；".join("%s: %s → %s" % (p, e, a) for p, e, a in r["diffs"][:2]) or (r.get("error") or "-")
        summary_text = summary_text.replace("|", "\\|").replace("\n", " ")
        lines.append("| %s | %s | %s | %s | `%s %s` | %s → %s | %s |" % (
            r["index"], mark, r["name"], r["role"], r["method"], r["path"],
            r["expectedStatus"], r["actualStatus"], summary_text))
    bad = [r for r in results if r["verdict"] != "PASS"]
    if bad:
        lines += ["", "## 差异明细", ""]
        for r in bad:
            lines.append("### #%s %s（`%s %s`，角色 %s）" % (r["index"], r["name"], r["method"], r["path"], r["role"]))
            if r.get("error"):
                lines.append("- 错误：%s" % r["error"])
            for path, exp, act in r["diffs"]:
                lines.append("- `%s`：基线 `%s` → 实际 `%s`" % (path, exp, act))
            lines.append("")
    return "\n".join(lines).rstrip() + "\n"


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="CourseHub 流量录制回放与比对（纯标准库）")
    sub = parser.add_subparsers(dest="command", required=True)

    p_rec = sub.add_parser("record", help="按场景录制基线流量")
    p_rec.add_argument("--base-url", required=True)
    p_rec.add_argument("--scenario", required=True)
    p_rec.add_argument("--out", required=True, help="输出的 traffic.jsonl")

    p_rep = sub.add_parser("replay", help="回放流量并与基线比对")
    p_rep.add_argument("--base-url", required=True)
    p_rep.add_argument("--traffic", required=True)
    p_rep.add_argument("--out", help="Markdown 报告路径")
    p_rep.add_argument("--json", dest="json_out", help="JSON 报告路径")
    p_rep.add_argument("--ignore", action="append", default=[], help="追加忽略的易变字段名，可重复")
    for p in (p_rec, p_rep):
        p.add_argument("--timeout", type=float, default=15.0)
    return parser


def main(argv=None) -> int:
    args = build_parser().parse_args(argv)
    try:
        if args.command == "record":
            scenario = load_scenario(args.scenario)
            info = record(args.base_url, scenario, args.out)
            print("已录制 %d 条请求到 %s（场景：%s）" % (info["exchanges"], args.out, scenario.get("name", "")))
            return 0
        ignored = tuple(DEFAULT_IGNORED) + tuple(x for x in args.ignore if x not in DEFAULT_IGNORED)
        meta, exchanges = load_traffic(args.traffic)
        started = time.time()
        results, summary = replay(args.base_url, meta, exchanges, ignored, args.timeout)
        report = render_report(meta, args.base_url, results, summary, ignored)
        if args.out:
            with open(args.out, "w", encoding="utf-8", newline="\n") as fh:
                fh.write(report)
        if args.json_out:
            with open(args.json_out, "w", encoding="utf-8", newline="\n") as fh:
                json.dump({"target": args.base_url, "meta": meta, "summary": summary,
                           "ignored": list(ignored), "results": results,
                           "elapsedSec": round(time.time() - started, 3)}, fh, ensure_ascii=False, indent=2)
        print("回放 %d 条：通过 %d / 差异 %d / 失败 %d" % (summary["total"], summary["pass"], summary["diff"], summary["error"]))
        return exit_code_for(summary)
    except TrafficError as exc:
        print("错误：%s" % exc, file=sys.stderr)
        return 2
    except OSError as exc:
        print("文件错误：%s" % exc, file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
