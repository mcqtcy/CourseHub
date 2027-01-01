# CourseHub 接口自动化测试（pytest + requests）

38 条 HTTP 接口用例，与 JUnit 单测（82 条）、Playwright UI 测试（9 条）组成三层测试，合计 129 条。

## 覆盖范围

`test_api_coursehub.py`（13 条，原基线）：

- 认证：未登录访问被重定向、错误账号登录拒绝、学生登录态
- 权限：学生访问管理页 403、学生调用教师批量录入接口 403、教师仅能操作本人任教课程
- 选课业务：选课成功、时间冲突 409、退课恢复、重复选课幂等、不存在的课程、已有成绩不可退
- 并发：5 线程并发选同一门课只成功 1 次；2 线程并发选时间冲突的两门课只成功 1 门
- 查询：我的选课、成绩单 GPA/排名页、教师成绩列表按姓名筛选
- 输入校验：批量录入分数越界/格式错误跳过，不污染数据库

`test_enroll_approval_api.py`（10 条，2026-12-18 新增）：

- 申请 → 任课教师审批通过 → 立即落选课（已选 4→5），审批日志 SUBMIT/APPROVE，outbox 生成 `ENROLL_APPROVED:{applyId}`
- 同一课程重复提交待审申请返回 409；撤回后可重新申请
- 草稿 → 重复申请被拒、草稿不能审批 → 提交草稿 → 管理员通过
- 驳回：不落选课、带审批意见、outbox 生成 `ENROLL_REJECTED:{applyId}`；终结单不能再审批或撤回
- 2 线程并发审批同一申请单：仅 1 次成功、另 1 次 409，审批日志与 outbox 各仅 1 条
- 非任课教师审批 403 越权、学生调用审批接口被权限过滤器 403
- 审批模式开关：开启后直接选课 409 并提示走申请，审批通过仍可落课；关闭后恢复直接选课
- 时间窗/门数上限即时生效（409）、非法配置（结束早于开始）返回 400
- 冲突校验开关：关闭时同时间段两门课都能选上，恢复开启后第二门 409
- 集成对账权限与页面：学生/教师访问 `/integration/api/outbox` 403，管理员页面与 summary 正常，`/integration/dispatch` 可调用

`test_capacity_api.py`（1 条，2026-12-22 新增）：

- 教师把 cid=9 容量临时改为 3，10 个种子学生（20240002–20240011）各自会话在 Barrier 后并发选课：恰好 3 个业务码 200、7 个 409「课程容量已满」，第 11 个学生再选仍 409；用例 finally 退课并恢复容量 50

`test_security_api.py`（14 条，2026-12-18 新增，2026-12-26 补 4 条跨教师写接口归属越权）：

- 未登录访问 10 个受保护 GET 页面/接口与 6 个 POST 动作均被拦截（302 回登录页，不返回成功 JSON）
- 登出后旧会话访问 `/enroll/api/my` 失效
- 登录用户名/密码带 SQL 注入串均被拒绝，且不留登录态
- 连续 5 次错密第 5 次返回 429 锁定 10 分钟，之后仍 429；其他账号不受影响
- 教师访问管理员接口（配置页 GET/POST、outbox 页与 API、用户/日志列表、retry/dispatch）全部 403；教师审批页与管理员页面正常
- 申请接口附加 `status=APPROVED`、`sid=999`、`reviewerId=1`、`role=admin` 不生效，状态仍 PENDING；`/enroll/api/my?sid=999` 与 `/sc/myCourses?sid=999` 只返回本人数据
- 申请理由写入 `<img src=x onerror=alert(1)>`，学生「我的申请」与教师审批页均转义输出（`&lt;img…&gt;`），原始标签不出现
- `/sc/list?sName=' OR '1'='1` 在教师（内存过滤）与管理员（MyBatis `#{}` 预编译）两条路径均返回 0 条、无 SQL 报错
- 改密：原密码错误、新密码不足 6 位均被拒绝，原密码仍可登录
- `/enroll/api/my` 与 `/integration/api/outbox` 响应不含 password、salt、secret 字段
- 教师跨课程写接口越权 403：非任课教师对学生 1 的 Java 程序设计成绩新增、修改、删除（`/sc/add`、`/sc/update`、`/sc/delete`）均 403，成绩保持 73.0 不变；本教师删除已有成绩按业务规则 409 拒绝
- 教师改挂他人课程 403：非任课教师 `/course/update` 更新他人课程返回 403，更新本人课程仍 200

## 运行

```powershell
# 测试实例使用 8081 并关闭验证码与选课限流（不要用 8080 日常实例）
$env:CAPTCHA_ENABLED = "false"
$env:ENROLL_RATE_LIMIT_ENABLED = "false"
mvn spring-boot:run "-Dspring-boot.run.arguments=--server.port=8081"

# 安装依赖（可复用 tests/ui 的 venv）
.\.venv\Scripts\pip install -r tests/api/requirements.txt
$env:COURSEHUB_BASE_URL = "http://127.0.0.1:8081"
.\.venv\Scripts\python -m pytest tests/api -v
```

## 数据清理与隔离

- 测试使用学生 `20240001 / 123456`，依赖种子基线：已选 4 门有成绩课程（cid 1/5/6/7）；教师 `T2024012` 教 cid 9 机器学习导论、`T2024009` 教 cid 15 线性代数。
- 每个用例前后调用 `/enroll/withdraw`、`/sc/drop?cid=9|15` 清理无成绩测试选课与未决申请单，保证可重复执行。
- `clean_config` fixture 在每条新用例前后把 5 项业务规则恢复默认值（冲突校验开、时间窗空、门数 0、审批模式关）。
- 原有教师批量录入用例使用 `T2024001 / 123456`，越界数据被跳过，不修改真实成绩。
- `test_security_api.py` 的锁定用例只用随机不存在的用户名（`lock_*`），不会锁到共享账号；改密用例只发失败请求，不改真实密码；每个用例创建的申请单由 `student` fixture 前后撤回。
- 容量用例使用 20240002–20240012 登录并选/退 cid 9，前后清理这 11 个学生的 cid 9 选课，`finally` 把 cid 9 容量恢复为 50；不会影响 `20240001` 的种子选课。
