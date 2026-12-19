# 流量录制回放与比对（`tools/traffic_replay/`）

纯标准库（`urllib` + `CookieJar`），零第三方依赖。解决的问题：接口测试（`tests/api/` 33 条）是**手写断言**的回归；这里补的是**基线比对**——把测试实例真实响应录成基线（`traffic.jsonl`），改动后按同一批请求重放，逐字段比对状态码与业务字段。可接 CI 当回归门禁。

## 用法

```bash
cd tools/traffic_replay
# 1) 录制基线（测试实例需关闭图形验证码）
python traffic_replay.py record --base-url http://127.0.0.1:8081 \
  --scenario scenario_example.json --out traffic_baseline.jsonl
# 2) 重放并比对（有差异退出码 1，登录/连接失败退出码 2，全一致 0）
python traffic_replay.py replay --base-url http://127.0.0.1:8081 \
  --traffic traffic_baseline.jsonl --out reports/report.md --json reports/report.json
```

支持 `GET / POST` 与 `query` / `form` / `json` 三种载荷；场景文件（`scenario_example.json`）定义角色账号与步骤，未声明 `role` 的步骤按匿名处理。

## 比对规则

| 维度 | 规则 |
|---|---|
| 状态码 | 必须完全一致（不同即报 `$status`） |
| 内容类型 | 按 JSON / 文本两类比对，类型族变了直接报 `$content-type` |
| JSON 响应 | 先递归剔除易变字段，再按字段路径逐项比（`$.data.items[0].name` 精确到字段），最多列 8 条 |
| 文本/HTML | 空白归一化后比对，不同报 `$text` 并给出摘要 |
| 默认忽略字段 | `timestamp`、`createTime`、`updateTime`、`createTimeStr`、`updateTimeStr`、`serverTime`、`traceId`、`requestId`、`token`、`sessionId`、`csrf`；可用 `--ignore 字段名` 追加 |
| 登录失败 | 记为 `ERROR` 并退出码 2，不会被当成通过 |

## 2026-12-19 实测（8081 测试实例，关验证码）

- 录制场景 `scenario_example.json`（登录页 + 学生我的申请接口 + 学生选课列表页）→ 重放：3/3 一致，退出码 0；
- 篡改检测由离线自测覆盖（改业务字段、改状态码、改页面内容、登录失败）；
- 离线自测 9 条：`python -m pytest tests -q`（本地假服务，不联网）。

## 边界

- 不做并发/压测（并发压测在 ProjectQA_RAG 的 `loadtest_gateway.py`）；不处理文件上传、WebSocket、二进制响应；
- 基线里出现的随机 token 需要自己加进 `--ignore`，工具不做自动学习；
- 录制文件会包含测试账号（`meta.users`），只提交测试环境账号，别放真实凭据。
