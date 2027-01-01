# CourseHub 测试设计文档

> 版本 1.0 · 2026-12-19
> 需求依据：[PRD：教务选课与成绩管理](../product/PRD-教务选课与成绩管理.md)（BR-01～BR-11、§7 异常边界）与 [客户化配置、选课审批与外部集成](../enroll-approval-and-integration.md)。
> 对应资产：JUnit 82 条 + 接口自动化 38 条 + Playwright UI 9 条（合计 129 条，2027-01-01 补限流单测后全量口径），外加安全基线扫描 17 项。本文写**怎么设计**；用例清单、执行结果、缺陷与工具说明分别见 [test-cases.md](test-cases.md)、[test-report.md](test-report.md)、[defect-record.md](defect-record.md)、[tests/api/README.md](../../tests/api/README.md)、[tools/security_scan/README.md](../../tools/security_scan/README.md)。

## 1. 范围与用例编号

| 模块 | 需求来源 | 自动化资产 | 主要风险 |
|---|---|---|---|
| 一、选课业务 | PRD BR-01～BR-11、§7 异常边界 | JUnit `CourseTimeConflictTest` 5 条、`CourseControllerEnrollmentTest` 3 条；接口 API-01～API-13；UI-01～UI-09 | 时间冲突漏判、重复选课、并发提交写脏 |
| 二、客户化配置与审批流 | 审批与集成设计 §1～§3 | JUnit `EnrollPolicyTest` 8、`EnrollApplyStateMachineTest` 5、`IntegrationSignerTest` 6、`OutboxPolicyTest` 7、`MenuAuthorizationFilterEnrollAccessTest` 5；接口 API-A01～API-A10 | 非法配置生效、状态越权、并发重复审批、事务与投递不一致 |
| 三、安全与权限 | 审批与集成设计 §2 权限矩阵、[tools/security_scan/README.md](../../tools/security_scan/README.md) | 接口 API-S01～API-S10；JUnit `MenuAuthorizationFilterTest` 5 + `EnrollAccessTest` 5；UI-06；安全基线扫描 17 项 + 扫描器自测 13 条 | 未登录访问、水平/垂直越权、SQL 注入、存储型 XSS、口令爆破、敏感信息与响应头缺失 |

用例编号约定：API-01～API-13、UI-01～UI-09 沿用 [test-cases.md](test-cases.md)；**API-A01～A10** = `tests/api/test_enroll_approval_api.py` 的 10 个用例（同文件顺序）；**API-S01～S14** = `tests/api/test_security_api.py` 的 14 个用例（同文件顺序，S11～S14 为 2026-12-26 新增的跨教师写接口归属越权）。

## 2. 设计方法总览

| 方法 | 用在哪 | 设计示例 |
|---|---|---|
| 等价类 + 边界值 | 时间、节次、门数、分数、状态 | 节次相接算冲突、相隔算不冲突；门数上限 = 已选数 / 已选数 + 1；密码 5 位与 6 位 |
| 判定表 | 直接选课的放行条件 | 审批模式 开/关 × 冲突校验 开/关 × 时间窗 内/外 × 门数 未满/已满 |
| 状态迁移 | 选课申请单 | DRAFT 只能提交/撤回，PENDING 才能审批/撤回，APPROVED/REJECTED 为终态不可再动 |
| 权限矩阵（角色 × 入口） | 认证与授权 | 匿名 / 学生 / 教师 / 管理员 × 10 个受保护 GET + 6 个 POST + 管理员专属接口 |
| 错误推测 | 输入安全 | 登录与检索塞 SQL 注入串、申请理由塞 `<img onerror>`、参数追加 `sid=999/status=APPROVED/reviewerId=1/role=admin` |
| 并发交错 | 选课与审批 | `threading.Barrier` 齐发：5 线程选同一门课、2 线程选两门冲突课、2 线程审批同一张申请单 |
| 故障注入 | 集成 outbox | mock OA 注入 500×2 验证重试成功；达到 `max-retries` 转 DEAD 后重置重投 |
| 规则集扫描 | 安全基线 | 17 项检查分 8 类；扫描器另配 13 条离线自测，逐项向假服务器注入缺陷验证「能报出且退出码正确」 |

## 3. 模块一：选课业务

### 3.1 需求条款 → 测试点 → 用例

| 需求条款 | 测试点（设计方法） | 用例 | 层级 | 结果 |
|---|---|---|---|---|
| BR-01 同人同课只允许一条记录（`t_sc` 联合主键） | 首次选课成功；重复提交第二次被业务拒绝（等价类-重复）；**5 线程齐发同一门课只有 1 个成功**（并发） | API-08、API-11 | 接口 | 通过 |
| 选课时间冲突校验（PRD §4.1、前端 409） | 星期不同不冲突、节次重叠冲突、相接节次边界、时间字段为空兜底（单测 5 条）；选 cid 9 成功 → 选 cid 15（同为周五 1-2 节）返回 409 → 退课恢复 4 门；**2 线程分别选两门冲突课只成功 1 门** | `CourseTimeConflictTest` 5 条、API-07、API-12、UI-05 | 单测 + 接口 + UI | 通过；曾暴露 D-2026-1217-01 |
| BR-06 退课即删除、成绩随之消失 | 无成绩课程退课成功并恢复计数；已出成绩课程退课返回业务失败、页面不提供退课入口 | API-07、API-10、UI-04、UI-05 | 接口 + UI | 通过 |
| 选课人数统计（PRD §8 数据口径） | 按课程分组的计数结果转换（`Long` → `Integer` 等边界） | `CourseControllerEnrollmentTest` 3 条 | 单测 | 通过 |
| 教师批量录入校验（PRD 字段规则、成绩 0–100） | 分数 120 与格式错误行被跳过并计数、不落库；教师只能操作本人任教课程（越权 403）；按姓名检索成绩 | API-13、UI-07 | 接口 + UI | 通过 |
| 登录与会话（PRD §4.1） | 登录页空值/缺验证码提示、未知账号提示、学生/教师/管理员三角色登录与首页身份 | API-02、API-03、UI-01～UI-03 | 接口 + UI | 通过 |
| 我的选课与成绩单 | 已选 4 门基线、已出成绩不可退、加权均分/GPA/年级排名 | API-06、UI-04 | 接口 + UI | 通过 |
| 修改密码（最少 6 位） | 两次新密码不一致提示、原密码错误拒绝、新密码不足 6 位拒绝且原密码仍可登录 | UI-08、API-S09 | UI + 接口 | 通过 |
| 操作日志（AOP + Filter） | 管理员登录后日志页可见搜索框、角色下拉与总条数 | UI-09 | UI | 通过 |

### 3.2 关键设计说明

- **并发用例不只看 HTTP 200**：`/sc/enroll` 并发下全部返回 HTTP 200 的 JSON，因此断言看业务码分布与页面最终状态——5 线程选同一门课：`code=200` 恰好 1 个、其余 500，页面「已选」从 4 变 5；2 线程选冲突课：业务码恰好 `[200, 409]`，最终只多 1 门。
- **测试隔离**：独立 8081 实例并关闭验证码（`--coursehub.captcha.enabled=false`）；种子库学生 `20240001` 已选 4 门有成绩课程（cid 1/5/6/7）；测试只用无成绩课程 cid 9（周五 1-2 节）与 cid 15（同为周五 1-2 节），每条用例前后清理选课与未决申请单。
- **同一个人在同一门课上的并发**由 `for update` 锁学生行串行化，`enroll` 捕获 `DuplicateKeyException` 转成统一业务错误 JSON，不向前端暴露 500 异常页。

## 4. 模块二：客户化配置与审批流

### 4.1 配置项（`t_biz_config`，5 个键，保存即生效、无本地缓存）

| 配置键 | 设计方法 | 测试点 | 预期 | 用例 |
|---|---|---|---|---|
| `enroll.conflict_check.enabled`（默认 1） | 判定表 | 关闭后同时间段两门课都能选上；恢复开启后第二门返回 409 | 开关即时生效 | API-A09、`EnrollPolicyTest` |
| `enroll.window.start` / `end`（默认空） | 边界值 | 时间窗内可提交、窗外 409；留空不限；日期格式合法、结束不能早于开始 | 非法配置 400 且不落库 | API-A08、`EnrollPolicyTest` |
| `enroll.max_courses`（默认 0 不限） | 边界值 | 已选门数达到上限时 409；0 表示不限；门数须为非负整数 | 非法值 400 | API-A08、`EnrollPolicyTest` |
| `enroll.approval.required`（默认 0） | 判定表 | 开启后直接选课 409 并提示走申请单，审批通过仍能落选课；关闭后恢复直接选课 | 两种模式都能闭环 | API-A07 |
| 配置保存与默认值 | 回归 | 默认值下原有三层用例（JUnit + 接口 + UI）全通过；`EnrollPolicy.validateConfig` 校验非法值 | 默认与升级前行为一致 | `EnrollPolicyTest` 8 条、全量回归 |

### 4.2 审批状态机（DRAFT → PENDING → APPROVED / REJECTED，PENDING → WITHDRAWN）

| 当前状态 | 动作 | 操作人 / 条件 | 预期 | 用例 |
|---|---|---|---|---|
| — | 提交申请 | 学生本人 | 生成 PENDING，审批日志记录 SUBMIT | API-A01 |
| DRAFT | 提交 | 学生本人 | DRAFT → PENDING，随后管理员可通过 | API-A03 |
| DRAFT | 审批 | 教师 | 拒绝（草稿不能审批） | API-A03 |
| PENDING | 通过 | 任课教师 | APPROVED；同事务落选课（已选 4→5）；日志 APPROVE；outbox 生成 `ENROLL_APPROVED:{applyId}` | API-A01 |
| PENDING | 驳回 | 任课教师 | REJECTED；不落选课；记录审批意见；outbox 生成 `ENROLL_REJECTED:{applyId}` | API-A04 |
| PENDING | 撤回 | 学生本人 | WITHDRAWN；同一课程可重新申请 | API-A02 |
| 已有 DRAFT/PENDING | 再次提交同课申请 | 学生本人 | 409（生成列 `active_key` + 唯一索引 `uk_apply_active` 保证同人同课仅一张在途单） | API-A02 |
| PENDING | 2 线程并发通过 | 教师 / 管理员 | 仅 1 次成功、另 1 个 409；审批日志与 outbox 各仅 1 条（`UPDATE … WHERE status='PENDING'` 判影响行数） | API-A05 |
| PENDING | 审批 | 非任课教师 / 学生 | 403（教师只审 `course.tid == 自己 refId` 的课程；学生被权限过滤器拦截） | API-A06、API-S05 |
| APPROVED / REJECTED | 再审批 / 再撤回 | 任何人 | 拒绝（终态不可再流转） | API-A04 |

### 4.3 集成 outbox（审批结果 → 外部 OA）

| 设计点 | 测试点 | 落点 | 结果 |
|---|---|---|---|
| 与状态更新同事务写 outbox，`event_id` 唯一 | 审批通过 / 驳回后 outbox 各出现对应事件，重复写被唯一键忽略 | API-A01、API-A04 | 通过 |
| HMAC 签名、防重放、防篡改 | SHA-256 / HMAC 公开向量、改 payload 验签失败、±5 分钟时间戳窗口 | `IntegrationSignerTest` 6 条 | 通过 |
| 重试与死信策略 | 2xx 置 SENT 并回填回执号；408/429/5xx/超时按 `min(base·2^(n-1), max)` 退避；达到 `max-retries` 转 DEAD；其余 4xx 直接 DEAD；DEAD 可重置重投 | `OutboxPolicyTest` 7 条；docs/enroll-approval-and-integration.md §4 实测（正常 SENT、注入 500×2 重试成功、达上限转 DEAD 后重置重投成功） | 通过 |
| 对账页面与接口权限 | 学生 / 教师访问 `/integration/api/outbox` 等 403；管理员页面、summary 与 `/integration/dispatch` 正常 | API-A10、API-S05 | 通过 |

## 5. 模块三：安全与权限

### 5.1 权限矩阵（角色 × 入口）

| 角色 | 允许 | 拒绝并断言 | 用例 |
|---|---|---|---|
| 匿名 | 仅 `/login` 等公开入口 | 10 个受保护 GET、6 个受保护 POST 全部被拦（302 回登录页，不返回成功 JSON）；未登录访问 `/sc/myCourses` 302 | API-01、API-S01 |
| 学生 | 本人 `/sc/**`、`/enroll/my`、`/enroll/api/my`、申请/草稿/提交/撤回 | 4 个管理页、教师批量录入、审批接口、对账页/API 均 403；传 `sid=999` 只返回本人数据 | API-04、API-05、API-S06、API-A06、API-A10 |
| 教师 | 本人课程的成绩列表/检索、审批页与审批/驳回 | 管理员接口（配置页 GET/POST、outbox 页与 API、用户/日志列表、retry/dispatch）全部 403；审批非本人课程 403 | API-S05、API-A06、API-13 |
| 管理员 | 配置、审批（不限课程）、对账页/API、日志 | —（正常路径断言页面与 JSON 正常） | API-A03、API-A10、UI-09 |
| 会话生命周期 | 登录后会话可访问 | 登出后旧会话访问 `/enroll/api/my` 失效 | API-S02 |
| 参数防篡改 | 申请以会话身份为准 | 追加 `status=APPROVED`、`sid=999`、`reviewerId=1`、`role=admin` 不生效，状态仍 PENDING | API-S06 |

### 5.2 输入与输出安全

| 风险 | 探针 / 构造 | 预期 | 用例 |
|---|---|---|---|
| 登录 SQL 注入 | 用户名、密码分别带 `' OR '1'='1` 类注入串 | 均被拒绝且不留登录态 | API-S03 |
| 检索 SQL 注入 | `/sc/list?sName=' OR '1'='1`，分别走教师（内存过滤）与管理员（MyBatis `#{}` 预编译）两条路径 | 返回 0 条、无 SQL 报错 | API-S08 |
| 存储型 XSS | 申请理由写入 `<img src=x onerror=alert(1)>` | 学生「我的申请」与教师审批页输出转义实体 `&lt;img…&gt;`，不出现原始标签 | API-S07 |
| 口令爆破 / 限流 | 连续 5 次错误密码；第 6 次继续请求；换其他账号登录 | 第 5 次返回 429 并锁定 10 分钟、之后仍 429；其他账号不受影响 | API-S04 |
| 改密校验 | 原密码错误、新密码不足 6 位 | 均拒绝，原密码仍可登录 | API-S09 |
| 敏感字段泄露 | 访问 `/enroll/api/my`、`/integration/api/outbox` 检查响应 | 不含 password、salt、secret | API-S10 |
| 错误页泄露 | 管理员访问不存在页面；扫描器查版本头与 404 页面 | 无堆栈、无服务端版本号 | INF-01、INF-02（扫描器） |
| 安全响应头缺失 | `GET /login` 响应头 | `X-Content-Type-Options: nosniff`、`X-Frame-Options: SAMEORIGIN`、`Referrer-Policy: strict-origin-when-cross-origin` | HDR-01～HDR-03（扫描器） |
| 会话 Cookie 属性 | `POST /login` 的 `Set-Cookie` | 带 `HttpOnly`、`SameSite=Lax`；HTTPS 下带 `Secure`（本地 HTTP 实例只记录不判失败） | CKI-01～CKI-03（扫描器） |

### 5.3 安全基线扫描（17 项，8 类）

扫描器 `tools/security_scan/security_scan.py` 为纯标准库（`urllib` + `http.cookiejar`），默认只读；只有显式 `--write-probes` 才执行 XSS-01（写入申请理由后撤回申请并退掉测试课程），跑完清理数据。报告同时输出 Markdown 与 JSON，`--fail-on` 默认 high，未通过项达到阈值时返回非 0 退出码。

| 类别 | 编号 | 检查项 | 级别 | 首扫（修复前） | 复扫（修复后） |
|---|---|---|---|---|---|
| 安全响应头 | HDR-01 | `X-Content-Type-Options: nosniff` | 中 | 未通过（缺失） | 通过 |
| 安全响应头 | HDR-02 | `X-Frame-Options` 为 DENY / SAMEORIGIN | 中 | 未通过（缺失） | 通过 |
| 安全响应头 | HDR-03 | `Referrer-Policy` 存在且非 unsafe-url | 低 | 未通过（缺失） | 通过 |
| Cookie 属性 | CKI-01 | 会话 Cookie 带 `HttpOnly` | 高 | 通过 | 通过 |
| Cookie 属性 | CKI-02 | 会话 Cookie 带 `SameSite` | 中 | 未通过（缺失） | 通过 |
| Cookie 属性 | CKI-03 | HTTPS 下带 `Secure`；本地 HTTP 只记录 | 低 | 通过（不适用） | 通过 |
| 未登录拦截 | ANM-01 | 未登录 GET 受保护路由（10 条）被拦截 | 高 | 通过 | 通过 |
| 未登录拦截 | ANM-02 | 未登录 POST 受保护路由（6 条）被拦截 | 高 | 通过 | 通过 |
| 未登录拦截 | ANM-03 | 登出后旧会话立即失效 | 高 | 通过 | 通过 |
| 越权访问 | ATZ-01 | 教师访问 5 条管理 GET + 3 条管理 POST 全部 403 | 高 | 通过 | 通过 |
| 越权访问 | ATZ-02 | 学生访问 6 条管理/教师 GET + 1 条管理 POST 全部 403 | 高 | 通过 | 通过 |
| 注入探针 | INJ-01 | 登录接口两组 SQL 注入串均未成功、未进入 `/home` | 高 | 通过 | 通过 |
| 注入探针 | INJ-02 | 课程检索注入串返回 0 条且无 SQL 报错 | 高 | 通过 | 通过 |
| 登录限流 | LCK-01 | 连续 5 次错密锁定、第 6 次仍锁、其他账号正常 | 高 | 通过 | 通过 |
| 信息泄露 | INF-01 | 响应头不暴露服务端版本 | 低 | 通过 | 通过 |
| 信息泄露 | INF-02 | 404 页无堆栈；接口响应无 password/salt/secret | 中 | 通过 | 通过 |
| 存储型 XSS | XSS-01 | 申请理由存储型 XSS 被转义（需 `--write-probes`） | 高 | 跳过（未开写探针） | 通过 |

- **首扫结果**：17 项中通过 12、未通过 4、跳过 1；未通过为 HDR-01、HDR-02、HDR-03、CKI-02（中 3 / 低 1）。
- **修复**：新增 `SecurityHeadersFilter` 补三个响应头（不设 CSP，避免误伤页面内联脚本）；`application.yml` 的 `server.servlet.session.cookie` 增加 `http-only: true`、`same-site: lax`。
- **复扫**：加 `--write-probes` 共 17 项全部通过，退出码 0；随后回归接口自动化 34/34 通过。
- **扫描器自测**：`tools/security_scan/tests/test_security_scan.py` 13 条，用本地假服务器逐项注入缺陷（删响应头、去 SameSite、放行未登录、越权返回 200、注入串能登录、不锁定、泄露堆栈、XSS 不转义等），验证每项检查的判定与退出码；边界见 [tools/security_scan/README.md](../../tools/security_scan/README.md)（只覆盖 HTTP 层基线，不做漏洞利用或渗透测试）。

## 6. 执行结果与缺陷闭环

### 6.1 执行汇总（2026-12-26 复核）

| 测试层 | 命令 | 结果 |
|---|---|---|
| JUnit 5 单元测试 | `mvn -o test` | **78 / 78 通过**，0 失败 0 错误 |
| 接口自动化 | `pytest tests/api` | **38 / 38 通过**（原 13 + 审批流 10 + 安全与权限 14 + 容量并发 1） |
| UI 自动化（Playwright） | `pytest tests/ui` | **9 / 9 通过** |
| 安全基线扫描 | `security_scan.py --base-url http://127.0.0.1:8081` | 复扫 **17 / 17 通过**（修复前 12 过 4 未过 1 跳过） |
| 扫描器离线自测 | `pytest tools/security_scan/tests` | **13 / 13 通过** |

JUnit 82 条分项（16 个测试类）：`MD5UtilTest` 9、`UserServiceImplTest` 10、`MenuAuthorizationFilterTest` 5、`MenuAuthorizationFilterEnrollAccessTest` 5、`CourseTimeConflictTest` 5、`CourseControllerEnrollmentTest` 3、`EnrollPolicyTest` 8、`EnrollApplyStateMachineTest` 5、`IntegrationSignerTest` 6、`OutboxPolicyTest` 7，合计 63；新增 `PasswordUtilTest` 3、`ButtonPermissionCatalogTest` 3、`OutboxClaimServiceTest` 3、`OutboxDispatcherTest` 4、`CourseOwnershipGuardTest` 2，合计 78；2027-01-01 新增 `EnrollRateLimiterTest` 4，合计 82。

### 6.2 缺陷闭环

| 缺陷 | 发现方式 | 根因 | 修复与回归 |
|---|---|---|---|
| D-2026-1217-01 选课时间冲突校验失效，冲突课程可被选上 | Playwright UI 用例 `test_student_enroll_conflict_and_drop_flow` 等待「已选课程（5 门）」超时 | `ScoreMapper.xml` 的 `findSelectedCourses` 只查 `cid/cname/credit/tid/tname/score`，漏查 `day_of_week/start_section/end_section`，`Course.hasTimeConflict` 恒返回 false | 补齐三列并恢复种子时间值；回归 UI 9/9、`mvn test` 通过；同轮补 `for update` 行锁与 `DuplicateKeyException` 兜底，新增并发接口用例 API-11、API-12 |
| 安全基线 4 项（HDR-01/02/03、CKI-02） | 安全扫描器首扫 | 应用未输出三个安全响应头；会话 Cookie 未显式设置 SameSite | 新增 `SecurityHeadersFilter`，`application.yml` 设置 `http-only: true` 与 `same-site: lax`；复扫 17/17，接口自动化 34/34 |

### 6.3 AI 用例生成工具（只作草案）

`tools/ai_testgen/` 按 15 个接口契约与 34 条用例/缺陷知识库调用 GLM 生成 30 条 JSON 用例，经 8 项规则校验（必填字段、角色、状态码、断言、引用、查重）保留 24 条（80.0%），拦下契约状态码冲突 3 条、引用为空 3 条、角色越界 3 条；校验器离线自测 10 条。**生成结果只作草案，不自动并入 `tests/`**。执行适配器 `executor.py` 把 24 条合法用例发到独立测试库的 8081 实例上、按契约 `kind` 比较状态码：未绑定占位符符合 **11/24（45.8%）**，绑定 4 个种子占位符后 **14/24（58.3%）**；其余 10 条为前置状态未编排（3）、占位 `applyId` 未造数（4）、角色绑定单一（1）、语义/字段名错误（2）。规则校验解决结构，执行结果暴露前置数据与语义缺口。详见 [tools/ai_testgen/README.md](../../tools/ai_testgen/README.md)。

## 7. 未自动化与边界

- 未自动化：成绩四档（≥90 / 80–89.9 / 60–79.9 / <60）的边界值没有独立用例（现有用例覆盖成绩单展示与 GPA/排名）；BR-02 待选列表排除已选、BR-09 批量删除数量不一致回滚未单列自动化用例；Excel 导入导出大文件、跨浏览器（仅 Edge/Chromium）未覆盖。
- 未做：候补队列、抢课限流与容量变更审计历史；容量与防超卖已由接口并发用例覆盖（[capacity-and-oversell.md](capacity-and-oversell.md)）；性能方面 2026-12-22 补了本地 HTTP 压测并完成访问日志异步批量优化（[load-test-report.md](load-test-report.md)），未做生产级压测；登录锁定 10 分钟不在自动化里真实等待，只断言第 5 次 429 与后续仍 429，且使用随机不存在的用户名，不锁共享账号。
- 安全扫描边界：只覆盖 HTTP 层基线（响应头、Cookie、鉴权、越权、注入、限流、泄露、XSS 转义），不做漏洞利用、不做渗透测试、不替代人工安全评审。
- 维护约束：接口/UI 用例执行前启动 8081 独立实例并关闭验证码；`clean_config` fixture 在每条审批流用例前后把 5 项配置恢复默认值；扫描器的 XSS-01 会写数据，只有显式 `--write-probes` 才执行并在结束时清理。

## 8. 复跑入口

```bash
# 1) 单测（不依赖 MySQL）
mvn -o test

# 2) 接口 + UI（独立 8081 测试实例，验证码关闭）
mvn spring-boot:run "-Dspring-boot.run.arguments=--server.port=8081 --coursehub.captcha.enabled=false"
COURSEHUB_BASE_URL=http://127.0.0.1:8081 python -m pytest tests/api -q
python -m pytest tests/ui -q

# 3) 安全基线扫描（含 XSS 写探针时加 --write-probes）
python tools/security_scan/security_scan.py --base-url http://127.0.0.1:8081 \
  --write-probes --out tools/security_scan/reports/latest_report.md \
  --json tools/security_scan/reports/latest_report.json
python -m pytest tools/security_scan/tests -q
```
