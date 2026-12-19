# -*- coding: utf-8 -*-
"""AI 用例执行适配器的离线自测（pytest，无真实网络，起本地假服务）。"""
import json
import threading
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import executor as E

ENDPOINTS = [
    {"id": "EP-01", "method": "POST", "path": "/login", "kind": "json"},
    {"id": "EP-02", "method": "GET", "path": "/sc/myCourses", "kind": "page"},
    {"id": "EP-03", "method": "POST", "path": "/sc/enroll", "kind": "json"},
    {"id": "EP-05", "method": "GET", "path": "/enroll/api/my", "kind": "json"},
    {"id": "EP-10", "method": "GET", "path": "/enroll/pending", "kind": "page"},
    {"id": "EP-14", "method": "POST", "path": "/enroll/admin/config", "kind": "json"},
]
ACCOUNTS = {
    "student": ["stu", "pw"],
    "teacher": ["tea", "pw"],
    "admin": ["adm", "pw"],
}
SEEN = {"enroll_queries": []}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):  # 静默
        pass

    def _send(self, status, body="", ctype="application/json", headers=None):
        raw = body.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(raw)))
        for k, v in (headers or {}).items():
            self.send_header(k, v)
        self.end_headers()
        self.wfile.write(raw)

    def _json(self, obj, status=200):
        self._send(status, json.dumps(obj, ensure_ascii=False))

    def _cookie_role(self):
        cookie = self.headers.get("Cookie", "")
        for part in cookie.split(";"):
            if part.strip().startswith("SID="):
                return part.strip().split("=", 1)[1]
        return None

    def do_POST(self):
        parsed = urllib.parse.urlparse(self.path)
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length).decode("utf-8", "replace")
        form = {k: v[0] for k, v in urllib.parse.parse_qs(raw, keep_blank_values=True).items()}
        if parsed.path == "/login":
            users = {"stu": "student", "tea": "teacher", "adm": "admin"}
            if users.get(form.get("username")) and form.get("password") == "pw" and form.get("captcha") == "0000":
                self._send(200, json.dumps({"code": 200}), headers={
                    "Set-Cookie": "SID=%s; Path=/" % users[form["username"]]})
            else:
                self._json({"code": 500})
            return
        if parsed.path == "/sc/enroll":
            q = urllib.parse.parse_qs(parsed.query)
            cid = (q.get("cid") or [""])[0]
            SEEN["enroll_queries"].append(cid)
            if self._cookie_role() != "student":
                self._send(302, "", headers={"Location": "/login"})
                return
            self._json({"code": {"9": 200, "15": 409}.get(cid, 500)})
            return
        if parsed.path == "/enroll/admin/config":
            if self._cookie_role() != "admin":
                self._send(403, "forbidden", ctype="text/plain")
                return
            self._json({"code": 400 if form.get("maxCourses") == "-1" else 200})
            return
        self._send(404, "not found", ctype="text/plain")

    def do_GET(self):
        parsed = urllib.parse.urlparse(self.path)
        role = self._cookie_role()
        if parsed.path in ("/sc/myCourses", "/enroll/api/my"):
            if role is None:
                self._send(302, "", headers={"Location": "/login"})
            elif parsed.path == "/sc/myCourses":
                self._send(200, "<html>ok</html>", ctype="text/html")
            else:
                self._json({"code": 200, "list": []})
            return
        if parsed.path == "/enroll/pending":
            if role is None:
                self._send(302, "", headers={"Location": "/login"})
            elif role in ("teacher", "admin"):
                self._send(200, "<html>pending</html>", ctype="text/html")
            else:
                self._send(403, "forbidden", ctype="text/plain")
            return
        self._send(404, "not found", ctype="text/plain")


def make_case(path, role, expected, request=None, method="POST", title="t"):
    return {
        "title": title, "method": method, "path": path, "role": role,
        "request": request or {}, "expectedStatus": expected,
        "assertions": ["断言文本用于人工核对"], "basedOn": ["API-01"],
    }


def serve():
    srv = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    srv.daemon_threads = True
    th = threading.Thread(target=srv.serve_forever, daemon=True)
    th.start()
    return srv, "http://127.0.0.1:%d" % srv.server_address[1]


def run_cases(base_url, cases):
    return E.run(base_url, [{"case": c} for c in cases], ENDPOINTS, ACCOUNTS, {}, timeout=5)


def test_json_kind_compares_business_code():
    srv, base = serve()
    try:
        res, summary = run_cases(base, [make_case("/sc/enroll", "student", 409, {"query": {"cid": 15}})])
        assert res[0]["kind"] == "json"
        assert res[0]["httpStatus"] == 200 and res[0]["observed"] == 409
        assert res[0]["matched"] and summary["matchRate"] == 1.0
    finally:
        srv.shutdown()


def test_json_kind_mismatch_recorded():
    srv, base = serve()
    try:
        res, summary = run_cases(base, [make_case("/sc/enroll", "student", 200, {"query": {"cid": 15}})])
        assert res[0]["observed"] == 409 and not res[0]["matched"]
        assert res[0]["note"] == "status_mismatch"
        assert summary["mismatched"] == 1 and summary["mismatchReasons"]["status_mismatch"] == 1
    finally:
        srv.shutdown()


def test_page_kind_compares_http_status_without_following_redirect():
    srv, base = serve()
    try:
        res, _ = run_cases(base, [
            make_case("/enroll/pending", "anonymous", 302, method="GET"),
            make_case("/enroll/pending", "student", 403, method="GET"),
            make_case("/enroll/pending", "teacher", 200, method="GET"),
        ])
        assert [(r["observed"], r["matched"]) for r in res] == [(302, True), (403, True), (200, True)]
        assert [r["httpStatus"] for r in res] == [302, 403, 200]
    finally:
        srv.shutdown()


def test_page_kind_student_my_courses():
    srv, base = serve()
    try:
        res, _ = run_cases(base, [make_case("/sc/myCourses", "student", 200, method="GET")])
        assert res[0]["kind"] == "page" and res[0]["matched"]
    finally:
        srv.shutdown()


def test_binding_substitutes_placeholder_and_removes_flag():
    srv, base = serve()
    try:
        case = make_case("/sc/enroll", "student", 200, {"query": {"cid": "valid_course_id"}})
        res0, _ = E.run(base, [{"case": case}], ENDPOINTS, ACCOUNTS, {}, timeout=5)
        assert res0[0]["placeholder"] and not res0[0]["matched"] and res0[0]["observed"] == 500
        SEEN["enroll_queries"].clear()
        res1, _ = E.run(base, [{"case": case}], ENDPOINTS, ACCOUNTS, {"valid_course_id": 9}, timeout=5)
        assert res1[0]["placeholder"] == [] and res1[0]["matched"] and SEEN["enroll_queries"] == ["9"]
    finally:
        srv.shutdown()


def test_chinese_placeholder_detected():
    req = {"query": {"cid": "已有成绩课程ID", "sid": "999"}}
    assert E.find_placeholders(req) == ["cid=已有成绩课程ID"]
    assert E.find_placeholders(req, {"已有成绩课程ID": 1}) == []


def test_bad_login_marks_role_login_failed():
    srv, base = serve()
    try:
        bad = dict(ACCOUNTS)
        bad["student"] = ["stu", "wrong"]
        res, summary = E.run(base, [{"case": make_case("/sc/enroll", "student", 200, {"query": {"cid": 9}})}],
                             ENDPOINTS, bad, {}, timeout=5)
        assert res[0]["note"] == "login_failed" and not res[0]["matched"]
        assert "student" in summary["loginErrors"]
    finally:
        srv.shutdown()


def test_unreachable_target_reports_request_error():
    res = E.execute_case({}, "http://127.0.0.1:9", make_case("/sc/myCourses", "anonymous", 200, method="GET"),
                         E.kind_map(ENDPOINTS), {}, timeout=1)
    assert res["note"] == "request_error" and res["observed"] is None and res["httpStatus"] == 0


def test_render_markdown_contains_summary_and_rows():
    srv, base = serve()
    try:
        res, summary = run_cases(base, [
            make_case("/sc/enroll", "student", 200, {"query": {"cid": 9}}),
            make_case("/sc/enroll", "student", 409, {"query": {"cid": 15}}),
        ])
        md = E.render_markdown(res, summary, base)
        assert "状态码符合 2" in md and "| 1 |" in md and "| 2 |" in md and "✅" in md
    finally:
        srv.shutdown()
