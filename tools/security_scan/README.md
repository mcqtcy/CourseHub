# CourseHub 安全基线扫描（security_scan）

面向「Web 安全基线 + 权限越权 + 注入探针」的只读扫描器：对着一个运行中的 CourseHub 实例跑 **8 类 17 项检查**，产出 Markdown + JSON 报告；存在「高」级别未通过项时返回非 0 退出码，可直接做 CI 门禁。全部脚本**零第三方依赖**（标准库 `urllib` + `http.cookiejar`）。

## 目录

```
tools/security_scan/
├── security_scan.py                 # 扫描器主程序（检查、报告、退出码）
├── tests/
│   ├── conftest.py
│   └── test_security_scan.py        # 离线自测 13 条：本地假服务器 + 逐项注入缺陷
└── reports/
    ├── 2026-12-19_before_fix_report.md / .json   # 修复前首扫：通过 12 / 未通过 4（跳过 1）
    └── 2026-12-19_report.md / .json              # 修复后复扫（含写探针）：通过 17 / 未通过 0
```

## 检查项（17 项）

| 类别 | 编号 | 检查项 | 级别 | 判定方式 |
|---|---|---|---|---|
| 安全响应头 | HDR-01 | `X-Content-Type-Options: nosniff` | 中 | `GET /login` 响应头取值 |
| 安全响应头 | HDR-02 | `X-Frame-Options` 为 DENY/SAMEORIGIN | 中 | 同上 |
| 安全响应头 | HDR-03 | `Referrer-Policy` 存在且非 `unsafe-url` | 低 | 同上 |
| Cookie 属性 | CKI-01 | 会话 Cookie 带 `HttpOnly` | 高 | `POST /login` 的 `Set-Cookie`（去掉 deleteMe） |
| Cookie 属性 | CKI-02 | 会话 Cookie 带 `SameSite` | 中 | 同上 |
| Cookie 属性 | CKI-03 | HTTPS 下带 `Secure`；HTTP 本地实例只记录不判失败 | 低 | 按 `--base-url` 协议区分 |
| 未登录拦截 | ANM-01 | 未登录 GET 10 条受保护路由被拦截（302→/login 或 401/403，响应无 `code:200`） | 高 | 匿名会话逐条请求 |
| 未登录拦截 | ANM-02 | 未登录 POST 6 条受保护路由被拦截 | 高 | 匿名会话逐条提交 |
| 未登录拦截 | ANM-03 | 登录 → 登出 302 → 旧会话再访被拒 | 高 | 学生会话登出前后对比 |
| 越权访问 | ATZ-01 | 教师访问 5 条管理 GET + 3 条管理 POST 均为 403，本人 `/enroll/pending` 200，管理员配置页 200 | 高 | 教师 `T2024012` + 管理员对照 |
| 越权访问 | ATZ-02 | 学生访问 6 条管理/教师 GET + 1 条管理 POST 均为 403，本人 `/enroll/my` 200 | 高 | 学生 `20240001` |
| 注入探针 | INJ-01 | 两组登录 SQL 注入串均不成功、进不了 `/home` | 高 | `admin' OR '1'='1' -- ` 等 |
| 注入探针 | INJ-02 | `/sc/list?sName=' OR '1'='1` 返回 0 条且无 SQL 报错 | 高 | 教师会话 |
| 登录限流 | LCK-01 | 不存在的随机账号连续 5 次错密：前 4 次 500/剩余，第 5 次 429/锁定，第 6 次仍 429，其他账号登录正常 | 高 | 随机 `scan_lock_*` 账号，不碰真实账号 |
| 信息泄露 | INF-01 | 响应头无 `Server` / `X-Powered-By` | 低 | `GET /login` 响应头 |
| 信息泄露 | INF-02 | 404 页无 `Exception`/`Whitelabel`/`java.lang.`/`at jhx.` 等堆栈；`/enroll/api/my`、`/integration/api/outbox` 不含 `password`/`salt`/`secret` | 中 | 管理员 404 页 + 两个 JSON 接口 |
| 存储型 XSS | XSS-01 | 申请理由写入 `<img src=x onerror=alert(1)>` 后，学生 `/enroll/my` 与教师 `/enroll/pending` 均输出转义实体、无原始标签 | 高 | **仅 `--write-probes` 时执行**；结束后撤回申请并退掉测试课程 9/15 |

## 一键复跑

```bash
# 先起一个关闭验证码的测试实例（8081），不要对着 8080 日常实例跑写探针
CAPTCHA_ENABLED=false mvn spring-boot:run -Dspring-boot.run.arguments="--server.port=8081 --coursehub.captcha.enabled=false"

# 默认只读扫描 + 出报告
python tools/security_scan/security_scan.py \
  --base-url http://127.0.0.1:8081 \
  --out tools/security_scan/reports/2026-12-19_report.md \
  --json tools/security_scan/reports/2026-12-19_report.json

# 加写探针（XSS-01，写入后清理）
python tools/security_scan/security_scan.py --base-url http://127.0.0.1:8081 --write-probes \
  --out tools/security_scan/reports/2026-12-19_report.md --json tools/security_scan/reports/2026-12-19_report.json

# 扫描器自身离线自测（13 条，不联网、不需要启动实例）
python -m pytest tools/security_scan/tests -q
```

- 退出码：存在不低于 `--fail-on` 级别（默认 `high`，可选 `medium`/`low`/`none`）的未通过项时返回 `1`；连接失败返回 `2`。
- 登录限流与注入检查使用演示账号与随机不存在账号，不改真实账号密码；写探针只多一条申请记录，结束后撤回。

## 2026-12-19 实测：首扫发现问题 → 修复 → 复扫全绿

首扫（修复前，`reports/2026-12-19_before_fix_report`）：**通过 12 / 未通过 4 / 跳过 1**，未通过项为 3 个缺失的安全响应头（HDR-01/02/03，中/中/低）和会话 Cookie 缺 `SameSite`（CKI-02，中），其余 12 项（未登录拦截、教师/学生越权、登录与检索 SQL 注入、登录限流锁定、登出会话失效、堆栈与敏感字段检查）均通过。

修复（两处小改动）：

| 位置 | 改动 |
|---|---|
| `src/main/java/jhx/design/springboot/filter/SecurityHeadersFilter.java` | 新增过滤器（`@Order(HIGHEST_PRECEDENCE)`），所有响应加 `X-Content-Type-Options: nosniff`、`X-Frame-Options: SAMEORIGIN`、`Referrer-Policy: strict-origin-when-cross-origin`；不设 CSP，避免误伤页面内联脚本 |
| `src/main/resources/application.yml` | `server.servlet.session.cookie` 增加 `http-only: true` 与 `same-site: lax`，会话 Cookie 变为 `JSESSIONID=…; Path=/; HttpOnly; SameSite=Lax` |

复扫（修复后，`reports/2026-12-19_report`，含 `--write-probes`）：**通过 17 / 未通过 0 / 跳过 0 / 异常 0**，退出码 0。同时回归：`pytest tests/api` 33/33 通过（`COURSEHUB_BASE_URL=http://127.0.0.1:8081`）。

## 边界

- 只覆盖 HTTP 层基线项：响应头、Cookie 属性、鉴权/越权、常见注入、限流、信息泄露、存储型 XSS 转义；**不做漏洞利用、不做渗透测试、不替代人工安全评审**。
- 不检查业务逻辑漏洞（如审批金额篡改、并发竞态），并发一致性由 `tests/api` 与 `tests/java` 的既有用例覆盖。
- 扫描目标必须关闭图形验证码（测试实例口径）；对开启验证码的实例登录会失败，报告会把这些项记为「异常」。
- 报告里的 Cookie 值已打码（只留前 4 位）；报告不含任何账号密码。
