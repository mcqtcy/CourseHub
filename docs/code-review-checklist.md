# CourseHub 代码审查清单（代码评审 / 提交前自检）

> 面向本项目实际改动的自查表：每条都给出仓库里的真实例子。改代码、提 PR 或面试讲「怎么做代码审查」时按这张表走一遍即可。

## 1. 权限（菜单 + 数据两层）

- [ ] 新增路由是否在 `MenuAuthorizationFilter` 里归类：管理员页归 admin、教师写操作进 `isTeachingWrite`、学生自助进 `isSelfService`，并补一条过滤测试
- [ ] 涉及他人数据的读写，Service 层是否校验归属：学生只用会话里的 `sid`（不从参数取），教师只审批 `course.tid == refId` 的课程
- [ ] 被过滤器拦的路径是 HTML 403，被 Service 拦的是业务 JSON `code=403`；不要混写
- 例子：`/enroll/approve` 学生访问被过滤器拦为 HTTP 403；非任课教师调用则进入 Service，返回 `{"code":403,"msg":"越权拦截…"}`

## 2. 参数与注入

- [ ] 能用 `#{}` 的地方不用 `${}`（XML 里全文搜 `${`，目前 0 处）
- [ ] 模糊查询用 `concat('%', #{kw}, '%')`，不在 Java 里拼 SQL 字符串
- [ ] 状态、角色等枚举参数先校验再进逻辑；非法值返回 400/409，不落入通用 500
- [ ] 登录失败要有次数上限：连续 5 次错误锁定 10 分钟，返回 `code=429`

## 3. 输出与转义

- [ ] 用户输入落库后，模板输出必须由 Thymeleaf 转义（`th:text`，不用 `th:utext`）；`<img src=x onerror=...>` 这类存储型 XSS 走 `textContent` 渲染
- [ ] JSON 响应不返回 `password`、`salt`、`secret`、密钥等敏感字段；对外事件 payload 不携带内部主键之外的信息

## 4. 事务、并发与幂等

- [ ] 选课/退课事务里先 `select … for update` 锁学生行，再查冲突与门数上限；同一学生的并发选课串行化
- [ ] 依赖唯一索引兜底：`t_sc(sid,cid)`、在途单生成列 `active_key` + `uk_apply_active`、outbox `event_id` 唯一键；捕获 `DuplicateKeyException` 转业务冲突
- [ ] 状态流转用 CAS：`UPDATE … WHERE id=? AND status=?`，受影响行数≠1 时抛业务 409，不能「先查再改」
- [ ] 审批通过落选课、写审批日志、写 outbox 在同一 `@Transactional` 内；任一步异常整体回滚、申请单保持原状态
- [ ] 重试/定时任务要可重复执行：`dispatchDue` 只取 `PENDING` 且 `next_retry_time <= now` 的行，已 SENT/DEAD 不重复投递

## 5. SQL 与性能

- [ ] 新查询先 `EXPLAIN`（见 `docs/index-benchmark.md`）：避免大表 `LIKE '%x%'` 与无索引排序；联合索引 `(username, create_time)` 实测把 `Using filesort` 变成索引扫描
- [ ] 分页查询统一走 `PageHelper`，不手工拼 `LIMIT` 字符串
- [ ] 批量写入（Excel 导入、批量成绩）先校验后落库，单条失败不影响合法行，并返回跳过条数

## 6. 错误码与响应一致性

- [ ] 业务响应统一 `{code,msg,…}`：200 成功；400 参数/配置非法；403 越权；409 业务冲突（重复、时间窗、门数上限、审批模式、终态）；429 登录锁定；500 业务失败
- [ ] 控制器异常映射集中在 `@ExceptionHandler`（`IllegalArgumentException`/`IllegalStateException → 409`、`SecurityException → 403`），不要在方法里散落 try-catch

## 7. 测试与回归

- [ ] 新功能至少配三类证据：JUnit 纯逻辑单测、接口自动化用例（`tests/api/`）、涉及交互的配 UI 用例（`tests/ui/`）
- [ ] 能离线跑的测试优先离线；依赖 8081 实例的测试每个用例自清理数据（`clean_config`、`cleanup_student_data`）
- [ ] 修缺陷必须写回归用例并更新 `docs/testing/defect-record.md`（缺陷编号、发现方式、根因、修复、回归结果）
- [ ] 提交前跑：`mvn test`（63 条）、`pytest tests/api`（33 条）、`pytest tests/ui`（9 条）；CI 的 `api-and-ui-e2e` job 用 MySQL 8 service 复跑接口与 UI

## 8. 提交约定

- [ ] 一个提交只做一件事，提交信息说明「做了什么、验证结果」
- [ ] README、`docs/`、测试计数与代码同步更新；不把本地密钥、`llm_config.json` 打进仓库
