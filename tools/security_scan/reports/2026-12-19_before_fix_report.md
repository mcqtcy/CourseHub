# CourseHub 安全基线扫描报告

| 项 | 值 |
|---|---|
| 目标 | `http://127.0.0.1:8081` |
| 生成时间 | 2026-12-19 11:26:23 |
| 扫描器 | security_scan v1.0（纯标准库） |
| 检查项 | 共 17 项：通过 12、未通过 4、跳过 1、异常 0 |
| 未通过分级 | 高 0 / 中 3 / 低 1 |
| 结论 | 存在 4 项未通过（高 0 / 中 3 / 低 1） |

## 明细

| 编号 | 类别 | 检查项 | 级别 | 结果 | 说明 |
|---|---|---|---|---|---|
| HDR-01 | 安全响应头 | X-Content-Type-Options=nosniff | 中 | 未通过 | 响应头 缺失（X-Content-Type-Options: <无>） |
| HDR-02 | 安全响应头 | X-Frame-Options 防点击劫持 | 中 | 未通过 | 响应头 缺失（X-Frame-Options: <无>） |
| HDR-03 | 安全响应头 | Referrer-Policy 引荐来源策略 | 低 | 未通过 | 响应头 缺失（Referrer-Policy: <无>） |
| CKI-01 | Cookie 属性 | 会话 Cookie 带 HttpOnly | 高 | 通过 | 会话 Cookie 带 HttpOnly（JSESSIONID=1249***; Path=/; HttpOnly） |
| CKI-02 | Cookie 属性 | 会话 Cookie 带 SameSite | 中 | 未通过 | 会话 Cookie 缺 SameSite（JSESSIONID=1249***; Path=/; HttpOnly） |
| CKI-03 | Cookie 属性 | HTTPS 下会话 Cookie 带 Secure | 低 | 通过 | 目标为 HTTP 本地实例，Secure 不适用（生产需 HTTPS）；当前 未带（JSESSIONID=1249***; Path=/; HttpOnly） |
| ANM-01 | 未登录拦截 | 未登录 GET 受保护路由被拦截 | 高 | 通过 | 10 条受保护 GET 路由全部拦截 |
| ANM-02 | 未登录拦截 | 未登录 POST 受保护路由被拦截 | 高 | 通过 | 6 条受保护 POST 路由全部拦截 |
| ANM-03 | 未登录拦截 | 登出后旧会话立即失效 | 高 | 通过 | 登录 200 -> 登出 302 -> 旧会话访问被拒 |
| ATZ-01 | 越权访问 | 教师不能访问管理员接口（403） | 高 | 通过 | 教师访问 5 条管理 GET + 3 条管理 POST 全部 403，本人页面正常 |
| ATZ-02 | 越权访问 | 学生不能访问管理/教师接口（403） | 高 | 通过 | 学生访问 6 条管理/教师 GET + 1 条管理 POST 全部 403，本人页面正常 |
| INJ-01 | 注入探针 | 登录接口 SQL 注入无效 | 高 | 通过 | 两组注入串均未登录成功、未进入 /home（payload: OR '1'='1） |
| INJ-02 | 注入探针 | 课程检索 SQL 注入无效 | 高 | 通过 | 检索参数注入串返回 0 条且无 SQL 报错（payload: ' OR '1'='1） |
| LCK-01 | 登录限流 | 连续 5 次错密锁定且不波及其他账号 | 高 | 通过 | 第 5 次错密锁定、第 6 次仍锁、其他账号登录正常（测试账号: scan_lock_17e0f2d0） |
| INF-01 | 信息泄露 | 响应头不暴露服务端版本 | 低 | 通过 | 响应头未暴露服务端版本 |
| INF-02 | 信息泄露 | 错误页/接口不泄露堆栈与敏感字段 | 中 | 通过 | 404 页无堆栈，接口响应无 password/salt/secret |
| XSS-01 | 存储型 XSS | 申请理由存储型 XSS 被转义 | 高 | 跳过 | 未启用写探针（加 --write-probes 才跑；会写入一条申请并撤回） |

## 边界

- 默认只读：不写入业务数据；仅 `--write-probes` 时执行 XSS-01（写入后撤回申请并退回测试课程）。
- 登录限流检查使用随机不存在账号，不影响真实账号；登录注入/越权检查使用测试实例的演示账号。
- 目标实例需关闭图形验证码（启动参数 `--coursehub.captcha.enabled=false` 或 `CAPTCHA_ENABLED=false`）。
- 只覆盖 HTTP 层的基线项，不做漏洞利用、不做渗透测试、不替代人工安全评审。
- 退出码：存在不低于 `--fail-on`（默认 high）级别的未通过项时为 1，可用于 CI 门禁。
