# CourseHub 中的设计模式与架构手法

> 均为仓库里实际存在的代码，位置给到文件；括号内为对应的 JUnit 覆盖。

| 手法 | 位置 | 具体做法 |
|---|---|---|
| 代理（AOP） | `aop/LogAspect.java` | `@Aspect` + `@Pointcut` 命中所有 controller 方法，`@After` 统一写操作日志；业务方法内不侵入日志代码 |
| 责任链 / 过滤器链 | `config/MenuAuthorizationFilter.java`、`filter/AccessLogFilter.java` | 继承 Shiro `AccessControlFilter`，在过滤链上按 URI 与方法逐层判断：首页放行 → admin 放行 → 写操作拒绝 → 菜单 URL 前缀匹配；`AccessLogFilter` 独立挂在链上记访问日志。新增的审批/配置/对账路径接在同一处：`isTeachingWrite` 增加 `/enroll/approve`、`/enroll/reject`，`isSelfService` 增加 `/enroll/my`、`/enroll/api/my`、`/enroll/apply`、`/enroll/draft`、`/enroll/submitDraft`、`/enroll/withdraw`（`MenuAuthorizationFilterEnrollAccessTest` 5 条） |
| 模板方法 | `config/UserRealm.java` | 继承 `AuthorizingRealm`，实现框架留出的 `doGetAuthenticationInfo` / `doGetAuthorizationInfo` 钩子，认证与授权主流程由父类固定 |
| 工厂 / 容器装配 | `config/ShiroConfig.java`、`config/DataSourceParamConfig.java` | 用 `@Bean` 构造 `DefaultWebSecurityManager`、`ShiroFilterFactoryBean`、Druid 数据源，对象创建交给 Spring 容器 |
| 状态机（状态模式思想） | `util/EnrollApplyStateMachine.java`、`service/EnrollApplyService.java` | 选课申请状态 `DRAFT → PENDING → APPROVED / REJECTED`，`DRAFT / PENDING → WITHDRAWN`，终态不可流转；`canTransit / requireTransit / actionOf / canReview` 把「谁能对当前状态做什么」集中在纯逻辑类里（`EnrollApplyStateMachineTest` 5 条） |
| 事务性 outbox（事件落表 + 异步投递） | `service/EnrollApplyService.java`、`service/OutboxDispatcher.java`、`util/OutboxPolicy.java` | 审批结果与 `t_integration_outbox` 同一事务写入（`event_id` 唯一键幂等），`@Scheduled` 轮询到期记录并 POST 外部 OA；失败按指数退避改期，超上限转 `DEAD`；把「业务提交」与「外部通知」解耦，外部系统宕机不影响审批（`OutboxPolicyTest` 7 条） |
| 乐观 CAS（无锁并发控制） | `EnrollApplyMapper.transition`（SQL：`UPDATE … WHERE id=#{id} AND status=#{from}`） | 以「受影响行数是否为 1」判断是否抢到状态流转，配合 `t_enroll_apply` 的生成列 `active_key` + 唯一索引 `uk_apply_active` 防止同一学生同一课程出现多张在途单；2 线程并发审批恰好 1 个成功，另 1 个 409（JUnit + 接口自动化 `test_concurrent_approve_only_one_effective`） |
| 越权前置校验（业务权限） | `EnrollApplyStateMachine.canReview`、`EnrollApplyService.review` | 教师只能审批 `course.tid == user.refId` 的课程，管理员不限；不满足抛 `SecurityException`，由控制器异常处理映射为业务 `code=403`，与过滤器层 403 形成「菜单权限 + 数据权限」双保险（`test_other_teacher_and_student_cannot_approve`） |
| 纯函数 / 工具策略 | `util/EnrollPolicy.java`、`util/IntegrationSigner.java`、`util/OutboxPolicy.java` | 配置校验、时间窗与门数上限、HMAC-SHA256 签名、payload 转义、退避与 DEAD 判定都写成不依赖 Spring 的纯逻辑，JUnit 直接测边界（`EnrollPolicyTest` 8 条、`IntegrationSignerTest` 6 条） |
| 分层（Controller–Service–Mapper） | `controller/`、`service/`、`mapper/`、`resources/mapper/*.xml` | 控制器只做参数绑定与响应封装，规则在 Service，SQL 在 MyBatis XML；新模块 `EnrollApplyController` / `IntegrationController` 沿用同一分层 |

## 单元测试

`src/test/java/` 下 15 个测试类、78 条 JUnit 5 测试：

| 测试类 | 条数 | 覆盖 |
|---|---|---|
| `MD5UtilTest` | 9 | 已知向量、空串、null、加盐等价性、盐格式与唯一性 |
| `MenuAuthorizationFilterTest` | 5 | 首页放行、admin 放行、非 GET 拒绝、写操作拒绝、菜单前缀匹配 |
| `MenuAuthorizationFilterEnrollAccessTest` | 5 | 新增审批/配置/对账/自助申请路径的放行与拦截 |
| `CourseTimeConflictTest` | 5 | 星期不同不冲突、节次重叠、相接边界、空字段兜底 |
| `CourseControllerEnrollmentTest` | 3 | 选课人数统计结果转换 |
| `UserServiceImplTest` | 10 | 账号开通、学号/教工号绑定、独立盐、改密校验与强制重新登录 |
| `EnrollPolicyTest` | 8 | 配置默认值、时间窗边界、门数上限、非法配置校验 |
| `EnrollApplyStateMachineTest` | 5 | 合法/非法流转、动作判定、审批权限 |
| `IntegrationSignerTest` | 6 | SHA-256 与 HMAC 公开向量、篡改检测、时间戳 |
| `OutboxPolicyTest` | 7 | 幂等键、payload 转义、回执解析、退避、DEAD 判定 |
| `PasswordUtilTest` | 3 | BCrypt 哈希与校验、老库 MD5 兼容分支 |
| `ButtonPermissionCatalogTest` | 3 | 按钮级权限码目录与模板显隐映射 |
| `OutboxClaimServiceTest` | 3 | 多实例租约领取：认领、租约接管返回 LOST |
| `OutboxDispatcherTest` | 4 | 外部投递与 fencing：重试、DEAD、状态更新带认领者校验 |
| `CourseOwnershipGuardTest` | 2 | 管理员放行、教师仅可操作本人课程、改挂他人课程拒绝、学生/未登录/空课程号拒绝且不查库 |

`pom.xml` 中已引入 `spring-boot-starter-test`，无新增依赖。另见 [code-review-checklist.md](code-review-checklist.md)（代码审查自检表）与 [../tools/ai_testgen/README.md](../tools/ai_testgen/README.md)（AI 用例生成与校验工具）。
