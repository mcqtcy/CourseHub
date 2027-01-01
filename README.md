# CourseHub

[![CI](https://github.com/mcqtcy/CourseHub/actions/workflows/ci.yml/badge.svg)](https://github.com/mcqtcy/CourseHub/actions/workflows/ci.yml)
![License](https://img.shields.io/badge/License-MIT-green.svg)
![Java](https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.2-6DB33F?logo=springboot&logoColor=white)
![MySQL](https://img.shields.io/badge/MySQL-8-4479A1?logo=mysql&logoColor=white)

> 教务选课管理系统：Spring Boot 3 + MyBatis + MySQL + Shiro 服务端渲染，覆盖课程、教师、学生、成绩、选课五块业务，重点做权限、并发一致性与可验证的工程化。

<p align="center">
  <img src="tests/ui/test-results/test_student_enroll_conflict_and_drop_flow.png" width="49%" alt="学生选课页">
  <img src="tests/ui/test-results/test_teacher_score_search.png" width="49%" alt="教师成绩管理页">
</p>

| 核心数字 | 结果 |
|---|---|
| 规模 | 77 个业务 Java 类、15 张表、28 个页面，约 7400 行代码 |
| 权限 | 菜单（URL 前缀）+ 角色 + 按钮权限码 + 数据权限（教师/学生只看本人数据） |
| 并发一致性 | 选课行锁防超卖（10 并发抢 3 名额恰好 3 成功）；满员进候补队列、退课同事务自动递补队首；每学生选课/退课滑动窗口限流（默认 10 秒 5 次，超出 429）；审批 CAS；outbox `FOR UPDATE SKIP LOCKED` 多实例领取 + 签名回调 + 退避重试 |
| 性能 | 访问日志异步批量落库后，200 并发 QPS 175–202 → 564–1009（2026-12-22）；索引与 SQL 优化后同脚本复测 200 并发 QPS 889–962、P95 0.40–0.50s（2027-01-01，暖机口径） |
| 测试与 CI | JUnit **82** + 接口自动化 **38** + Playwright UI **9** = 129 条；GitHub Actions 含 MySQL 8 service |
| 安全 | BCrypt 懒升级、登录失败 5 次锁定、安全基线扫描 17/17 通过 |

**30 秒上手**（需本机 MySQL 8 + JDK 17）：

```bash
mysql -u root -p < sql/course_sys.sql   # 首次建库
./run.sh                                 # Windows 双击 启动.bat；访问 http://localhost:8080
# 演示账号：admin / 123456（管理员）、20240001 / 123456（学生）、T2024001 / 123456（教师）
```

> 文档入口：[docs/database.md](docs/database.md) · [docs/auth-flow.md](docs/auth-flow.md) · [docs/design-patterns.md](docs/design-patterns.md) · [docs/testing/](docs/testing/)；更完整的说明保留在下方。

<details>
<summary><b>English TL;DR</b></summary>

> **English TL;DR** — A Spring Boot 3 + MyBatis + MySQL + Shiro course-selection system: 77 business Java classes, 15 tables, 28 server-rendered pages, menu/role/button/data-level permissions, BCrypt password hashing with lazy migration from MD5, account binding and migration, configurable business rules, an enrollment-approval workflow with CAS state transitions, course capacity with row-lock anti-oversell, a waitlist with automatic promotion on drop, per-student enrollment rate limiting, async batched access logging, a transactional outbox with HMAC-SHA256 signed callbacks and exponential-backoff retries, Excel import/export, recommender experiments, and 82 JUnit + 38 API + 9 Playwright UI tests in GitHub Actions CI.

</details>

教务选课管理系统，Spring Boot 3 + MyBatis + Shiro，服务端渲染，没有前后端分离。

项目源自《Java Web 应用开发》课程设计，原目录名 `kcsj`，整理为仓库时改为 CourseHub。2026-12-17 做了一次账号体系改造：登录名改成学号 / 教工号，账号绑定师生档案，每个账号独立盐、支持本人自助改密，老库启动即自动升级。规模为 77 个业务 Java 类、约 7400 行代码，15 张表、28 个页面（experiment 目录含 3 个实验/演示类，不含启动类），覆盖课程、教师、学生、成绩、选课五块增删改查，另有菜单级权限、操作日志、Excel 导入导出和两张 ECharts 统计图。2026-12-18 新增客户化业务规则配置、选课申请审批流和审批结果对外集成（outbox + 签名回调 + 退避重试）。2026-12-23 补充账号安全与查询优化：BCrypt 密码（老 MD5 登录时懒升级）、登录失败 5 次锁定 10 分钟并持久化到 `t_login_attempt`、按钮级权限码、`t_sc(cid)` 等索引、`course_list` 教师 SQL 分页与人数一次查询。2027-01-01 新增选课/退课每学生限流，以及容量满时的候补队列（退课同事务自动递补）。

实现重点是权限。Shiro 的权限码是字符串（`perms["course:add"]`），需求是"用户能看到哪些菜单，就只能访问哪些地址"。实现用菜单表承担权限表职责，过滤器按 URL 前缀匹配，代价见下文。

## 做了什么

| 模块 | 内容 |
|---|---|
| 账号与登录 | 学号/教工号即登录账号；新增师生自动开通账号（也可在用户管理页直接"新增用户"），初始密码 123456；本人可自助改密；图形验证码、Shiro 认证、BCrypt 存密码（老 MD5 账号登录成功后自动升级）；连续失败 5 次锁定 10 分钟，失败记录落 `t_login_attempt` 表 |
| 权限 | 三层：`MenuAuthorizationFilter` 按 `t_menu.url` 前缀匹配控制页面；角色控制写路径；按钮级权限码（`course:delete`、`score:edit` 等）既控制模板按钮显隐，也用 `@RequiresPermissions` 在后端拦截接口 |
| 课程 / 教师 / 学生 | 分页列表、增删改查、Excel 导出 |
| 成绩 | 录入、修改、按学生或课程查、分页；学生个人成绩单算加权均分、GPA 和年级排名 |
| 选课 | 管理员/教师后台维护；学生自助选课退课，sid 从会话解析不信任前端，重复选课和已出成绩退课都被拦截；课程列表按 cid 展示「已选人数 / 容量」；课程容量默认 50，选课锁学生行 + 课程行后在锁内读最新人数，防并发抢最后一个名额超卖（2026-12-22）；容量满时进入候补队列（`t_enroll_waitlist`），有人退课时同事务按排队顺序递补并复核规则（已选满/时间冲突的顺延下一位），我的选课页显示候补排位与取消按钮；选课/退课每学生 10 秒内最多 5 次，超出返回 429 并提示等待秒数（2027-01-01） |
| 数据权限 | `t_user.ref_id` 关联业务身份（学生 sid / 教师 tid）；教师只看自己所教课程、成绩和选了这些课的学生 |
| 课程推荐 | 用户协同过滤：评分矩阵 + 余弦相似度找相似学生，加权预测未选课程取 Top5，`@ResponseBody` 返回 JSON |
| 统计图 | 各课程选课人数、成绩分数段分布（ECharts） |
| 课程列表人数列 | 分页 SQL 内用子查询按 `t_sc(cid)` 一次带出每门课已选人数，模板直接渲染「已选人数 / 容量」；教师列表也改为 SQL 分页，不再查全表后内存过滤 |
| 日志 | 操作日志走 AOP 切面；访问日志走 Filter，`Log4jDbAppender` 异步有界队列 + 单连接批量落库（每批 100 条 / 200ms），不再在请求线程里同步插库（2026-12-22 压测优化）；两条日志都带 `trace_id`（与响应头 `X-Trace-Id` 同值），可按 traceId 串起一次请求的访问日志与操作日志，两个日志查询页的关键字也支持按 traceId 搜（2027-01-01） |
| 运行指标 | Spring Boot Actuator + Micrometer + Prometheus：`/actuator/health`（DB/磁盘/进程探针）、`/actuator/metrics`、`/actuator/prometheus`（HTTP 请求计数与耗时、JVM 内存/GC/线程、Tomcat 线程池等），指标统一带 `application=coursehub` 标签；`/actuator/**` 不进访问日志，避免抓指标自己刷自己（2027-01-01） |
| 导入导出 | Apache POI，日志、课程、学生、教师都能导 |
| 客户化配置 | `t_biz_config` 存 6 项选课业务规则（冲突校验开关、选课时间窗起止、每生选课门数上限、审批模式、满员候补开关），管理员在 `/enroll/admin/config` 修改后下一次请求立即生效，无需改代码或重启；默认值与升级前一致 |
| 选课申请审批 | 学生提交申请/存草稿/撤回，教师只审批自己所教课程、管理员可审全部；状态机 DRAFT→PENDING→APPROVED/REJECTED、DRAFT/PENDING→WITHDRAWN；审批用 `UPDATE … WHERE status='PENDING'` CAS 防并发重复审批，通过后在同一事务里调用选课并落库，写 `t_approval_log` 审批日志；`uk_apply_active` 唯一索引保证同一学生同一课程同时只有一张待处理申请单 |
| AI 用例生成与校验 | `tools/ai_testgen/`：接口契约 + 检索已有用例/缺陷（bigram 倒排 + TF-IDF/BM25）→ 调 GLM 生成用例 JSON → 规则校验（8 字段/角色/状态码/断言/引用/查重）→ `executor.py` 在 8081 测试库执行 24 条合法用例比状态码；2026-12-18 生成 30 条、合法 24 条（80.0%）；2026-12-19 执行符合 11/24（45.8%），绑定 4 个种子占位符后 14/24（58.3%）；离线自测 19 条（10 校验 + 9 执行）；只出草案与执行报告，不自动并入 `tests/` |
| 安全基线扫描 | `tools/security_scan/`：纯标准库只读扫描器，8 类 17 项（安全响应头、Cookie 属性、未登录拦截、师生越权、登录/检索 SQL 注入、登录限流锁定、信息泄露、存储型 XSS 转义），输出 Markdown + JSON 报告，高管级别失败返回非 0 退出码；2026-12-19 首扫 12 通过 / 4 未通过（缺 3 个安全头 + 会话 Cookie 缺 SameSite）→ 加 `SecurityHeadersFilter` 与 `same-site: lax` 后复扫 17/17 通过，离线自测 13 条 |
| 流量录制回放与比对 | `tools/traffic_replay/`：纯标准库，按场景录基线（多角色登录 + Cookie，GET/POST 与 query/form/json），重放比对状态码、内容类型与剔除易变字段后的 JSON 字段级差异/文本摘要，输出 Markdown + JSON 报告；有差异退出码 1、登录失败 2；2026-12-19 对 8081 录制 3 条只读流量重放 3/3 一致，离线自测 9 条 |
| 集成 outbox | 审批通过/驳回与申请单同事务写 `t_integration_outbox`（`event_id` 幂等键）；定时任务签名后 POST 外部 OA：`HMAC-SHA256(secret, timestamp\nnonce\neventId\nsha256(payload))`，头带 `X-Event-Id / X-Timestamp / X-Nonce / X-Signature`；2xx 记录回执号并置 SENT，408/429/5xx/网络异常指数退避（5s 起翻倍、封顶 300s），超过 5 次转 DEAD，其余 4xx 直接 DEAD；**多实例安全领取**：短事务 `SELECT … FOR UPDATE SKIP LOCKED` 选到期行并写 `claim_owner` / `lease_until` 租约，HTTP 投递在事务外，状态更新带 `claim_owner` fencing（租约被接管后旧实例返回 LOST），实例宕机租约到期后由其他实例重新认领；管理员 `/integration/outbox` 对账页可看状态/重试次数/回执号，并可重置 DEAD 手工重投 |

## 技术栈

JDK 17、Spring Boot 3.2.0、Spring MVC、Thymeleaf 3.1、MyBatis 3.0.3 + PageHelper 1.4.7、MySQL 8 + Druid 1.2.20、Shiro 2.0.2、spring-security-crypto 6.2.0（BCrypt）、Spring AOP、Lombok、Apache POI、Log4j，前端 jQuery 3.6 + ECharts + zTree，构建用 Maven。

## 一个请求会经过什么

```mermaid
flowchart LR
    A["浏览器<br/>Thymeleaf 页面"] -->|HTTP| B["Shiro 过滤器链<br/>authc + menu"]
    B --> C["Controller<br/>参数校验 / 返回视图"]
    C --> D["Service<br/>业务逻辑"]
    D --> E["Mapper<br/>MyBatis XML"]
    E --> F[("MySQL<br/>course_sys")]
    C -.->|AOP 切面| G[("操作日志<br/>t_log")]
    B -.->|AccessLogFilter| H[("访问日志<br/>t_access_log")]
```

权限这套是这样搭的：`t_user` 存账号和 BCrypt 密码（老账号的加盐 MD5 在登录成功后自动升级）；`t_menu` 既是菜单树（`pid` 自关联），`url` 又直接当权限标识；`t_user_menu` 记谁被授权了哪些菜单。请求进 Controller 之前，`MenuAuthorizationFilter` 拿当前用户的菜单 URL 集合和请求路径做前缀匹配，不匹配返回 403。

角色分三档，由 `t_user.role` 决定：

| 角色 | 值 | 可见菜单 | 写操作 |
|---|---|---|---|
| 管理员 | 1 | 全部（含用户管理、日志中心） | 全部 |
| 教师 | 2 | 学生 / 教师 / 课程 / 成绩 / 图表 / 看板 | 教学数据增删改导入导出 |
| 学生 | 0 | 课程 / 成绩 / 图表 / 看板 / 课程推荐 / 我的选课 / 我的成绩单 | 仅本人选课退课，其余写请求 403 |

权限分三层：①菜单授权解决"能看哪些页面"，读请求按 `t_menu.url` 前缀匹配；②角色解决"能改哪些数据"，`MenuAuthorizationFilter` 按角色放行写请求（学生只读、教师限教学路径、用户管理与日志仅管理员），学生仅 `/sc/enroll`、`/sc/drop`、`/sc/waitlist/cancel` 三个自助接口放行；③数据权限解决"能看到谁的数据"，`t_user.ref_id` 把账号绑定到学生 sid 或教师 tid，教师查询按所教课程过滤课程、成绩和学生，学生只能查本人成绩单。选课/退课的 sid 一律从会话解析，不接收前端传参，防越权替他人选课。

`User` 实体的 `isAdmin/isTeacher/isStudent` 驱动后端数据权限；页面按钮显隐改由 `ButtonPermissionCatalog` 权限码经全局 `perms` 注入模板，管理端写接口再加 `@RequiresPermissions` 双重校验。绑定师生的账号角色锁定，只有管理员账号可在线切换角色，避免把学生账号改成教师后自助接口取错业务身份。GPA 按 90/80/70/60 分段折算 4.0/3.0/2.0/1.0 并按学分加权，年级排名按加权均分排序。

## 数据库

脚本是 `sql/course_sys.sql`，建库、建表、初始数据都在里面。ER 图、字段说明和当时的设计考虑在 [docs/database.md](docs/database.md)。

| 表 | 说明 |
|---|---|
| `t_user` | 账号（学号/教工号）、BCrypt 密码（老库兼容 MD5 懒升级）、角色（0 学生 / 1 管理员 / 2 教师）、`ref_id` 关联学生 sid / 教师 tid |
| `t_menu` | 菜单树，`pid` 自关联，`url` 兼作权限标识 |
| `t_user_menu` | 用户和菜单的授权关系 |
| `t_teacher` / `t_student` | 教师、学生档案，含教工号 `t_no` / 学号 `s_no`（即登录账号） |
| `t_course` | 课程，`tid` 关联授课教师，`capacity` 课程容量（默认 50） |
| `t_sc` | 选课与成绩，联合主键 `(sid, cid)` |
| `t_log` | 操作日志，AOP 写入，带 `trace_id`（索引 `idx_log_trace`） |
| `t_access_log` | 访问日志，Filter 写入，带 `trace_id`（索引 `idx_access_trace`） |
| `t_login_attempt` | 登录失败计数与锁定（`username` 主键、`fail_count`、`lock_until`），重启与多实例共享 |
| `t_biz_config` | 业务规则配置 key-value（冲突校验开关、时间窗、门数上限、审批模式、满员候补开关） |
| `t_enroll_apply` | 选课申请单；生成列 `active_key` 仅对 DRAFT/PENDING 生成 `sid-cid`，唯一索引防重复待审单 |
| `t_enroll_waitlist` | 候补队列：WAITING / PROMOTED（递补成功）/ SKIPPED（轮到但规则不满足）/ CANCELLED（本人取消）；生成列 `active_key` 仅对 WAITING 生成 `sid-cid`，唯一索引保证同一学生同一课程同时只有一条候补 |
| `t_approval_log` | 审批日志：动作、前后状态、操作人、意见 |
| `t_integration_outbox` | 集成 outbox：幂等 `event_id`、payload、状态 PENDING/SENT/DEAD、重试次数、下次重试时间、HTTP 状态、错误、回执号、认领者 `claim_owner`、租约 `lease_until` |

## 一键启动

双击 `启动.bat`。脚本检查 JDK 并自动定位 Maven（PATH / MAVEN_HOME / IDEA 内置），随后启动 Spring Boot：本地已有依赖缓存时直接复用、不会重复下载，换电脑首次启动会自动补齐缺失依赖。数据库地址、账号、密码可用 `DB_URL` / `DB_USER` / `DB_PASS` 环境变量覆盖（默认 root/root@localhost:3306），无需改 `application.yml`。换电脑时若 Maven 不在常见位置，设 `MAVEN_CMD` 指向 `mvn.cmd` 即可；同目录 `run.sh` 用于 Linux / macOS / WSL，同样支持上述三个环境变量。

```text
启动.bat          Windows，端口 8080
启动.bat check    环境与数据库检查
./run.sh           Linux / macOS / WSL
```

首次运行需建库：`mysql -uroot -p < sql/course_sys.sql`。数据库连接写在 `src/main/resources/application.yml`（默认 root/root，3306）。

内嵌 Tomcat 监听 8080，访问 <http://localhost:8080>。默认账号 `admin` / `123456`。

密码用 BCrypt（强度 10，盐内嵌在 60 位密文里），同一个密码每次生成的密文也不同。老库的加盐 MD5 账号仍能登录，登录成功后 `UserRealm` 会自动把密码改写成 BCrypt。

### Docker Compose 本地部署

根目录提供 `Dockerfile`、`docker-compose.yml` 与 `deploy/nginx.conf`，用 MySQL 8 + 应用 + Nginx 三个容器拉起本地演示环境，不需要在宿主机装 JDK 或 MySQL：

```bash
docker compose up -d --build
docker compose ps
# 浏览器打开 http://localhost
```

默认账号仍是 `admin / 123456`、`20240001 / 123456`、`T2024001 / 123456`；80 被占用时设 `HTTP_PORT=8080`。说明：交付出这套文件的本机没有安装 Docker，**未做容器实跑验证**，首次启动请以 `docker compose logs app` 为准；详细参数、环境变量与排障见 [docs/deploy.md](docs/deploy.md)。这套只用于本机演示，不是公网上线架构；压测数据仍以 `docs/testing/load-test-report.md` 的 2026-12-22 本机数据为准。

### 账号规则

- **登录账号 = 学号（学生）/ 教工号（教师）**，管理员账号固定为 `admin`；
- 新增学生 / 教师时自动开通对应账号，初始密码统一 `123456`，BCrypt 每次生成独立随机盐，库里的密文互不相同；
- 账号与业务身份绑定：`t_user.ref_id` 指向学生 `sid` 或教师 `tid`，所以"我的选课""我的成绩单"能自动落到本人数据；
- 改学号 / 教工号时，登录账号同步更新；删除学生 / 教师时，对应账号一并删除，不会留下无主账号；
- 用户登录后可在右上角「修改密码」自助改密，校验原密码后写入新的 BCrypt 密文，改完强制重新登录，下次只能用新密码；
- 系统不再开放自助注册，账号统一由管理员在「用户管理」开通或重置：页面上有「新增用户」表单，选学生/教师/管理员三种类型，学生和教师会同步建好档案并开号，管理员则是独立账号；
- 升级已有库：应用启动时自动完成表结构升级、清理无主账号、批量开通账号（`AccountDataMigration`），也可手工执行 `sql/migrate_user_account.sql`；
- 迁移还会顺手对齐老库的表结构：补 `t_teacher.t_sex`、`t_course` 的上课时间三列（老库缺这几列时"新增教师"会直接报 Unknown column，选课时间冲突检测也不生效），并按初始脚本回填 15 门课的上课时间。

演示账号：管理员 `admin` / `123456`，学生 `20240001` / `123456`，教师 `T2024001` / `123456`。

## 目录

```
CourseHub
├── pom.xml
├── 启动.bat                              # 一键启动，Windows
├── run.sh                                # 一键启动，Linux / macOS / WSL
├── sql/course_sys.sql                    # 建库建表 + 初始数据
├── sql/migrate_user_account.sql           # 账号体系升级脚本（应用启动时自动执行，可选手工跑）
├── docs/                                 # 数据库、鉴权流程、设计模式、并发实验、产品文档；testing/ 与 api/ 为测试资产与接口说明
├── tools/mock_oa/MockOaServer.java       # 本机 mock OA（JDK HttpServer，无依赖），验签/幂等回执/故障注入
├── tools/ai_testgen/                     # AI 用例生成：契约 + 检索用例/缺陷库 + GLM 生成 + 规则校验 + 实测报告
├── tools/security_scan/                  # 安全基线扫描：纯标准库 8 类 17 项检查 + 离线自测 13 条 + 修复前后报告
├── tools/signal_pipeline/                # 车载信号分层与调度：ODS/DWD/DWS/ADS 四层 + 依赖/重试/幂等/告警 + 离线自测 9 条
├── tools/traffic_replay/                 # 流量录制回放与比对：纯标准库录基线+重放+JSON 字段级差异报告 + 离线自测 9 条
├── tests/ui/                             # Playwright UI 自动化 9 条
├── tests/api/                            # pytest + requests 接口自动化 38 条（含 14 条安全与权限用例）
└── src/main/
    ├── java/jhx/design/springboot/
    │   ├── DesignApplication.java
    │   ├── aop/                          # LogAspect
    │   ├── config/                       # ShiroConfig、UserRealm、MenuAuthorizationFilter、AccountDataMigration、Druid
    │   ├── controller/                   # 用户、课程、教师、学生、成绩、选课、推荐、图表、日志、选课审批、集成对账
    │   ├── entity/  mapper/  service/
    │   ├── filter/                       # AccessLogFilter
    │   ├── util/                         # ExcelUtil、PasswordUtil、ButtonPermissionCatalog、MD5Util（兼容旧库）、RedisCache、EnrollPolicy、EnrollApplyStateMachine、IntegrationSigner、OutboxPolicy
    │   └── experiment/                   # RedisCacheDemo、RedisGuardDemo、concurrency/ConcurrencyDemo
    ├── test/java/                        # 82 条 JUnit 5 测试
    └── resources/
        ├── application.yml
        ├── mapper/                       # MyBatis XML
        ├── static/                       # jQuery、ECharts、zTree
        └── templates/                    # Thymeleaf 页面，28 个
```

## 接口

基本都是页面跳转，只有推荐和图表返回 JSON。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET / POST | `/login` | 登录（学号/教工号 + 密码） |
| GET / POST | `/account/changePassword` | 本人修改密码 |
| POST | `/user/add` | 新增用户（学生/教师建档并开号，管理员建独立账号） |
| POST | `/user/openAccount`、`/user/resetPassword` | 管理员为师生开通账号、重置密码 |
| GET | `/captcha` | 图形验证码 |
| GET | `/home` | 首页 |
| GET | `/course/list` | 课程分页列表 |
| GET / POST | `/course/add`、`/course/update`、`/course/delete` | 课程增改删 |
| GET | `/course/export` | 导出 Excel |
| GET | `/student/list`、`/teacher/list` | 学生、教师列表 |
| GET | `/sc/list` | 选课列表 |
| GET | `/recommend/api?sid={sid}` | 协同过滤推荐课程（JSON） |
| GET | `/chart/courseEnroll`、`/chart/scoreDistribution` | 选课人数、成绩分布 |
| GET | `/course/api/enrollmentStats` | cid → 已选人数（课程列表页用它填充人数列） |
| GET | `/chart/dashboard` | 数据看板（汇总上面两个接口，一屏展示） |
| GET | `/log/operationList`、`/log/accessList` | 操作日志、访问日志 |
| GET | `/actuator/health`、`/actuator/metrics`、`/actuator/metrics/{name}`、`/actuator/prometheus` | 运行指标（Actuator + Prometheus；本机演示放行，公网部署应限制为内网/管理员） |
| GET / POST | `/log/operationExport`、`/log/operationImport` | 日志导出、导入 |
| GET | `/enroll/my`、`/enroll/api/my` | 学生：我的选课申请页 / JSON 列表（sid 从会话取） |
| POST | `/enroll/apply`、`/enroll/draft`、`/enroll/submitDraft`、`/enroll/withdraw` | 学生：提交申请、存草稿、提交草稿、撤回（均仅本人） |
| GET | `/enroll/pending`、`/enroll/pending/logs` | 教师/管理员：审批列表页（按任课过滤）、某申请单审批日志 JSON |
| POST | `/enroll/approve`、`/enroll/reject` | 教师（仅本人所教课程）/管理员：通过并落选课、驳回；写日志 + outbox |
| GET / POST | `/enroll/admin/config` | 管理员：业务规则配置页（GET 页面 / POST 局部保存 JSON，非法返回 400） |
| GET | `/integration/outbox`、`/integration/api/outbox` | 管理员：集成对账页 / JSON（统计 + 全部记录） |
| POST | `/integration/retry`、`/integration/dispatch` | 管理员：重置 DEAD 为 PENDING 重投、立即投递一轮到期记录 |

## 文档与测试

- [docs/database.md](docs/database.md)：15 张表的 ER 图、字段、五处设计上的取舍（联合主键、菜单即权限、按钮级权限码、日志不设外键、删除策略）
- [docs/auth-flow.md](docs/auth-flow.md)：登录、权限校验、日志采集三张时序图，加 Excel 导入导出的流程，每个分支都能对上代码
- [docs/design-patterns.md](docs/design-patterns.md)：10 种设计/架构手法（AOP 代理、过滤链、模板方法、工厂装配、状态机、事务性 outbox、CAS、越权前置校验、纯函数策略、分层）在代码中的对应位置，附 82 条 JUnit 分项
- [docs/security-hardening-2026-12-23.md](docs/security-hardening-2026-12-23.md)：BCrypt 懒迁移、登录失败持久化、按钮级权限、索引与课程列表查询优化的实测记录
- [docs/code-review-checklist.md](docs/code-review-checklist.md)：代码审查自检表（权限两层、注入、转义、事务并发幂等、SQL 与性能、错误码、测试回归、提交约定），每条带仓库真实例子
- [tools/ai_testgen/](tools/ai_testgen/README.md)：AI 测试用例生成与校验工具（契约 + 用例/缺陷检索 + GLM 生成 + 规则校验）；2026-12-18 实测 30 条生成、24 条通过校验（80.0%），含 10 条离线自测与边界说明
- [tools/security_scan/](tools/security_scan/README.md)：安全基线扫描器（纯标准库，8 类 17 项：安全响应头/Cookie 属性/未登录拦截/师生越权/注入探针/登录限流/信息泄露/存储型 XSS）；2026-12-19 首扫发现 4 项未通过并完成修复，复扫 17/17 通过，含 13 条离线自测与修复前后报告
- [tools/signal_pipeline/](tools/signal_pipeline/README.md)：车载信号分层与调度小流水线（纯标准库 + SQLite）：ODS→DWD 清洗/拒绝→DWS 分钟特征→ADS 算法结果，依赖调度/指数退避重试/幂等/巡检告警；2026-12-19 实测 ODS 1052 → 合法 1032 + 拒绝 20 → DWS 180 → ADS 180（异常 7），9 条离线自测
- [tools/traffic_replay/](tools/traffic_replay/README.md)：流量录制回放与比对（纯标准库）：按场景录基线（登录+Cookie+JSON/表单/文本），重放比对状态码与剔除易变字段后的业务字段差异，Markdown+JSON 报告，差异退出码 1、登录失败 2；2026-12-19 对 8081 实例录制 3 条只读流量重放 3/3 一致，9 条离线自测
- [docs/product/PRD-教务选课与成绩管理.md](docs/product/PRD-教务选课与成绩管理.md)：选课与成绩模块的需求规格，含 11 条业务规则、字段规则表、8 个异常边界、7 条迭代建议
- [docs/product/流程与原型.html](docs/product/流程与原型.html)：两张流程图、状态流转、三屏低保真原型，浏览器直接打开
- [docs/concurrency-experiments.md](docs/concurrency-experiments.md)：并发与线程安全实验，含共享计数器、非线程安全集合、双重检查锁、线程池拒绝策略、共享格式化器的实测数据与口径
- [src/test/java/](src/test/java/)：JUnit 5 测试 **82 条**（16 个测试类：原有 10 个类 63 条（`MD5UtilTest` 测 MD5 工具与盐生成，BCrypt 由 `PasswordUtilTest` 与 `UserServiceImplTest` 覆盖）；新增 `PasswordUtilTest` 3 条、`ButtonPermissionCatalogTest` 3 条、`OutboxClaimServiceTest` 3 条、`OutboxDispatcherTest` 4 条、`CourseOwnershipGuardTest` 2 条）：原有 MD5 工具类（9）、菜单权限过滤（5）、账号开通与改密（10）、选课人数统计转换（3）、选课时间冲突（5）；新增 `EnrollPolicyTest`（8，配置默认值/窗口边界/门数上限/校验）、`EnrollApplyStateMachineTest`（5，状态流转/动作/审批权限）、`IntegrationSignerTest`（6，SHA-256 与 HMAC 公开向量/篡改检测/时间戳）、`OutboxPolicyTest`（7，幂等键/payload 转义/回执解析/退避/DEAD 判定）、`MenuAuthorizationFilterEnrollAccessTest`（5，新增路径权限）、`PasswordUtilTest`（3，BCrypt 哈希与校验）、`ButtonPermissionCatalogTest`（3，按钮级权限码）、`OutboxClaimServiceTest`（3，多实例租约领取）、`OutboxDispatcherTest`（4，外部投递与 fencing）、`CourseOwnershipGuardTest`（2，管理员放行/教师仅可操作本人课程/改挂他人课程拒绝/学生与未登录拒绝且不查库）、`EnrollRateLimiterTest`（4，滑动窗口放行与拒绝等待秒数/窗口滑出恢复/不同学生互不影响/关闭开关放行）
- [sql/migrate_user_account.sql](sql/migrate_user_account.sql)：手工版账号升级脚本；应用启动时由 `AccountDataMigration` 自动执行同一套幂等升级（同时补齐 3 张新表、默认配置、新菜单），一般无需手跑
- [tests/ui/](tests/ui/)：Playwright + pytest UI 自动化 9 条，覆盖登录校验、学生选课/时间冲突/退课、越权访问、教师成绩查询、改密校验、管理员操作日志；失败自动截图，详见 [tests/ui/README.md](tests/ui/README.md)
- [tests/api/](tests/api/)：pytest + requests 接口自动化 **38 条**（原 13 条 + `test_enroll_approval_api.py` 10 条 + `test_security_api.py` 14 条 + `test_capacity_api.py` 1 条 10 个学生并发抢 3 个名额防超卖）；详见 [tests/api/README.md](tests/api/README.md)
- [docs/enroll-approval-and-integration.md](docs/enroll-approval-and-integration.md)：客户化配置 / 审批流状态机 / outbox 签名与重试设计、权限矩阵、本机 mock OA 验证步骤与实测结果
- [docs/testing/](docs/testing/)：测试计划、[测试设计（test-design.md）](docs/testing/test-design.md)、用例清单、真实缺陷记录（D-2026-1217-01）与测试报告；[本地 HTTP 压测与优化报告](docs/testing/load-test-report.md)（2026-12-22：50/100/200 并发；访问日志改异步批量后 200 并发 QPS 提升 3.2–5 倍、P95 降 63–80%；2027-01-01 索引/SQL 优化后复测 `course_list` 200 并发 QPS 564→889、P95 766→500ms）；[课程容量与防超卖说明](docs/testing/capacity-and-oversell.md)（锁课程行 + 锁定读最新人数，10 抢 3 恰好 3 成功）；测试设计按「需求条款 → 测试点 → 用例 → 结果 → 缺陷」串起选课、审批流、安全与权限三块
- [tests/load/](tests/load/README.md)：纯标准库 HTTP 压测脚本，测课程列表、我的选课、选课事务路径；优化前 14,726 请求 0 失败、吞吐 170–210 QPS；优化后 62,556 请求 0 失败、200 并发 QPS 564–1009；索引与 SQL 优化后复测 73,062 请求 0 失败、200 并发 QPS 889–962；复跑方式与前后对比见 [load-test-report.md](docs/testing/load-test-report.md)
- [docs/api/auth-and-enrollment.md](docs/api/auth-and-enrollment.md)：登录、权限、选课/退课、教师批量录入接口与错误码说明
- [docs/deploy.md](docs/deploy.md)：Docker Compose 本地部署说明、环境变量、排障与边界（本机未装 Docker，未实跑验证）

### 接口与 UI 自动化测试

```bash
# 1. 启动独立测试实例（关闭验证码，避免污染 8080 日常实例）
CAPTCHA_ENABLED=false mvn spring-boot:run -Dspring-boot.run.arguments=--server.port=8081

# 2. 安装依赖并执行（Windows UI 默认系统 Edge；Linux/CI 用自带 Chromium）
pip install -r tests/api/requirements.txt -r tests/ui/requirements.txt
set COURSEHUB_BASE_URL=http://127.0.0.1:8081
pytest tests/api -v
pytest tests/ui -v
```

测试实例通过 `coursehub.captcha.enabled=false`（或环境变量 `CAPTCHA_ENABLED=false`）关闭图形验证码校验，同时用 `ENROLL_RATE_LIMIT_ENABLED=false` 关闭选课限流（用例会在同一学生上连续发多次选课/退课，默认限流 10 秒 5 次会触发 429）；两项默认配置仍是开启。三层自动化合计 **129 条**（JUnit 82 + 接口 38 + UI 9），CI 的 `api-and-ui-e2e` job 用 MySQL 8 service 起 8081 跑接口与 UI 测试（启动参数已同时关闭验证码与选课限流）。

### 本地 HTTP 压测（2026-12-22）

```bash
# 8081 测试实例启动后执行；纯标准库，无需额外依赖
python tests/load/http_loadtest.py --base-url http://127.0.0.1:8081 \
  --levels 50,100,200 --duration 8 --json-out tests/load/result_20261222.json
```

- 压测实例用 `ENROLL_RATE_LIMIT_ENABLED=false` 关闭选课限流（默认开启，否则同一虚拟用户 10 秒内超过 5 次选课/退课会被 429，压测数字不可比）。
- 压 3 条路径：课程分页列表、我的选课、选课写事务（用不存在的 `cid=99999` 在插库前返回，不污染数据）；每档并发 8s，200 个虚拟用户各自独立 `JSESSIONID`。
- 初测：9 档共 14,726 请求、0 失败；单用户 P50 11–15ms；50→200 并发 QPS 都在 170–210，P95 涨到 1.9–2.1s。瓶颈是 `AccessLogFilter` → `Log4jDbAppender` 每请求新建 JDBC 连接插 `t_access_log` + Log4j 1.2.17 `AppenderSkeleton.doAppend` 同步锁。
- 优化与复测：`Log4jDbAppender` 改成有界队列 + 单后台线程 + 单连接批量写（每批 100 条 / 200ms，队列上限 20000）；复测 9 档共 62,556 请求 0 失败，200 并发下 `course_list` QPS 175→564、P95 2069→766ms，`my_courses` 202→1009、P95 1883→381ms，`enroll` 197→911、P95 1889→427ms；新瓶颈转到 `course_list` 整页渲染（约 560 QPS）。明细、取舍与边界见 [docs/testing/load-test-report.md](docs/testing/load-test-report.md)。

### 安全基线扫描（2026-12-19）

```bash
# 对关闭验证码的测试实例（8081）跑扫描；--write-probes 才执行 XSS 写探针（写入后撤回）
python tools/security_scan/security_scan.py --base-url http://127.0.0.1:8081 \
  --out tools/security_scan/reports/2026-12-19_report.md \
  --json tools/security_scan/reports/2026-12-19_report.json
python tools/security_scan/security_scan.py --base-url http://127.0.0.1:8081 --write-probes \
  --out tools/security_scan/reports/2026-12-19_report.md --json tools/security_scan/reports/2026-12-19_report.json
python -m pytest tools/security_scan/tests -q      # 离线自测 13 条
```

- 首扫（修复前）：通过 12 / 未通过 4（HDR-01/02/03 三个安全响应头缺失，CKI-02 会话 Cookie 缺 SameSite）。修复：新增 `filter/SecurityHeadersFilter`（nosniff + SAMEORIGIN + strict-origin-when-cross-origin），`application.yml` 会话 Cookie 加 `http-only: true` 与 `same-site: lax`。
- 复扫（含写探针）：17/17 通过，退出码 0；回归 `pytest tests/api` 34/34 通过。报告见 `tools/security_scan/reports/`，细节与边界见 [tools/security_scan/README.md](tools/security_scan/README.md)。

### 选课审批 / 客户化配置 / 集成 outbox 本地验证

```bash
# 1) 启动本机 mock OA（JDK HttpServer，无第三方依赖；验签、幂等回执、/oa/_fault 故障注入）
javac -encoding UTF-8 -d build_mockoa tools/mock_oa/MockOaServer.java
java -cp build_mockoa MockOaServer          # 监听 127.0.0.1:18080

# 2) 启动测试实例（8081，关闭验证码；可覆盖 outbox 退避参数便于观察重试）
CAPTCHA_ENABLED=false mvn spring-boot:run -Dspring-boot.run.arguments=\
"--server.port=8081 --coursehub.captcha.enabled=false --coursehub.outbox.base-delay-ms=800 --coursehub.outbox.poll-ms=500"
```

- 申请与审批：学生 `20240001` 在 `/enroll/my` 选课并提交申请 → 任课教师 `T2024012`（机器学习导论）在 `/enroll/pending` 通过 → 学生已选由 4 门变 5 门，`t_approval_log` 记 SUBMIT/APPROVE，`t_integration_outbox` 新增 `ENROLL_APPROVED:{applyId}`。
- 业务规则：管理员 `/enroll/admin/config` 修改后立即生效（时间窗、门数上限、冲突校验开关、审批模式）；非法配置返回 400。
- 集成投递（2026-12-18 本机实测）：正常回调 SENT 并拿到回执号；`/oa/_fault?status=500&count=2` 注入 2 次 500 后重试成功（`retryCount=2`、`lastHttpStatus=200`、有回执）；注入 10 次 500 时 3 次（`max-retries=3`）后转 DEAD（`lastError=HTTP 500 …`），`/integration/retry` 重置后再次投递成功；mock OA 对过期时间戳与错误签名均返回 401。
- 实测（2026-12-23）：`mvn test` 76/76 通过；`pytest tests/api` 34/34 通过（9.49s，针对 8081 关闭验证码的测试实例）；`pytest tests/ui` **9/9 通过**（43.23s，Windows 默认复用系统 Edge，playwright 依赖装在独立依赖目录（可用 venv），无需下载 Chromium）。页面与按钮显隐另外用 HTTP 请求核对了管理员/教师/学生三种角色。（当前最新口径为 JUnit 82 + 接口 38 + UI 9 = 129 条；2027-01-01 `mvn test` 82/82 通过，CI 通过。）
- 本机没有 `mvn` 时：直接运行 `mvnw.cmd test`，它会依次查找 `MAVEN_CMD`、PATH、`MAVEN_HOME`、`IDEA_HOME` 和 IntelliJ 自带 Maven；也可手动 `set MAVEN_CMD=<IDEA 自带 Maven 的 mvn.cmd 路径>`。

选课并发一致性：`ScoreServiceImpl.enroll/drop` 在 `@Transactional` 内先 `lockStudentForUpdate` 锁定学生行，同一学生选课/退课串行执行；`enroll` 捕获 `DuplicateKeyException`，并发重复提交返回统一业务错误 JSON。接口自动化包含 5 线程重复选课（仅 1 次成功）与 2 线程并发选冲突课程（仅 1 门成功、另 1 个返回 409）两条用例。

UI 用例发现并修复了选课时间冲突检测失效问题：`ScoreMapper.findSelectedCourses` 之前未查询 `day_of_week/start_section/end_section`，导致 `Course.hasTimeConflict` 恒返回 `false`；已在映射 SQL 中补齐这三列并复测通过。

## 常见问题

**启动报 `Unknown database 'course_sys'`**
库还没建，先跑 `mysql -u root -p < sql/course_sys.sql`。

**一直提示验证码错误**
验证码存在 Session 里，同一个浏览器开两个登录页会互相覆盖。关闭多余标签页，并确认 Cookie 未被拦截。

**中文乱码**
三处都要是 utf8mb4：建库语句、连接串（`characterEncoding=utf8&useUnicode=true`）、`server.servlet.encoding.charset=UTF-8`。

**8080 被占用**
改 `application.yml` 里的 `server.port`，或者启动时加 `--server.port=8081`。

**数据库账号密码在哪改**
`src/main/resources/application.yml` 的 `spring.datasource` 段，Druid 参数也外置在这里，Java 里没写死。

**Excel 导入报错**
表头必须和导出的模板一致。不一致的行会被收集成错误清单返回到页面，不会整批失败。

## 几个说明，包括没做好的地方

- 单体形态：课设规模，单机部署即可，拆微服务会增加运维成本。
- 权限为什么自己写过滤器：想让"菜单即权限"，就用 `t_menu.url` 当权限标识，省一次权限表维护；按钮级粒度由 `ButtonPermissionCatalog` 权限码补上，和 Shiro 的 `@RequiresPermissions`、模板 `perms` 共用一套码。
- 日志为什么两条通道：操作日志要业务语义（谁改了哪条成绩），只能从方法参数里拿；访问日志要 IP、耗时、URI，只有 Filter 拿得到。混一张表会出现一半字段为空。
- 密码已从 MD5 + salt 升级为 BCrypt（强度 10），老账号登录成功后自动懒升级，不停机、不刷全库；`t_user.password` 由 `varchar(50)` 自动拓宽到 `varchar(100)`。
- 课程容量与防超卖：2026-12-22 补上 `t_course.capacity`（默认 50），选课锁学生行再锁课程行，在锁内用 `SELECT sid FROM t_sc WHERE cid=? FOR UPDATE` 读最新人数后判断，`EnrollPolicy.checkCapacity` 拒绝满员；新增/编辑/导入导出/课程列表/我的选课页都带容量显示；10 个学生并发抢 3 个名额的接口用例断言恰好 3 成功、7 个 409、第 4 人仍被拒。2027-01-01 补上候补队列与抢课限流：容量满时进入 `t_enroll_waitlist`，退课在删除选课的同事务内按 `create_time, id` 递补队首，先用同一套业务规则（已选过/时间窗/门数上限/时间冲突）复核，不满足标 SKIPPED 顺延下一位，满足则插入 `t_sc` 并标 PROMOTED；选课/退课加每学生滑动窗口限流（默认 10 秒 5 次，单机内存计数，超出返回 429 并提示等待秒数，可用 `ENROLL_RATE_LIMIT_ENABLED=false` 关闭，参数在 `coursehub.enroll.rate-limit`）；候补开关是 `t_biz_config` 的 `enroll.waitlist.enabled`（默认开）。边界：递补不再额外锁候补者的学生行，按当前快照复核规则；限流是单机内存计数，多实例各算各的；没有定时开放的抢课时间片。详见 [docs/testing/capacity-and-oversell.md](docs/testing/capacity-and-oversell.md)。
- 账号改造没做的部分：并发改密 / 批量导入未压测；只留最终密码密文，没有改密历史与审计表；密码只校验长度 ≥ 6，没有复杂度与历史不可重复；登录失败计数已落 `t_login_attempt` 表，重启/多实例共享，连续 5 次锁定 10 分钟；初始密码统一 123456 需人工分发。自动化已补齐 JUnit 82 条、接口 38 条（含容量并发抢课、并发选课与并发审批、14 条安全与权限用例）、Playwright UI 9 条。
- 新模块的边界：客户化配置是 DB 行级 key-value，只有 6 项规则、没有配置版本/灰度；审批流是单级审批（学生提交 → 任课教师/管理员一次通过或驳回），没有多级会签/转审；outbox 投递已支持多实例安全领取：每个实例各自 `@Scheduled` 轮询，先在短事务里 `FOR UPDATE SKIP LOCKED` 选到期行并写认领者 `claim_owner` + 租约 `lease_until`，HTTP 投递在事务外，状态更新带 `claim_owner` fencing（租约被接管时更新 0 行、返回 LOST）；实例宕机租约到期后可由其他实例重新认领。边界：领取逻辑有 7 条 JUnit（含租约接管返回 LOST），**没有在真实多实例 + MySQL 集群上做过并发压测**，租约时长（默认 30s）和批次大小需按实际投递耗时调；签名密钥放在配置项里，未接 KMS；mock OA 只用于本机联调，不替代真实第三方系统联调。
- 性能方面：2026-12-22 两轮本地 HTTP 压测，50/100/200 并发 0 失败；把访问日志改成异步批量后，200 并发 QPS 从 175–202 提到 564–1009，P95 从 1.9–2.1s 降到 0.38–0.77s；`course_list` 之前的瓶颈是整页渲染 + 前端逐个统计人数，2026-12-23 已改为 SQL 内一次带出已选人数、教师列表走 SQL 分页，并补了 `t_sc(cid)`、`t_course(tid)`、`t_log(create_time)`、`t_access_log(create_time)` 索引。2027-01-01 用同一脚本复测（暖机第二轮，73,062 请求 0 失败）：200 并发下 `course_list` QPS 564→889、P95 766→500ms，`my_courses` 940 QPS / P95 416ms（−7%），`enroll` 962 QPS / P95 404ms（+6%），未改动的两项波动在 ±10% 内；新起 JVM 的冷启动首轮明显偏低（`course_list` 388 QPS / P95 1196ms），只作冷启动参考，明细见 [docs/testing/load-test-report.md](docs/testing/load-test-report.md)。“万级数据分页是毫秒级”仍只是本地单请求感受，不是生产容量结论。

## Redis 缓存小实验（选做，零新增依赖）

课程推荐结果这类"读多写少、允许短暂过期"的数据适合缓存。这里没引 `spring-boot-starter-data-redis`，而是用 JDK Socket 按 RESP 协议手写了 `RedisCache`（`src/main/java/jhx/design/springboot/util/RedisCache.java`），只实现 SETEX / GET / DEL / PING，用于说明 key 设计、TTL 与缓存旁路回源；生产环境应换成 RedisTemplate / Lettuce。

两个演示程序在 `experiment` 包（`src/main/java/jhx/design/springboot/experiment/`），`RedisCache` 在 `util` 包。

```bash
# 前置：本机 Redis 在 6379（redis-server / Redis 服务已启动）
# 在项目根目录执行
javac -encoding UTF-8 -d /tmp/redisdemo \
  src/main/java/jhx/design/springboot/util/RedisCache.java \
  src/main/java/jhx/design/springboot/experiment/RedisCacheDemo.java
java -Dfile.encoding=UTF-8 -cp /tmp/redisdemo jhx.design.springboot.experiment.RedisCacheDemo
```

示例输出：第 1 次回源 139ms、第 2 次命中 1ms，结束删除 key（`course:hot:enroll`，TTL 60s）。缓存旁路：命中直接返回，未命中回源并写回。

### 缓存三问题对比实验（穿透 / 击穿 / 雪崩）

在上面旁路缓存的基础上，`experiment/RedisGuardDemo.java` 用纯 JDK 量化三个问题在不防护与防护下的差异，缓存层用 JDK Map 模拟（实际对应 `RedisCache` 的 setex/get）。

```bash
javac -encoding UTF-8 -d /tmp/coursehub-guard \
  src/main/java/jhx/design/springboot/util/RedisCache.java \
  src/main/java/jhx/design/springboot/experiment/RedisGuardDemo.java
java -Dfile.encoding=UTF-8 -cp /tmp/coursehub-guard jhx.design.springboot.experiment.RedisGuardDemo
```

本机实测输出（2026-12-10）：

| 场景 | 不防护 | 防护后 | 手段 |
|---|---|---|---|
| 穿透：10000 次查询中 9000 次是不存在的课程 ID | 回源 9000 次（约 18000ms） | 回源 85 次（约 170ms），拦截率 99.06% | BitSet 手写布隆过滤器，三个 FNV-1a 哈希 |
| 击穿：热点 key 过期瞬间 200 并发 | 回源 200 次 | 回源 1 次 | 进程内 ReentrantLock + double-check |
| 雪崩：100 个热点 key 的过期分布 | 100 个挤在第 60 秒同一时刻过期 | 峰值 6 个，分散到 47 个时间点 | TTL 加 0~59 秒随机抖动 |

生产环境需替换：布隆过滤器用 RedisBloom / Guava；击穿锁为进程内实现，多实例部署需换 Redis SETNX / Redisson；此处未引第三方库。

## 并发与线程安全实验（纯 JDK，零新增依赖）

`experiment/concurrency/ConcurrencyDemo.java` 覆盖五个场景：共享计数器、并发写入 HashMap 与 ArrayList、双重检查锁、线程池参数与四种拒绝策略、共享 SimpleDateFormat。多数场景跑 5 轮并统计偏差轮数。

```bash
javac -encoding UTF-8 -d out/cc \
  src/main/java/jhx/design/springboot/experiment/concurrency/ConcurrencyDemo.java
java -cp out/cc jhx.design.springboot.experiment.concurrency.ConcurrencyDemo all
# 可选参数：counter / map / list / dcl / pool / date
```

本机实测（JDK 21，16 核，2026-12-11）：

| 场景 | 无防护 | 线程安全实现 |
|---|---|---|
| 8 线程 × 100 万次累加 | 实测 2,610,715 / 8,000,000，丢失 67.4% | AtomicLong 800 万全中 89ms；LongAdder 800 万全中 26ms |
| 4 线程各 put 4000 个 key 进 HashMap | 5/5 轮丢数据，最差缺失 20.0%，全程无异常 | ConcurrentHashMap 5/5 轮 size 精确 |
| 4 线程各 add 2000 个元素进 ArrayList | 5/5 轮丢元素，最差缺失 59.0%，单轮抛过 ArrayIndexOutOfBoundsException | CopyOnWriteArrayList 数量精确，耗时 25ms 对 0–2ms |
| 共享 SimpleDateFormat 2 万次格式化 | 结果错误 53.1%，但零异常 | ThreadLocal 与 DateTimeFormatter 均 0 错 |
| 线程池 core=2 max=8 + 无界队列 | poolSize 恒为 2，队列积压 18，max 不生效 | 有界队列容量 4 时容量上限 12，超出才进拒绝策略 |

双重检查锁一项是负结果：非 volatile 版在本机 400 万次读取中未观测到未初始化实例，说明该重排序依赖内存模型、不能靠压测证伪，写法仍须加 `volatile`。明细与口径见 [docs/concurrency-experiments.md](docs/concurrency-experiments.md)。

## License

MIT

