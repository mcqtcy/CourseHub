# -*- coding: utf-8 -*-
"""traffic_replay 离线自测：本地假服务（登录/Cookie/易变字段/可切换篡改），不联网。"""
import json
import sys
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import traffic_replay as tr  # noqa: E402

STATE = {"mode": "same", "counter": 0, "extra": False}


class FakeHandler(BaseHTTPRequestHandler):
    def log_message(self, *args):  # 静默
        pass

    def _send(self, code, body, ctype="application/json; charset=utf-8"):
        raw = body.encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def _authed(self):
        return "JSESSIONID=ok" in (self.headers.get("Cookie") or "")

    def do_POST(self):
        if self.path == "/login":
            length = int(self.headers.get("Content-Length") or 0)
            form = urllib.parse.parse_qs(self.rfile.read(length).decode("utf-8"))
            user = (form.get("username") or [""])[0]
            pwd = (form.get("password") or [""])[0]
            if user == "20240001" and pwd == "123456":
                self.send_response(200)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Set-Cookie", "JSESSIONID=ok; Path=/; HttpOnly")
                raw = json.dumps({"code": 200, "msg": "ok", "timestamp": time.time()}).encode()
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)
            else:
                self._send(401, json.dumps({"code": 401, "msg": "bad credential"}))
            return
        if self.path == "/api/form":
            length = int(self.headers.get("Content-Length") or 0)
            form = urllib.parse.parse_qs(self.rfile.read(length).decode("utf-8"))
            if not self._authed():
                self._send(403, json.dumps({"code": 403}))
                return
            STATE["counter"] += 1
            self._send(200, json.dumps({"code": 200, "data": {"echo": {k: v[0] for k, v in form.items()},
                                                               "requestId": "r-%d" % STATE["counter"]}}))
            return
        self._send(404, json.dumps({"code": 404}))

    def do_GET(self):
        if self.path.startswith("/api/list"):
            if not self._authed():
                self._send(403, json.dumps({"code": 403}))
                return
            STATE["counter"] += 1
            if STATE["mode"] == "status":
                self._send(500, json.dumps({"code": 500, "msg": "boom"}))
                return
            name = "课程A" if STATE["mode"] == "same" else "课程B"
            data = {"items": [{"id": 1, "name": name}, {"id": 2, "name": "课程C"}], "total": 2,
                    "serverTime": time.time()}
            if STATE["extra"]:
                data["counter"] = STATE["counter"]
            self._send(200, json.dumps({"code": 200, "data": data}, ensure_ascii=False))
            return
        if self.path == "/page":
            self._send(200, "<html><body> hello \n  world </body></html>", "text/html; charset=utf-8")
            return
        if self.path == "/page-edit":
            self._send(200, "<html><body> hello \n  changed </body></html>", "text/html; charset=utf-8")
            return
        self._send(404, "not found", "text/plain")


@pytest.fixture()
def server():
    STATE.update(mode="same", counter=0, extra=False)
    httpd = ThreadingHTTPServer(("127.0.0.1", 0), FakeHandler)
    thread = threading.Thread(target=httpd.serve_forever, kwargs={"poll_interval": 0.01}, daemon=True)
    thread.start()
    yield "http://127.0.0.1:%d" % httpd.server_address[1]
    httpd.shutdown()
    httpd.server_close()


def write_scenario(tmp_path, steps=None):
    scenario = {
        "name": "假服务基线",
        "users": {"student": {"username": "20240001", "password": "123456"}},
        "steps": steps or [
            {"name": "列表", "role": "student", "path": "/api/list"},
            {"name": "表单回显", "role": "student", "method": "POST", "path": "/api/form", "form": {"a": "1"}},
            {"name": "登录页", "role": "anonymous", "path": "/page"},
        ],
    }
    path = tmp_path / "scenario.json"
    path.write_text(json.dumps(scenario, ensure_ascii=False), encoding="utf-8")
    return path


def run(tmp_path, base, steps=None, ignore=()):
    scenario = write_scenario(tmp_path, steps)
    traffic = tmp_path / "traffic.jsonl"
    assert tr.main(["record", "--base-url", base, "--scenario", str(scenario), "--out", str(traffic)]) == 0
    md = tmp_path / "report.md"
    js = tmp_path / "report.json"
    argv = ["replay", "--base-url", base, "--traffic", str(traffic), "--out", str(md), "--json", str(js)]
    for field in ignore:
        argv += ["--ignore", field]
    code = tr.main(argv)
    return code, md.read_text(encoding="utf-8"), json.loads(js.read_text(encoding="utf-8")), traffic


def test_record_then_replay_passes_and_ignores_volatile_fields(server, tmp_path):
    code, md, report, traffic = run(tmp_path, server)
    assert code == 0
    assert report["summary"] == {"total": 3, "pass": 3, "diff": 0, "error": 0}
    # 每行 exchange 是合法 JSONL，含 meta 行
    lines = traffic.read_text(encoding="utf-8").splitlines()
    assert json.loads(lines[0])["type"] == "meta" and len(lines) == 4
    # 列表接口的 serverTime、表单接口的 requestId 两次必然不同，已被默认忽略
    base = json.loads(lines[1])
    assert "serverTime" in base["body"] and "requestId" in json.loads(lines[2])["body"]
    assert "全部一致" in md and "✅ 通过" in md


def test_tampered_business_field_is_reported_with_path(server, tmp_path):
    scenario = write_scenario(tmp_path, [{"name": "列表", "role": "student", "path": "/api/list"}])
    traffic = tmp_path / "t.jsonl"
    assert tr.main(["record", "--base-url", server, "--scenario", str(scenario), "--out", str(traffic)]) == 0
    STATE["mode"] = "tampered"
    js = tmp_path / "r.json"
    md = tmp_path / "r.md"
    code = tr.main(["replay", "--base-url", server, "--traffic", str(traffic), "--out", str(md), "--json", str(js)])
    report = json.loads(js.read_text(encoding="utf-8"))
    assert code == 1
    assert report["summary"]["diff"] == 1 and report["results"][0]["verdict"] == "DIFF"
    paths = [d[0] for d in report["results"][0]["diffs"]]
    assert "$.data.items[0].name" in paths
    text = md.read_text(encoding="utf-8")
    assert "差异明细" in text and "课程A" in text and "课程B" in text


def test_status_mismatch_is_diff_not_pass(server, tmp_path):
    scenario = write_scenario(tmp_path, [{"name": "列表", "role": "student", "path": "/api/list"}])
    traffic = tmp_path / "t.jsonl"
    assert tr.main(["record", "--base-url", server, "--scenario", str(scenario), "--out", str(traffic)]) == 0
    STATE["mode"] = "status"
    js = tmp_path / "r.json"
    code = tr.main(["replay", "--base-url", server, "--traffic", str(traffic), "--json", str(js)])
    report = json.loads(js.read_text(encoding="utf-8"))
    result = report["results"][0]
    assert code == 1 and result["verdict"] == "DIFF" and result["statusMatch"] is False
    assert result["diffs"][0][0] == "$status" and tuple(result["diffs"][0][1:]) == ("200", "500")


def test_text_page_whitespace_normalized_but_content_change_detected(server, tmp_path):
    scenario = write_scenario(tmp_path, [
        {"name": "登录页", "role": "anonymous", "path": "/page"},
        {"name": "被改页", "role": "anonymous", "path": "/page-edit"},
    ])
    traffic = tmp_path / "t.jsonl"
    assert tr.main(["record", "--base-url", server, "--scenario", str(scenario), "--out", str(traffic)]) == 0
    # 基线里把 /page 的空白改成等价写法：归一化后应通过
    lines = traffic.read_text(encoding="utf-8").splitlines()
    meta, first, second = json.loads(lines[0]), json.loads(lines[1]), json.loads(lines[2])
    first["body"] = "<html><body>   hello world   </body></html>"
    second["body"] = "<html><body> hello baseline </body></html>"
    traffic.write_text("\n".join(json.dumps(x, ensure_ascii=False) for x in (meta, first, second)) + "\n", encoding="utf-8")
    js = tmp_path / "r.json"
    code = tr.main(["replay", "--base-url", server, "--traffic", str(traffic), "--json", str(js)])
    results = json.loads(js.read_text(encoding="utf-8"))["results"]
    assert code == 1
    assert results[0]["verdict"] == "PASS"
    assert results[1]["verdict"] == "DIFF" and results[1]["diffs"][0][0] == "$text"


def test_extra_ignored_field_is_configurable(server, tmp_path):
    STATE["extra"] = True
    scenario = write_scenario(tmp_path, [{"name": "列表", "role": "student", "path": "/api/list"}])
    traffic = tmp_path / "t.jsonl"
    assert tr.main(["record", "--base-url", server, "--scenario", str(scenario), "--out", str(traffic)]) == 0
    # counter 在默认忽略表之外：不声明会报差异
    js = tmp_path / "a.json"
    assert tr.main(["replay", "--base-url", server, "--traffic", str(traffic), "--json", str(js)]) == 1
    assert any(d[0].endswith(".counter") for d in json.loads(js.read_text(encoding="utf-8"))["results"][0]["diffs"])
    # 追加 --ignore counter 后通过
    js2 = tmp_path / "b.json"
    assert tr.main(["replay", "--base-url", server, "--traffic", str(traffic), "--json", str(js2), "--ignore", "counter"]) == 0
    assert json.loads(js2.read_text(encoding="utf-8"))["summary"]["pass"] == 1


def test_login_failure_returns_exit_code_2(server, tmp_path):
    scenario = write_scenario(tmp_path)
    data = json.loads(scenario.read_text(encoding="utf-8"))
    data["users"]["student"]["password"] = "wrong-password"
    scenario.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
    assert tr.main(["record", "--base-url", server, "--scenario", str(scenario), "--out", str(tmp_path / "x.jsonl")]) == 2
    # 重放时登录失败记为 ERROR，不当作通过
    data["users"]["student"]["password"] = "123456"
    scenario.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
    traffic = tmp_path / "t.jsonl"
    assert tr.main(["record", "--base-url", server, "--scenario", str(scenario), "--out", str(traffic)]) == 0
    meta_line, *rest = traffic.read_text(encoding="utf-8").splitlines()
    meta = json.loads(meta_line)
    meta["users"]["student"]["password"] = "wrong-password"
    traffic.write_text("\n".join([json.dumps(meta, ensure_ascii=False)] + rest) + "\n", encoding="utf-8")
    js = tmp_path / "e.json"
    code = tr.main(["replay", "--base-url", server, "--traffic", str(traffic), "--json", str(js)])
    report = json.loads(js.read_text(encoding="utf-8"))
    assert code == 2 and report["summary"]["error"] == 2 and report["summary"]["pass"] == 1
    assert report["results"][0]["verdict"] == "ERROR" and "登录失败" in report["results"][0]["error"]
    assert report["results"][2]["verdict"] == "PASS"  # 匿名步骤不依赖登录


def test_anonymous_role_does_not_need_login(server, tmp_path):
    scenario = write_scenario(tmp_path, [{"name": "登录页", "role": "anonymous", "path": "/page"}])
    data = json.loads(scenario.read_text(encoding="utf-8"))
    data.pop("users")
    scenario.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
    traffic = tmp_path / "t.jsonl"
    assert tr.main(["record", "--base-url", server, "--scenario", str(scenario), "--out", str(traffic)]) == 0
    assert tr.main(["replay", "--base-url", server, "--traffic", str(traffic)]) == 0


def test_diff_json_helpers_and_strip_ignored():
    base = {"a": 1, "list": [{"x": 1, "timestamp": 1}, {"x": 2}], "nested": {"k": True}}
    act = {"a": 1, "list": [{"x": 1, "timestamp": 999}, {"x": 3}], "nested": {"k": "yes"}, "extra": 0}
    ignored = {"timestamp"}
    diffs = tr.diff_json(tr.strip_ignored(base, ignored), tr.strip_ignored(act, ignored))
    paths = [d[0] for d in diffs]
    assert "$.extra" in paths and "$.list[1].x" in paths and "$.nested.k" in paths
    assert "$.list[0].timestamp" not in paths
    assert tr.diff_json({"n": 1}, {"n": 1.0}) == []  # 数值类型不同但值相等不报差异
    truncated = tr.diff_json({"a": 1}, {"a": 2}, limit=1)
    assert len(truncated) == 1


def test_report_renders_diff_section_and_escapes_pipe():
    meta = {"scenario": "s", "captured_at": "t"}
    results = [{"index": 1, "name": "含|竖线", "role": "student", "method": "GET", "path": "/a",
                "expectedStatus": 200, "actualStatus": 200, "verdict": "DIFF", "error": None,
                "diffs": [("$.x", "a|b", "c")]}]
    summary = {"total": 1, "pass": 0, "diff": 1, "error": 0}
    text = tr.render_report(meta, "http://127.0.0.1:1", results, summary, ("timestamp",))
    assert "❌ 差异" in text and "差异明细" in text and "a\\|b" in text
    assert tr.exit_code_for({"total": 1, "pass": 1, "diff": 0, "error": 0}) == 0
    assert tr.exit_code_for({"total": 1, "pass": 0, "diff": 0, "error": 1}) == 2
