# AI 生成用例执行报告

| 项 | 值 |
|---|---|
| 目标实例 | `http://127.0.0.1:8081` |
| 生成时间 | 2026-12-19 12:51:09 |
| 用例来源 | `valid_cases.jsonl`（规则校验通过） |
| 判定口径 | 契约 kind=json 比响应体 `code`；kind=page 比 HTTP 状态码（不跟随重定向） |
| 执行结果 | 共 24 条：状态码符合 11、不符合 13、符合率 45.8% |
| 含未绑定占位符 | 3 条 |

> 只判定状态码；断言文本（如 GPA 数值、提示文案）不在自动判定范围内。每条用例只执行一次，未做前置数据编排与执行后清理，请对独立测试库运行。

## 明细

| # | 接口 | 用例 | 角色 | 预期 | 实际 | 符合 | 备注 |
|---|---|---|---|---|---|---|---|
| 1 | POST /login | EP-01 | anonymous | 429 | 500 | ❌ | status_mismatch |
| 2 | GET /sc/myCourses | EP-02 | student | 200 | 200 | ✅ |  |
| 3 | POST /sc/enroll | EP-03 | student | 200 | — | ❌ | non_json_body(http=400)；占位符:cid=valid_course_id |
| 4 | POST /sc/enroll | EP-03 | student | 409 | — | ❌ | non_json_body(http=400)；占位符:cid=conflicting_course_id |
| 5 | POST /sc/drop | EP-04 | student | 500 | — | ❌ | non_json_body(http=400)；占位符:cid=已有成绩课程ID |
| 6 | GET /enroll/api/my | EP-05 | student | 200 | 200 | ✅ |  |
| 7 | GET /enroll/api/my | EP-05 | student | 200 | 200 | ✅ |  |
| 8 | POST /enroll/apply | EP-06 | student | 200 | 409 | ❌ | status_mismatch |
| 9 | POST /enroll/apply | EP-06 | student | 409 | 409 | ✅ |  |
| 10 | POST /enroll/draft | EP-07 | student | 200 | 409 | ❌ | status_mismatch |
| 11 | POST /enroll/draft | EP-07 | student | 409 | 409 | ✅ |  |
| 12 | POST /enroll/submitDraft | EP-08 | student | 200 | 409 | ❌ | status_mismatch |
| 13 | POST /enroll/submitDraft | EP-08 | student | 409 | 409 | ✅ |  |
| 14 | POST /enroll/withdraw | EP-09 | student | 200 | 409 | ❌ | status_mismatch |
| 15 | POST /enroll/withdraw | EP-09 | student | 409 | 409 | ✅ |  |
| 16 | GET /enroll/pending | EP-10 | teacher | 200 | 200 | ✅ |  |
| 17 | GET /enroll/pending | EP-10 | admin | 200 | 200 | ✅ |  |
| 18 | POST /enroll/approve | EP-11 | teacher | 200 | 409 | ❌ | status_mismatch |
| 19 | POST /enroll/approve | EP-11 | teacher | 403 | 409 | ❌ | status_mismatch |
| 20 | POST /enroll/reject | EP-12 | teacher | 200 | 409 | ❌ | status_mismatch |
| 21 | POST /enroll/reject | EP-12 | admin | 403 | 409 | ❌ | status_mismatch |
| 22 | GET /enroll/admin/config | EP-13 | admin | 200 | 200 | ✅ |  |
| 23 | POST /enroll/admin/config | EP-14 | admin | 400 | 200 | ❌ | status_mismatch |
| 24 | GET /integration/api/outbox | EP-15 | admin | 200 | 200 | ✅ |  |

## 不符合项归类

| 原因 | 条数 |
|---|---|
| status_mismatch | 10 |
| non_json_body | 3 |
