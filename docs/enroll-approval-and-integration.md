# 客户化配置、选课审批与外部集成（2026-12-18）

面向 ERP / 企业软件客户化开发场景加的一组真实功能：规则不改代码可调、选课走申请单审批、审批结果可靠投递到外部 OA。零新增 Maven 依赖，默认配置与升级前行为一致（原有 13 条接口、9 条 UI、32 条 JUnit 全部保持通过）。

## 1. 客户化业务规则配置（t_biz_config）

| 配置键 | 默认 | 含义 | 生效点 |
|---|---|---|---|
| `enroll.conflict_check.enabled` | `1` | 选课时间冲突校验开关 | `ScoreServiceImpl.enroll` 与申请提交校验 |
| `enroll.window.start` / `enroll.window.end` | 空 | 选课时间窗（`yyyy-MM-dd HH:mm:ss` 或 `yyyy-MM-dd`，留空不限） | 直接选课与提交申请 |
| `enroll.max_courses` | `0` | 每生已选门数上限，0 不限 | 直接选课与提交申请 |
| `enroll.approval.required` | `0` | 审批模式：开启后 `/sc/enroll` 返回 409 引导提交申请单 | `ScoreController.enroll` |

- 存 `t_biz_config(conf_key PK, conf_value, conf_desc, update_time)`，服务每次请求直接查库、无本地缓存，管理员保存后下一次请求即生效。
- 保存前 `EnrollPolicy.validateConfig` 校验：结束不能早于开始、日期格式合法、门数非负整数；非法返回 400 且不落库。
- 页面：管理员 `/enroll/admin/config`；默认值由 `sql/course_sys.sql` 与启动迁移 `AccountDataMigration` 同时保证。

## 2. 选课申请审批流

状态机（`EnrollApplyStateMachine`，纯逻辑可单测）：

```
DRAFT ──提交──▶ PENDING ──通过──▶ APPROVED（同事务落选课）
  │               ├──驳回──▶ REJECTED
  └──撤回──▶ WITHDRAWN ◀──撤回──┘
```

- 表：`t_enroll_apply`（申请单）、`t_approval_log`（动作、前后状态、操作人、意见）。
- 同一学生同一课程同时只能有一张 `DRAFT/PENDING` 单：生成列 `active_key = CASE WHEN status IN ('DRAFT','PENDING') THEN CONCAT(sid,'-',cid) END STORED` + 唯一索引 `uk_apply_active`；并发插入撞唯一键时转换为业务 409。
- 审批并发安全：`UPDATE t_enroll_apply SET status=#{to} … WHERE id=#{id} AND status='PENDING'`，受影响行数必须为 1；2 个教师同时点通过只有一个成功，另一个返回 409「已被其他教师处理」。审批通过后在同一事务里调用 `ScoreService.enroll`（同样先 `lockStudentForUpdate` 锁学生行），失败则整体回滚、申请单仍为 PENDING。
- 权限：学生只能操作本人申请（`sid` 从会话取）；教师只能审批 `course.tid == user.refId` 的课程；管理员不限。路径权限由 `MenuAuthorizationFilter` 白名单：学生自助 `/enroll/my`、`/enroll/api/my`、`/enroll/apply|draft|submitDraft|withdraw`；教师 `/enroll/approve|reject` 与菜单 `/enroll/pending`；配置与对账仅管理员。

## 3. 集成 outbox（审批结果 → 外部 OA）

- 审批通过/驳回时，与状态更新**同一事务**插入 `t_integration_outbox`：`event_id` 唯一（`ENROLL_APPROVED:{applyId}` / `ENROLL_REJECTED:{applyId}`），重复写被唯一键忽略，保证幂等。
- 定时投递（`OutboxDispatcher`，`@Scheduled`，默认 3s 轮询、启动 8s 后首投；`coursehub.outbox.enabled=false` 可关）。
- 请求头：`X-Event-Id`、`X-Timestamp`(ms)、`X-Nonce`、`X-Signature = HMAC-SHA256(secret, timestamp + "\n" + nonce + "\n" + eventId + "\n" + sha256Hex(payload))`（小写 hex）。
- 结果处理：
  - 2xx：`markSent`，解析响应 JSON 的 `receiptId` 回填，状态 SENT；
  - 408 / 429 / 5xx / 网络异常：`retry_count+1`，`next_retry_time = now + min(base * 2^(n-1), max)`（默认 base 5s、封顶 300s），达到 `max-retries`（默认 5）转 DEAD；
  - 其余 4xx（永久错误）：直接 DEAD。
- 对账页 `/integration/outbox`（仅管理员）：PENDING/SENT/DEAD/合计统计、每条的状态/重试次数/下次重试/HTTP 状态/回执号/最后错误/payload；DEAD 可「重置重试」回 PENDING；可「立即投递」触发一轮。JSON：`/integration/api/outbox`。
- 外部接收方：`tools/mock_oa/MockOaServer.java`（JDK `HttpServer`，默认 18080）：校验 ±5 分钟时间戳、HMAC 签名；同 `X-Event-Id` 重发返回原回执（幂等）；`/oa/receipts` 查询；`/oa/_fault?status=500&count=N` 注入 N 次故障；`POST /oa/_reset` 重置。

## 4. 2026-12-18 本机实测

| 项 | 结果 |
|---|---|
| JUnit (`mvn test`) | 63/63 通过（原 32 + 新 31） |
| 接口自动化 (`pytest tests/api`) | 34/34 通过（原 13 + 审批 10 + 安全与权限 10 + 容量并发 1，7.94s） |
| UI 自动化 (`pytest tests/ui`) | 9/9 通过（42.91s，默认配置不变） |
| 正常审批回调 | SENT，`retryCount=0`，回执 `OA-MXSQH4W9-1`，mock OA 收到 1 条 |
| 注入 500×2 | 重试后 SENT，`retryCount=2`、`lastHttpStatus=200`，回执 `OA-MXSQH7NS-2` |
| 注入 500×10（max-retries=3） | DEAD，`retryCount=3`，`lastError=HTTP 500 {"code":500,"msg":"injected fault"}`；`/integration/retry` 后 SENT |
| mock OA 安全校验 | 过期时间戳 → 401 timestamp expired；错误签名 → 401 bad signature |

本机验证使用的 8081 临时实例与 mock OA 进程只用于测试，验证完已停止；8080 日常实例未被触碰。
