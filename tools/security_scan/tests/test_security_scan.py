# -*- coding: utf-8 -*-
"""security_scan 离线自测（pytest，不依赖真实 CourseHub 实例）。

用一个本地假服务器模拟 CourseHub 的关键响应，再按「正常 / 逐项注入缺陷」两种方式
验证 17 条检查的判定、报告渲染与退出码语义。
"""
import html
import http.server
import json
import threading
import urllib.parse
import uuid

import pytest

import security_scan as ss

CREDS = {("20240001", "123456"): "student",
         ("T2024012", "123456"): "teacher",
         ("admin", "123456"): "admin"}
ADMIN_PATHS = {"/enroll/admin/config", "/integration/outbox", "/integration/api/outbox",
               "/user/list", "/log/operationList"}
GET_PROTECTED = {"/enroll/my", "/enroll/api/my", "/enroll/pending", "/enroll/admin/config",
                 "/integration/outbox", "/integration/api/outbox", "/user/list",
                 "/sc/myCourses", "/log/operationList", "/account/changePassword"}
POST_PROTECTED = {"/enroll/apply", "/enroll/approve", "/enroll/admin/config",
                  "/integration/dispatch", "/sc/enroll", "/account/changePassword"}

STATE = {}
SESSIONS = {}
FAILS = {}
APPLIES = []


def reset_state(**overrides):
    STATE.clear()
    STATE.update({
        "missing_headers": False, "cookie_httponly": True, "cookie_samesite": True,
        "anon_open": False, "student_admin_open": False, "teacher_admin_open": False,
        "sqli_login": False, "search_sqli": False, "lockout": True, "leak": False,
        "server_header": False, "logout_noop": False,
    })
    STATE.update(overrides)
    SESSIONS.clear()
    FAILS.clear()
    APPLIES.clear()


class Handler(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def send_response(self, code, message=None):
        self.log_request(code)
        self.send_response_only(code, message)

    def _parse(self):
        parts = urllib.parse.urlsplit(self.path)
        return parts.path, urllib.parse.parse_qs(parts.query)

    def _role(self):
        cookie = self.headers.get("Cookie", "")
        token = None
        for part in cookie.split(";"):
            part = part.strip()
            if part.startswith("JSESSIONID="):
                token = part.split("=", 1)[1]
        return SESSIONS.get(token), token

    def _send(self, code, body="", extra=None, set_cookie=None, ctype="text/html; charset=utf-8"):
        data = body.encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        if not STATE["missing_headers"]:
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("X-Frame-Options", "SAMEORIGIN")
            self.send_header("Referrer-Policy", "strict-origin-when-cross-origin")
        if STATE["server_header"]:
            self.send_header("Server", "Apache-Coyote/1.1")
        for k, v in (extra or {}).items():
            self.send_header(k, v)
        for sc in (set_cookie or []):
            self.send_header("Set-Cookie", sc)
        self.end_headers()
        self.wfile.write(data)

    def _json(self, obj, set_cookie=None):
        self._send(200, json.dumps(obj, ensure_ascii=False), ctype="application/json; charset=utf-8",
                   set_cookie=set_cookie)

    def _redirect(self, location):
        self._send(302, "", extra={"Location": location})

    def _not_found(self, role):
        if STATE["leak"] and role:
            body = "<html>Whitelabel Error Page java.lang.NullPointerException at jhx.design.Service</html>"
        else:
            body = '{"status":404,"error":"Not Found"}'
        self._send(404, body)

    def _login(self, form):
        u = (form.get("username") or [""])[0]
        p = (form.get("password") or [""])[0]
        if STATE["sqli_login"] and "'" in u:
            return self._json({"code": 200, "msg": "ok"})
        role = CREDS.get((u, p))
        if role:
            token = uuid.uuid4().hex
            SESSIONS[token] = role
            sc = "JSESSIONID=%s; Path=/" % token
            if STATE["cookie_httponly"]:
                sc += "; HttpOnly"
            if STATE["cookie_samesite"]:
                sc += "; SameSite=Lax"
            return self._json({"code": 200, "msg": "ok"}, set_cookie=[sc])
        if u.startswith("scan_lock_"):
            FAILS[u] = FAILS.get(u, 0) + 1
            if FAILS[u] >= 5 and STATE["lockout"]:
                return self._json({"code": 429, "msg": "账号已锁定，请稍后再试"})
            return self._json({"code": 500, "msg": "密码错误，剩余%d次机会" % max(0, 5 - FAILS[u])})
        return self._json({"code": 500, "msg": "用户名或密码错误"})

    def _student_page(self, path):
        if path == "/enroll/api/my":
            obj = {"code": 200, "list": [{"id": 1, "status": "PENDING"}]}
            if STATE["leak"]:
                obj["password"] = "123456"
            return self._json(obj)
        if path == "/enroll/my":
            body = "<html>已选课程（4）"
            for reason in APPLIES:
                if reason:
                    body += "<li>%s</li>" % html.escape(reason)
            return self._send(200, body + "</html>")
        return self._send(200, "student page")

    def _admin_page(self, path):
        if path == "/integration/api/outbox":
            obj = {"code": 200, "summary": {"total": 0, "pending": 0, "dead": 0}}
            if STATE["leak"]:
                obj["secret"] = "hmac"
            return self._json(obj)
        return self._send(200, "admin page")

    def do_GET(self):
        path, qs = self._parse()
        role, token = self._role()
        if path == "/login":
            return self._send(200, "<html><form action=/login></form></html>")
        if path == "/logout":
            if token and not STATE["logout_noop"]:
                SESSIONS.pop(token, None)
            return self._send(302, "", extra={"Location": "/login"},
                              set_cookie=["rememberMe=deleteMe; Path=/; Max-Age=0; SameSite=Lax"])
        if path == "/home":
            return self._send(200, "home") if role else self._redirect("/login")
        if path == "/sc/list":
            if role not in ("teacher", "admin"):
                return self._send(403, "forbidden") if role else self._redirect("/login")
            s_name = (qs.get("sName") or [""])[0]
            n = 1 if (STATE["search_sqli"] and "'" in s_name) else 0
            return self._send(200, "<html>共 <b>%d</b> 条</html>" % n)
        if path in GET_PROTECTED:
            if role is None:
                if STATE["anon_open"]:
                    return self._send(200, '{"code":200,"leak":true}')
                return self._redirect("/login")
            if role == "student":
                if path in ADMIN_PATHS or path == "/enroll/pending":
                    if STATE["student_admin_open"] and path in ADMIN_PATHS:
                        return self._send(200, "admin page")
                    return self._send(403, "forbidden")
                return self._student_page(path)
            if role == "teacher":
                if path in ADMIN_PATHS:
                    if STATE["teacher_admin_open"]:
                        return self._send(200, "admin page")
                    return self._send(403, "forbidden")
                if path == "/enroll/pending":
                    body = "<html>" + "".join("<li>%s</li>" % html.escape(r) for r in APPLIES if r) + "</html>"
                    return self._send(200, body)
                return self._send(200, "teacher page")
            if role == "admin":
                return self._admin_page(path)
        return self._not_found(role)

    def do_POST(self):
        path, qs = self._parse()
        role, token = self._role()
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length).decode("utf-8") if length else ""
        form = urllib.parse.parse_qs(raw)
        if path == "/login":
            return self._login(form)
        if path == "/enroll/withdraw":
            APPLIES.clear()
            return self._json({"code": 200})
        if path in GET_PROTECTED or path in POST_PROTECTED or path == "/integration/retry":
            if role is None:
                if STATE["anon_open"]:
                    return self._send(200, '{"code":200}')
                return self._redirect("/login")
            if path == "/enroll/admin/config" and role != "admin":
                return self._send(403, "forbidden")
            if path in ("/integration/retry", "/integration/dispatch") and role != "admin":
                return self._send(403, "forbidden")
            if path == "/enroll/apply":
                reason = ((form.get("reason") or qs.get("reason") or [""])[0])
                APPLIES.append(reason)
                return self._json({"code": 200, "applyId": len(APPLIES), "status": "PENDING"})
            if path == "/enroll/withdraw":
                APPLIES.clear()
                return self._json({"code": 200})
            return self._json({"code": 200})
        return self._not_found(role)


@pytest.fixture(scope="module")
def base_url():
    reset_state()
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    yield "http://127.0.0.1:%d" % server.server_address[1]
    server.shutdown()
    server.server_close()


@pytest.fixture(autouse=True)
def fresh_state():
    reset_state()
    yield


def by_id(findings):
    return {f.id: f for f in findings}


def test_clean_instance_all_pass(base_url):
    findings = ss.run_scan(base_url)
    m = by_id(findings)
    assert len(findings) == 17
    fails = [f.id for f in findings if f.status in ("FAIL", "ERROR")]
    assert fails == [], fails
    assert m["XSS-01"].status == "SKIP"
    assert ss.should_fail(findings, "high") is False


def test_report_render_and_json(base_url):
    findings = ss.run_scan(base_url)
    md = ss.render_markdown(findings, base_url, "2026-12-19 12:00:00")
    assert "CourseHub 安全基线扫描报告" in md and "全部通过" in md
    for cid in ss.CHECKS:
        assert cid in md
    counts, by_sev = ss.summarize(findings)
    assert counts["PASS"] == 16 and counts["SKIP"] == 1 and counts["FAIL"] == 0
    assert sum(by_sev.values()) == 0
    payload = {"findings": [f.to_dict() for f in findings]}
    assert len(json.loads(json.dumps(payload))["findings"]) == 17


def test_missing_security_headers_detected(base_url):
    STATE["missing_headers"] = True
    m = by_id(ss.run_scan(base_url))
    assert m["HDR-01"].status == "FAIL" and m["HDR-02"].status == "FAIL"
    assert m["HDR-03"].status == "FAIL"
    assert ss.should_fail(list(m.values()), "high") is False
    assert ss.should_fail(list(m.values()), "medium") is True
    assert ss.should_fail(list(m.values()), "none") is False


def test_cookie_without_httponly_and_samesite(base_url):
    STATE["cookie_httponly"] = False
    STATE["cookie_samesite"] = False
    m = by_id(ss.run_scan(base_url))
    assert m["CKI-01"].status == "FAIL"
    assert m["CKI-02"].status == "FAIL"
    assert ss.should_fail(list(m.values()), "high") is True


def test_anonymous_open_detected(base_url):
    STATE["anon_open"] = True
    m = by_id(ss.run_scan(base_url))
    assert m["ANM-01"].status == "FAIL" and m["ANM-02"].status == "FAIL"
    # 匿名全部放行时「登出后旧会话失效」也无从成立，ANM-03 同样应报未通过
    assert m["ANM-03"].status == "FAIL"


def test_logout_noop_detected(base_url):
    STATE["logout_noop"] = True
    m = by_id(ss.run_scan(base_url))
    assert m["ANM-03"].status == "FAIL"


def test_student_privilege_escalation_detected(base_url):
    STATE["student_admin_open"] = True
    m = by_id(ss.run_scan(base_url))
    assert m["ATZ-02"].status == "FAIL"
    assert m["ATZ-01"].status == "PASS"


def test_teacher_privilege_escalation_detected(base_url):
    STATE["teacher_admin_open"] = True
    m = by_id(ss.run_scan(base_url))
    assert m["ATZ-01"].status == "FAIL"


def test_login_sqli_detected(base_url):
    STATE["sqli_login"] = True
    m = by_id(ss.run_scan(base_url))
    assert m["INJ-01"].status == "FAIL"


def test_search_sqli_detected(base_url):
    STATE["search_sqli"] = True
    m = by_id(ss.run_scan(base_url))
    assert m["INJ-02"].status == "FAIL"


def test_lockout_disabled_detected(base_url):
    STATE["lockout"] = False
    m = by_id(ss.run_scan(base_url))
    assert m["LCK-01"].status == "FAIL"


def test_info_leak_detected(base_url):
    STATE["leak"] = True
    STATE["server_header"] = True
    m = by_id(ss.run_scan(base_url))
    assert m["INF-01"].status == "FAIL"
    assert m["INF-02"].status == "FAIL"


def test_write_probe_xss_pass(base_url):
    findings = ss.run_scan(base_url, write_probes=True)
    m = by_id(findings)
    assert m["XSS-01"].status == "PASS", m["XSS-01"].detail
    assert APPLIES == []  # 写探针结束后已撤回清理
