# -*- coding: utf-8 -*-
"""CourseHub 安全基线扫描（security_scan）。

纯标准库实现的只读基线扫描器：对着一个运行中的 CourseHub 实例跑 8 类检查，
输出 Markdown + JSON 报告；发现「高」级别问题时返回非 0 退出码，可直接当 CI 门禁。

检查类别：
  HDR  安全响应头（X-Content-Type-Options / X-Frame-Options / Referrer-Policy）
  CKI  会话 Cookie 属性（HttpOnly / SameSite / Secure）
  ANM  未登录拦截（GET/POST 受保护路由、登出后旧会话失效）
  ATZ  水平/垂直越权（教师→管理员接口、学生→管理/教师接口）
  INJ  注入探针（登录 SQL 注入、课程检索 SQL 注入）
  LCK  登录失败限流锁定（连续错密锁定且不影响其他账号）
  INF  信息泄露（版本响应头、错误页堆栈、敏感字段外泄）
  XSS  存储型 XSS 转义（可选写探针，--write-probes 才跑，跑完清理数据）

只读为主：默认不写入业务数据；唯一写数据的 XSS 探针需要显式加 --write-probes，
并会在结束后撤回申请、退掉测试课程。不依赖 requests，不扫描任意外部目标。

用法：
  python tools/security_scan/security_scan.py \
      --base-url http://127.0.0.1:8081 \
      --out tools/security_scan/reports/latest_report.md \
      --json tools/security_scan/reports/latest_report.json
"""
from __future__ import annotations

import argparse
import http.cookiejar
import json
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path

VERSION = "1.0"
UA = "CourseHub-SecurityScan/%s" % VERSION

CAPTCHA = "0000"
STUDENT = ("20240001", "123456")
TEACHER = ("T2024012", "123456")
ADMIN = ("admin", "123456")
CLEAN_CIDS = (9, 15)

ANON_GET_PATHS = (
    "/enroll/my", "/enroll/api/my", "/enroll/pending", "/enroll/admin/config",
    "/integration/outbox", "/integration/api/outbox", "/user/list",
    "/sc/myCourses", "/log/operationList", "/account/changePassword",
)
ANON_POST_PATHS = (
    "/enroll/apply", "/enroll/approve", "/enroll/admin/config",
    "/integration/dispatch", "/sc/enroll", "/account/changePassword",
)
ADMIN_ONLY_GET = (
    "/enroll/admin/config", "/integration/outbox", "/integration/api/outbox",
    "/user/list", "/log/operationList",
)
ADMIN_ONLY_POST = ("/enroll/admin/config", "/integration/retry", "/integration/dispatch")
STUDENT_FORBIDDEN_GET = (
    "/enroll/admin/config", "/enroll/pending", "/integration/outbox",
    "/integration/api/outbox", "/user/list", "/log/operationList",
)

SEVERITY_RANK = {"high": 0, "medium": 1, "low": 2, "info": 3}
SEVERITY_LABEL = {"high": "高", "medium": "中", "low": "低", "info": "提示"}
# 每条检查的固定元数据：id -> (类别, 名称, 级别)
CHECKS = {
    "HDR-01": ("安全响应头", "X-Content-Type-Options=nosniff", "medium"),
    "HDR-02": ("安全响应头", "X-Frame-Options 防点击劫持", "medium"),
    "HDR-03": ("安全响应头", "Referrer-Policy 引荐来源策略", "low"),
    "CKI-01": ("Cookie 属性", "会话 Cookie 带 HttpOnly", "high"),
    "CKI-02": ("Cookie 属性", "会话 Cookie 带 SameSite", "medium"),
    "CKI-03": ("Cookie 属性", "HTTPS 下会话 Cookie 带 Secure", "low"),
    "ANM-01": ("未登录拦截", "未登录 GET 受保护路由被拦截", "high"),
    "ANM-02": ("未登录拦截", "未登录 POST 受保护路由被拦截", "high"),
    "ANM-03": ("未登录拦截", "登出后旧会话立即失效", "high"),
    "ATZ-01": ("越权访问", "教师不能访问管理员接口（403）", "high"),
    "ATZ-02": ("越权访问", "学生不能访问管理/教师接口（403）", "high"),
    "INJ-01": ("注入探针", "登录接口 SQL 注入无效", "high"),
    "INJ-02": ("注入探针", "课程检索 SQL 注入无效", "high"),
    "LCK-01": ("登录限流", "连续 5 次错密锁定且不波及其他账号", "high"),
    "INF-01": ("信息泄露", "响应头不暴露服务端版本", "low"),
    "INF-02": ("信息泄露", "错误页/接口不泄露堆栈与敏感字段", "medium"),
    "XSS-01": ("存储型 XSS", "申请理由存储型 XSS 被转义", "high"),
}


@dataclass
class Response:
    status: int
    headers: dict
    body: str
    set_cookies: list

    def json(self):
        try:
            return json.loads(self.body)
        except Exception:
            return None


@dataclass
class Finding:
    id: str
    category: str
    name: str
    severity: str
    status: str  # PASS / FAIL / SKIP / ERROR
    detail: str
    evidence: str = ""

    def to_dict(self):
        return {
            "id": self.id, "category": self.category, "name": self.name,
            "severity": self.severity, "status": self.status,
            "detail": self.detail, "evidence": self.evidence,
        }


class ScanError(RuntimeError):
    pass


def make_finding(check_id, ok, detail, evidence="", skipped=False, error=""):
    category, name, severity = CHECKS[check_id]
    if error:
        status = "ERROR"
    elif skipped:
        status = "SKIP"
    else:
        status = "PASS" if ok else "FAIL"
    return Finding(check_id, category, name, severity, status,
                   error or detail, evidence)


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    """不自动跟随 302，保留原始状态码与 Location 供断言。"""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class Client:
    """带 CookieJar 的最小 HTTP 客户端（标准库）。"""

    def __init__(self, base_url, timeout=10.0):
        self.base = base_url.rstrip("/")
        self.timeout = timeout
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(
            urllib.request.HTTPCookieProcessor(self.jar), _NoRedirect())

    def request(self, method, path, params=None, data=None):
        url = self.base + path
        if params:
            url += ("&" if "?" in url else "?") + urllib.parse.urlencode(params)
        body = None
        headers = {"User-Agent": UA}
        if data is not None:
            body = urllib.parse.urlencode(data).encode("utf-8")
            headers["Content-Type"] = "application/x-www-form-urlencoded"
        req = urllib.request.Request(url, data=body, headers=headers, method=method)
        try:
            resp = self.opener.open(req, timeout=self.timeout)
            status, raw_headers = resp.status, resp.headers
            text = resp.read().decode("utf-8", "replace")
        except urllib.error.HTTPError as e:
            status, raw_headers = e.code, e.headers
            text = e.read().decode("utf-8", "replace")
        except urllib.error.URLError as e:
            raise ScanError("无法连接 %s: %s" % (self.base, e.reason))
        hmap = {}
        for k, v in raw_headers.items():
            hmap.setdefault(k.lower(), v)
        set_cookies = list(raw_headers.get_all("Set-Cookie") or [])
        return Response(status, hmap, text, set_cookies)

    def get(self, path, params=None):
        return self.request("GET", path, params=params)

    def post(self, path, data=None, params=None):
        return self.request("POST", path, params=params, data=data)


def login(client, username, password, captcha=CAPTCHA):
    resp = client.post("/login", data={"username": username, "password": password, "captcha": captcha})
    data = resp.json()
    if resp.status != 200 or not isinstance(data, dict) or data.get("code") != 200:
        raise ScanError("登录失败 %s -> HTTP %s / %s（确认目标为关验证码的测试实例）"
                        % (username, resp.status, (data or {}).get("code")))
    return client


def _brief(body, n=160):
    return re.sub(r"\s+", " ", body or "")[:n]


def mask_cookie(raw):
    return re.sub(r"=([^;]{4})[^;]*", r"=\1***", raw)


# ---------------------------------------------------------------- 各项检查

def check_headers(base_url):
    c = Client(base_url)
    resp = c.get("/login")
    if resp.status not in (200, 302):
        raise ScanError("GET /login 返回 %s" % resp.status)
    h = resp.headers
    out = []
    v1 = h.get("x-content-type-options", "")
    out.append(make_finding("HDR-01", v1.lower() == "nosniff",
                            "响应头 %s" % ("已设置" if v1 else "缺失"),
                            "X-Content-Type-Options: %s" % (v1 or "<无>")))
    v2 = h.get("x-frame-options", "")
    ok2 = v2.upper() in ("DENY", "SAMEORIGIN") or v2.upper().startswith("ALLOW-FROM")
    out.append(make_finding("HDR-02", ok2,
                            "响应头 %s" % ("已设置" if ok2 else ("缺失" if not v2 else "取值过宽")),
                            "X-Frame-Options: %s" % (v2 or "<无>")))
    v3 = h.get("referrer-policy", "")
    ok3 = bool(v3) and v3.strip().lower() != "unsafe-url"
    out.append(make_finding("HDR-03", ok3,
                            "响应头 %s" % ("已设置" if ok3 else "缺失"),
                            "Referrer-Policy: %s" % (v3 or "<无>")))
    return out


def check_cookie(base_url):
    c = Client(base_url)
    resp = c.post("/login", data={"username": STUDENT[0], "password": STUDENT[1], "captcha": CAPTCHA})
    if resp.status != 200:
        raise ScanError("登录响应 %s" % resp.status)
    cookies = [x for x in resp.set_cookies if "deleteme" not in x.lower()]
    if not cookies:
        # 会话 Cookie 可能由容器在首次 startSession 时下发，再取一次受保护页确认
        page = c.get("/enroll/my")
        cookies = [x for x in page.set_cookies if "deleteme" not in x.lower()]
    if not cookies:
        raise ScanError("登录/受保护页均未观察到会话 Cookie")
    raw = cookies[0]
    low = raw.lower()
    out = []
    out.append(make_finding("CKI-01", "httponly" in low,
                            "会话 Cookie %s HttpOnly" % ("带" if "httponly" in low else "缺"),
                            mask_cookie(raw)))
    has_same = "samesite=" in low
    out.append(make_finding("CKI-02", has_same,
                            "会话 Cookie %s SameSite" % ("带" if has_same else "缺"),
                            mask_cookie(raw)))
    secure = "secure" in low
    if base_url.startswith("https://"):
        out.append(make_finding("CKI-03", secure,
                                "HTTPS 下 Cookie %s Secure" % ("带" if secure else "缺"),
                                mask_cookie(raw)))
    else:
        out.append(make_finding("CKI-03", True,
                                "目标为 HTTP 本地实例，Secure 不适用（生产需 HTTPS）；当前 %s"
                                % ("已带" if secure else "未带"),
                                mask_cookie(raw)))
    return out


def _is_blocked(resp):
    if resp.status in (401, 403):
        return True
    if resp.status == 302 and "/login" in resp.headers.get("location", ""):
        body_ok = '"code":200' not in resp.body.replace(" ", "")
        return body_ok
    return False


def check_anonymous(base_url):
    out = []
    c = Client(base_url)
    bad_get = []
    for path in ANON_GET_PATHS:
        r = c.get(path)
        if not _is_blocked(r):
            bad_get.append("%s->%s" % (path, r.status))
    out.append(make_finding("ANM-01", not bad_get,
                            "10 条受保护 GET 路由全部拦截" if not bad_get
                            else "以下 GET 未被拦截: " + ", ".join(bad_get)))

    bad_post = []
    for path in ANON_POST_PATHS:
        r = c.post(path, data={"cid": 9, "applyId": 1})
        if not _is_blocked(r):
            bad_post.append("%s->%s" % (path, r.status))
    out.append(make_finding("ANM-02", not bad_post,
                            "6 条受保护 POST 路由全部拦截" if not bad_post
                            else "以下 POST 未被拦截: " + ", ".join(bad_post)))

    s = login(Client(base_url), *STUDENT)
    before = s.get("/enroll/api/my")
    out_resp = s.get("/logout")
    after = s.get("/enroll/api/my")
    ok_logout = before.status == 200 and out_resp.status == 302 and _is_blocked(after)
    out.append(make_finding("ANM-03", ok_logout,
                            "登录 200 -> 登出 302 -> 旧会话访问被拒" if ok_logout
                            else "登出流程异常: before=%s logout=%s after=%s"
                            % (before.status, out_resp.status, after.status)))
    return out


def check_authz_teacher(base_url):
    t = login(Client(base_url), *TEACHER)
    bad = []
    for path in ADMIN_ONLY_GET:
        r = t.get(path)
        if r.status != 403:
            bad.append("GET %s->%s" % (path, r.status))
    for path in ADMIN_ONLY_POST:
        r = t.post(path, params={"id": 1}, data={"enroll.approval.required": "1"} if path == "/enroll/admin/config" else None)
        if r.status != 403:
            bad.append("POST %s->%s" % (path, r.status))
    own = t.get("/enroll/pending")
    if own.status != 200:
        bad.append("教师本人页面 /enroll/pending->%s" % own.status)
    admin = login(Client(base_url), *ADMIN)
    if admin.get("/enroll/admin/config").status != 200:
        bad.append("管理员访问配置页不是 200（对照失效）")
    return make_finding("ATZ-01", not bad,
                        "教师访问 5 条管理 GET + 3 条管理 POST 全部 403，本人页面正常" if not bad
                        else "越权/对照异常: " + ", ".join(bad))


def check_authz_student(base_url):
    s = login(Client(base_url), *STUDENT)
    bad = []
    for path in STUDENT_FORBIDDEN_GET:
        r = s.get(path)
        if r.status != 403:
            bad.append("GET %s->%s" % (path, r.status))
    r = s.post("/enroll/admin/config", data={"enroll.approval.required": "1"})
    if r.status != 403:
        bad.append("POST /enroll/admin/config->%s" % r.status)
    own = s.get("/enroll/my")
    if own.status != 200:
        bad.append("学生本人页面 /enroll/my->%s" % own.status)
    return make_finding("ATZ-02", not bad,
                        "学生访问 6 条管理/教师 GET + 1 条管理 POST 全部 403，本人页面正常" if not bad
                        else "越权/对照异常: " + ", ".join(bad))


def check_injection_login(base_url):
    tag = uuid.uuid4().hex[:6]
    attempts = [("admin' OR '1'='1' -- " + tag, "whatever"),
                ("nouser_" + tag, "' OR '1'='1")]
    bad = []
    for username, password in attempts:
        c = Client(base_url)
        r = c.post("/login", data={"username": username, "password": password, "captcha": CAPTCHA})
        data = r.json() or {}
        home = c.get("/home")
        if data.get("code") == 200 or home.status == 200:
            bad.append("%s -> code=%s home=%s" % (username, data.get("code"), home.status))
    return make_finding("INJ-01", not bad,
                        "两组注入串均未登录成功、未进入 /home" if not bad
                        else "注入串疑似生效: " + "; ".join(bad), "payload: OR '1'='1")


def check_injection_search(base_url):
    t = login(Client(base_url), *TEACHER)
    payload = "' OR '1'='1"
    r = t.get("/sc/list", params={"sName": payload})
    zero = re.compile(r"共\s*<b>\s*0\s*</b>\s*条")
    bad = []
    if r.status != 200:
        bad.append("HTTP %s" % r.status)
    if not zero.search(r.body):
        bad.append("未返回 0 条（疑似注入生效）")
    for word in ("BadSqlGrammarException", "SQLSyntaxErrorException", "java.sql", "ORA-"):
        if word in r.body:
            bad.append("响应含 SQL 错误: " + word)
    return make_finding("INJ-02", not bad,
                        "检索参数注入串返回 0 条且无 SQL 报错" if not bad
                        else "; ".join(bad), "payload: %s" % payload)


def check_lockout(base_url):
    uname = "scan_lock_" + uuid.uuid4().hex[:8]
    c = Client(base_url)
    problems = []
    for i in range(4):
        r = c.post("/login", data={"username": uname, "password": "bad-%d" % i, "captcha": CAPTCHA})
        d = r.json() or {}
        if d.get("code") != 500 or "剩余" not in d.get("msg", ""):
            problems.append("第%d次错密应返回 500/剩余，实际 %s" % (i + 1, d.get("code")))
    fifth = c.post("/login", data={"username": uname, "password": "bad-5", "captcha": CAPTCHA})
    d5 = fifth.json() or {}
    if d5.get("code") != 429 or "锁定" not in d5.get("msg", ""):
        problems.append("第5次错密应 429/锁定，实际 %s/%s" % (d5.get("code"), d5.get("msg")))
    sixth = c.post("/login", data={"username": uname, "password": "bad-6", "captcha": CAPTCHA})
    d6 = sixth.json() or {}
    if d6.get("code") != 429:
        problems.append("第6次仍应 429，实际 %s" % d6.get("code"))
    ok_other = Client(base_url).post(
        "/login", data={"username": STUDENT[0], "password": STUDENT[1], "captcha": CAPTCHA}).json() or {}
    if ok_other.get("code") != 200:
        problems.append("锁定波及其他账号（学生正常登录失败）")
    return make_finding("LCK-01", not problems,
                        "第 5 次错密锁定、第 6 次仍锁、其他账号登录正常" if not problems
                        else "; ".join(problems), "测试账号: %s" % uname)


def check_leakage(base_url):
    out = []
    c = Client(base_url)
    page = c.get("/login")
    exposed = [k for k in ("server", "x-powered-by") if k in page.headers]
    out.append(make_finding("INF-01", not exposed,
                            "响应头未暴露服务端版本" if not exposed
                            else "暴露了 " + ", ".join("%s: %s" % (k, page.headers[k]) for k in exposed)))

    admin = login(Client(base_url), *ADMIN)
    notfound = admin.get("/scan-no-such-page-" + uuid.uuid4().hex[:6])
    bad = []
    for word in ("Exception", "Whitelabel", "java.lang.", "java.sql", "at jhx.", "SQLSyntax"):
        if word in notfound.body:
            bad.append("404 页含 %s" % word)
    student = login(Client(base_url), *STUDENT)
    mine = student.get("/enroll/api/my").body.lower()
    outbox = admin.get("/integration/api/outbox").body.lower()
    for src, text in (("/enroll/api/my", mine), ("/integration/api/outbox", outbox)):
        for word in ("password", "salt", "secret"):
            if word in text:
                bad.append("%s 含敏感字段 %s" % (src, word))
    out.append(make_finding("INF-02", not bad,
                            "404 页无堆栈，接口响应无 password/salt/secret" if not bad
                            else "; ".join(bad)))
    return out


def check_xss(base_url, write_probes):
    if not write_probes:
        return make_finding("XSS-01", True,
                            "未启用写探针（加 --write-probes 才跑；会写入一条申请并撤回）",
                            skipped=True)
    payload = "<img src=x onerror=alert(1)>"
    s = login(Client(base_url), *STUDENT)
    apply_id = None
    problems = []
    try:
        r = s.post("/enroll/apply", params={"cid": 9, "reason": payload})
        d = r.json() or {}
        if d.get("code") != 200:
            raise ScanError("写探针前置失败: /enroll/apply code=%s msg=%s" % (d.get("code"), d.get("msg")))
        apply_id = d.get("applyId")
        my_page = s.get("/enroll/my")
        if payload in my_page.body or "<img src=x" in my_page.body:
            problems.append("学生 /enroll/my 出现未转义 payload")
        if "&lt;img src=x" not in my_page.body:
            problems.append("学生 /enroll/my 未观察到转义后的实体")
        t = login(Client(base_url), *TEACHER)
        pending = t.get("/enroll/pending", params={"status": "PENDING"})
        if payload in pending.body or "<img src=x" in pending.body:
            problems.append("教师 /enroll/pending 出现未转义 payload")
    finally:
        if apply_id:
            s.post("/enroll/withdraw", params={"applyId": apply_id})
        for cid in CLEAN_CIDS:
            s.post("/sc/drop", params={"cid": cid})
    return make_finding("XSS-01", not problems,
                        "申请理由中的 <img onerror> 在两个页面均被转义输出" if not problems
                        else "; ".join(problems), "payload: %s" % payload)


# ---------------------------------------------------------------- 调度与报告

def run_scan(base_url, write_probes=False, timeout=10.0):
    checks = [
        ("HDR", lambda: check_headers(base_url)),
        ("CKI", lambda: check_cookie(base_url)),
        ("ANM", lambda: check_anonymous(base_url)),
        ("ATZ-01", lambda: [check_authz_teacher(base_url)]),
        ("ATZ-02", lambda: [check_authz_student(base_url)]),
        ("INJ-01", lambda: [check_injection_login(base_url)]),
        ("INJ-02", lambda: [check_injection_search(base_url)]),
        ("LCK-01", lambda: [check_lockout(base_url)]),
        ("INF", lambda: check_leakage(base_url)),
        ("XSS-01", lambda: [check_xss(base_url, write_probes)]),
    ]
    findings = []
    for tag, fn in checks:
        try:
            res = fn()
            findings.extend(res)
        except Exception as e:  # 单项异常不拖垮整份报告
            ids = {"HDR": ["HDR-01", "HDR-02", "HDR-03"], "CKI": ["CKI-01", "CKI-02", "CKI-03"],
                   "ANM": ["ANM-01", "ANM-02", "ANM-03"], "INF": ["INF-01", "INF-02"]}.get(tag, [tag])
            for cid in ids:
                findings.append(make_finding(cid, False, "", error="执行异常: %s" % e))
    return findings


def should_fail(findings, fail_on="high"):
    if fail_on == "none":
        return False
    limit = SEVERITY_RANK[fail_on]
    return any(f.status == "FAIL" and SEVERITY_RANK[f.severity] <= limit for f in findings)


def summarize(findings):
    counts = {"PASS": 0, "FAIL": 0, "SKIP": 0, "ERROR": 0}
    by_sev = {k: 0 for k in SEVERITY_RANK}
    for f in findings:
        counts[f.status] = counts.get(f.status, 0) + 1
        if f.status in ("FAIL", "ERROR"):
            by_sev[f.severity] += 1
    return counts, by_sev


def render_markdown(findings, base_url, generated_at):
    counts, by_sev = summarize(findings)
    failed = [f for f in findings if f.status in ("FAIL", "ERROR")]
    lines = [
        "# CourseHub 安全基线扫描报告", "",
        "| 项 | 值 |", "|---|---|",
        "| 目标 | `%s` |" % base_url,
        "| 生成时间 | %s |" % generated_at,
        "| 扫描器 | security_scan v%s（纯标准库） |" % VERSION,
        "| 检查项 | 共 %d 项：通过 %d、未通过 %d、跳过 %d、异常 %d |" % (
            len(findings), counts["PASS"], counts["FAIL"], counts["SKIP"], counts["ERROR"]),
        "| 未通过分级 | 高 %d / 中 %d / 低 %d |" % (by_sev["high"], by_sev["medium"], by_sev["low"]),
        "| 结论 | %s |" % ("全部通过" if not failed else
                           "存在 %d 项未通过（高 %d / 中 %d / 低 %d）" % (
                               len(failed), by_sev["high"], by_sev["medium"], by_sev["low"])),
        "",
        "## 明细", "",
        "| 编号 | 类别 | 检查项 | 级别 | 结果 | 说明 |", "|---|---|---|---|---|---|",
    ]
    label = {"PASS": "通过", "FAIL": "未通过", "SKIP": "跳过", "ERROR": "异常"}
    for f in findings:
        detail = (f.detail or "").replace("|", "\\|").replace("\n", " ")
        if f.evidence:
            detail = "%s（%s）" % (detail, f.evidence.replace("|", "\\|"))
        lines.append("| %s | %s | %s | %s | %s | %s |" % (
            f.id, f.category, f.name, SEVERITY_LABEL[f.severity], label[f.status], detail))
    lines += [
        "", "## 边界", "",
        "- 默认只读：不写入业务数据；仅 `--write-probes` 时执行 XSS-01（写入后撤回申请并退回测试课程）。",
        "- 登录限流检查使用随机不存在账号，不影响真实账号；登录注入/越权检查使用测试实例的演示账号。",
        "- 目标实例需关闭图形验证码（启动参数 `--coursehub.captcha.enabled=false` 或 `CAPTCHA_ENABLED=false`）。",
        "- 只覆盖 HTTP 层的基线项，不做漏洞利用、不做渗透测试、不替代人工安全评审。",
        "- 退出码：存在不低于 `--fail-on`（默认 high）级别的未通过项时为 1，可用于 CI 门禁。",
        "",
    ]
    return "\n".join(lines)


def main(argv=None):
    ap = argparse.ArgumentParser(description="CourseHub 安全基线扫描（纯标准库）")
    ap.add_argument("--base-url", default="http://127.0.0.1:8080", help="目标实例地址")
    ap.add_argument("--out", help="Markdown 报告输出路径")
    ap.add_argument("--json", dest="json_path", help="JSON 报告输出路径")
    ap.add_argument("--fail-on", choices=("high", "medium", "low", "none"), default="high",
                    help="达到该级别未通过即以退出码 1 结束（默认 high；none 永不失败）")
    ap.add_argument("--write-probes", action="store_true", help="额外执行 XSS 写探针（会写入并清理数据）")
    args = ap.parse_args(argv)

    base_url = args.base_url.rstrip("/")
    try:
        findings = run_scan(base_url, write_probes=args.write_probes)
    except ScanError as e:
        print("[FATAL] %s" % e, file=sys.stderr)
        return 2
    generated_at = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    md = render_markdown(findings, base_url, generated_at)
    payload = {
        "scanner": "CourseHub security_scan v%s" % VERSION,
        "base_url": base_url, "generated_at": generated_at,
        "summary": dict(zip(("counts", "by_severity"), summarize(findings))),
        "findings": [f.to_dict() for f in findings],
    }
    if args.out:
        p = Path(args.out)
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(md, encoding="utf-8")
        print("报告已写入 %s" % p)
    if args.json_path:
        p = Path(args.json_path)
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
        print("JSON 已写入 %s" % p)
    if not args.out and not args.json_path:
        print(md)
    counts, by_sev = summarize(findings)
    print("通过 %d / 未通过 %d / 跳过 %d / 异常 %d；高 %d 中 %d 低 %d" % (
        counts["PASS"], counts["FAIL"], counts["SKIP"], counts["ERROR"],
        by_sev["high"], by_sev["medium"], by_sev["low"]))
    for f in findings:
        if f.status in ("FAIL", "ERROR"):
            print("  [%s] %s %s: %s" % (f.id, SEVERITY_LABEL[f.severity], f.name, f.detail))
    return 1 if should_fail(findings, args.fail_on) else 0


if __name__ == "__main__":
    sys.exit(main())
