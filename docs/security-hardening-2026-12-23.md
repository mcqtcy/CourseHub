# 账号安全与课程列表查询加固（2026-12-23）

这一轮把 CourseHub 里几个安全与性能上的薄弱点补成了真实现：密码哈希升级、登录失败持久化、按钮级权限、课程列表查询优化。

## 1. 密码从 MD5+salt 升级为 BCrypt

- 新增依赖 `org.springframework.security:spring-security-crypto:6.2.0`。
- 新增 `util/PasswordUtil`：新密码统一用 BCrypt（强度 10）生成；校验时 BCrypt 直接匹配，老 MD5 密文回退 `MD5(明文 + salt)`，用 `MessageDigest.isEqual` 做常数时间比较。
- 老的 MD5 账号不用停机刷库：`UserRealm` 登录校验通过后，发现是旧格式就立刻改写成 BCrypt 并将 `salt` 置空（懒迁移）。
- 账号开通、管理员重置、本人改密、`verifyPassword` 全部切到 BCrypt。
- 老库 `t_user.password` 原来是 `varchar(50)`，BCrypt 密文固定 60 位，`AccountDataMigration` 启动时自动 `modify` 为 `varchar(100)`；建表脚本同步改为 `VARCHAR(100)`。
- 同时保留 `isBcrypt` 保护，避免旧迁移逻辑把 BCrypt 密码误判为异常再重置成 123456。

实测：`admin / T2024001 / 20240001` 首次登录后库里密码均从 32 位 MD5 变为 60 位 `$2a$10$...`，`salt` 为空，再次登录正常。

## 2. 登录失败计数持久化

- 新增表 `t_login_attempt(username 主键, fail_count, lock_until, last_fail_at, updated_at)`。
- 新增 `LoginAttemptMapper` + `LoginAttemptService`：连续失败 5 次锁定 10 分钟；校验失败按剩余次数提示；锁定期内直接返回 429；成功登录清空失败记录。
- `UserController` 删除原来的内存 `ConcurrentHashMap`，多实例/重启后锁定状态不丢。
- `recordFailure` 用单条 `INSERT ... ON DUPLICATE KEY UPDATE` 完成累加和上锁判断；锁过期后从 1 重新计数，锁定期间再次失败不会顺延截止时间。
- 注意点：MyBatis XML 里的 `<=` / `>=` 必须放进 CDATA，否则启动时 XML 解析直接报错。

实测（临时账号，测完已清理）：

| 操作 | 结果 |
|---|---|
| 第 1~4 次输错密码 | 500，提示剩余 4/3/2/1 次 |
| 第 5 次输错 | 429，锁定 10 分钟，`lock_until` 写入数据库 |
| 锁定期间继续请求（错误或正确密码） | 429，提示剩余秒数 |
| 把 `lock_until` 调到过去后再输错 | 失败次数从 1 重新计，`lock_until` 清空 |
| 锁定过期后输入正确密码 | 登录成功，失败记录行被删除 |

## 3. 按钮级权限（RBAC 权限码）

- 之前权限只到「菜单/URL」和「角色」两层：学生看不到按钮，但教师页面上仍能点到「删除课程」，删除接口也会放行。
- 新增 `util/ButtonPermissionCatalog` 统一维护权限码：`course:add/edit/delete/import/export`、`score:add/edit/delete/import/export`。管理员返回 `*`，教师拥有除 `course:delete` 以外的教学权限，学生为空。
- `UserRealm` 授权时把权限码写入 Shiro；`CourseController`、`ScoreController` 的写接口加 `@RequiresPermissions`。
- 新增 `PermissionModelAdvice`（`@ControllerAdvice`）：给所有模板注入 `perms`，并统一处理 `AuthorizationException`，HTML 请求返回 403 页面、JSON 请求返回 403 JSON。
- `course-list.html`、`sc-list.html` 的按钮改用 `perms.contains(...)` 控制显隐。

实测：

| 角色 | 页面按钮 | 直接调接口 |
|---|---|---|
| 教师 | 课程列表有「修改」、无「删除」 | `GET /course/delete` 返回 403；`/sc/delete` 可正常进入业务逻辑 |
| 学生 | 成绩列表无修改/删除/新增按钮 | `GET /sc/delete` 返回 403 |
| 管理员 | 课程列表修改、删除按钮都有 | 正常进入业务逻辑 |

## 4. 索引与 course_list 查询优化

- 补普通索引：`t_sc(cid)`、`t_course(tid)`、`t_log(create_time)`、`t_access_log(create_time)`；`sql/course_sys.sql` 同步，老库由启动迁移自动补。
- 之前 `course_list` 是查全表后在内存按教师过滤，再发一堆请求统计每门课已选人数。现在：
  - `CourseMapper.xml` 的 `courseListColumns` 在分页查询里用子查询一次带出每门课已选人数（走 `idx_sc_cid`）；
  - 新增 `findPageByTeacher`，教师分支直接 SQL 分页，不再 `findAll()`；
  - 模板直接渲染 `${c.enrolled}/${c.capacity}`，删掉原来的前端统计脚本。
- 实测：教师账号课程列表只显示本人 3 门课，人数直接由服务端渲染为 `24 / 50`、`10 / 50` 等。

## 5. 自动化验证

- JUnit：76 条全部通过（原 70 条中 4 条 MD5 断言改写为 BCrypt，新增 `PasswordUtilTest` 3 条、`ButtonPermissionCatalogTest` 3 条）。
- API 自动化：`tests/api` 34 条全部通过（针对 8081 关闭验证码的测试实例）。
- 注：以上为 2026-12-23 当日快照；2026-12-26 新增课程归属校验（`CourseOwnershipGuardTest` 2 条 + `test_security_api.py` 4 条）后，现行口径见 README（2027-01-01 为 JUnit 82 条、接口 38 条、UI 9 条）。
- UI 自动化：9/9 通过（43.23s）。Windows 下 `tests/ui/conftest.py` 默认复用系统 Edge，只需安装 Python 包（装在独立依赖目录即可，可用 venv），不用下载 Chromium；页面渲染与按钮显隐另外用 HTTP 请求核对了教师/管理员/学生三种角色。
- 运行测试实例时发现并修复的两个真实问题：Mapper XML 比较符未放 CDATA 导致应用起不来；`t_user.password` 长度 50 导致 BCrypt 懒升级写入报 `Data too long`。