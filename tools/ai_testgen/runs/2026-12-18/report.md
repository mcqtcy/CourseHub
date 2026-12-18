# AI 测试用例生成与校验报告

- 生成时间：2026-12-18T18:30:29+08:00；模型：`glm-4-flash`；知识库：34 条（33 条接口用例 + 1 条缺陷记录）；检索 Top-3；每接口生成 2 条
- 合计生成 **30** 条，校验合法 **24** 条，合法率 **80.0%**；与契约状态码冲突 **3** 条；重复 **0** 条；引用错误 **3** 条
- Token 用量：prompt 8585 / completion 3535 / total 12120

## 分接口结果

| 接口 | 方法 | 路径 | 生成 | 合法 | 失败原因 | 耗时 |
|---|---|---|---|---|---|---|
| EP-01 登录 | POST | /login | 2 | 1 | citations_empty×1 | 10.2s |
| EP-02 我的选课与成绩单 | GET | /sc/myCourses | 2 | 1 | role_not_allowed×1；status_out_of_contract×1 | 10.9s |
| EP-03 直接选课 | POST | /sc/enroll | 2 | 2 | 无 | 12.8s |
| EP-04 退课 | POST | /sc/drop | 2 | 1 | citations_empty×1 | 11.7s |
| EP-05 我的选课申请列表 | GET | /enroll/api/my | 2 | 2 | 无 | 11.7s |
| EP-06 提交选课申请 | POST | /enroll/apply | 2 | 2 | 无 | 11.5s |
| EP-07 保存申请草稿 | POST | /enroll/draft | 2 | 2 | 无 | 13.8s |
| EP-08 提交草稿 | POST | /enroll/submitDraft | 2 | 2 | 无 | 11.4s |
| EP-09 撤回申请 | POST | /enroll/withdraw | 2 | 2 | 无 | 13.2s |
| EP-10 待审批列表 | GET | /enroll/pending | 2 | 2 | 无 | 16.2s |
| EP-11 审批通过 | POST | /enroll/approve | 2 | 2 | 无 | 16.3s |
| EP-12 审批驳回 | POST | /enroll/reject | 2 | 2 | 无 | 17.5s |
| EP-13 读取业务规则配置 | GET | /enroll/admin/config | 2 | 1 | role_not_allowed×1；status_out_of_contract×1 | 10.4s |
| EP-14 保存业务规则配置 | POST | /enroll/admin/config | 2 | 1 | citations_empty×1 | 18.0s |
| EP-15 集成对账汇总 | GET | /integration/api/outbox | 2 | 1 | role_not_allowed×1；status_out_of_contract×1 | 11.7s |

## 合法样例

- **EP-01 [EP-01] 密码错误锁定测试**：`POST /login`，role=anonymous，expectedStatus=429，引用 API-27。断言：连续5次密码错误，返回状态码429；用户被锁定，无法登录
- **EP-02 [EP-02] 正常路径：学生查看已选课程与成绩单**：`GET /sc/myCourses`，role=student，expectedStatus=200，引用 API-06。断言：课程数量为4门；加权均分为3.5；GPA为3.6；年级排名为第10名
- **EP-03 [EP-03] 正常选课**：`POST /sc/enroll`，role=student，expectedStatus=200，引用 API-08。断言：选课成功，返回状态码200；课程ID正确；课程状态为已选
- **EP-03 [EP-03] 选课时间冲突**：`POST /sc/enroll`，role=student，expectedStatus=409，引用 API-20。断言：选课失败，返回状态码409；提示时间冲突；课程状态未改变
- **EP-04 [EP-04] 退已有成绩的课程**：`POST /sc/drop`，role=student，expectedStatus=500，引用 API-10。断言：退课失败；返回状态码500；提示已有成绩不可退
- **EP-05 [EP-05] 正常路径：学生查询自己的选课申请列表**：`GET /enroll/api/my`，role=student，expectedStatus=200，引用 API-29。断言：返回的申请单列表包含 DRAFT/PENDING/APPROVED/REJECTED/WITHDRAWN 状态
- **EP-05 [EP-05] 高风险异常：学生尝试查询非本人选课申请列表**：`GET /enroll/api/my`，role=student，expectedStatus=200，引用 API-29。断言：查询结果中不包含 sid=999 的申请单数据
- **EP-06 [EP-06] 正常提交选课申请**：`POST /enroll/apply`，role=student，expectedStatus=200，引用 API-30。断言：返回状态码 200；申请状态为 PENDING；申请理由正确输出
- **EP-06 [EP-06] 重复提交选课申请**：`POST /enroll/apply`，role=student，expectedStatus=409，引用 API-30。断言：返回状态码 409；提示已有在途申请；申请状态未改变
- **EP-07 [EP-07] 正常路径：保存申请草稿**：`POST /enroll/draft`，role=student，expectedStatus=200，引用 API-16。断言：响应状态码为200；返回状态为DRAFT；申请ID正确生成
- **EP-07 [EP-07] 高风险异常：重复提交申请**：`POST /enroll/draft`，role=student，expectedStatus=409，引用 API-15。断言：响应状态码为409；返回业务冲突信息；申请ID未重复生成
- **EP-08 [EP-08] 学生提交本人草稿成功**：`POST /enroll/submitDraft`，role=student，expectedStatus=200，引用 API-16。断言：提交成功，状态码200；状态由DRAFT变为PENDING
- **EP-08 [EP-08] 学生尝试提交非本人草稿失败**：`POST /enroll/submitDraft`，role=student，expectedStatus=409，引用 API-19。断言：提交失败，状态码409；返回错误信息：越权操作
- **EP-09 [EP-09] 正常路径：学生撤回本人DRAFT状态申请**：`POST /enroll/withdraw`，role=student，expectedStatus=200，引用 API-16。断言：撤回成功，状态变为WITHDRAWN；返回状态码200
- **EP-09 [EP-09] 高风险异常：学生尝试撤回本人PENDING状态申请**：`POST /enroll/withdraw`，role=student，expectedStatus=409，引用 API-15。断言：撤回失败，返回状态码409；状态未改变
- **EP-10 [EP-10] 教师访问待审批列表**：`GET /enroll/pending`，role=teacher，expectedStatus=200，引用 API-19。断言：返回列表包含教师任课课程的申请；状态码为 200；未返回非任课课程的申请
- **EP-10 [EP-10] 管理员访问待审批列表**：`GET /enroll/pending`，role=admin，expectedStatus=200，引用 API-28。断言：返回列表包含所有课程的申请；状态码为 200；未返回权限限制信息
- **EP-11 [EP-11] 任课教师审批通过选课申请**：`POST /enroll/approve`，role=teacher，expectedStatus=200，引用 API-14。断言：返回状态码200；审批状态为APPROVED；自动落选课；写审批日志；发送outbox事件
- **EP-11 [EP-11] 非任课教师尝试审批选课申请**：`POST /enroll/approve`，role=teacher，expectedStatus=403，引用 API-19。断言：返回状态码403；未执行审批操作；无权限审批
- **EP-12 [EP-12] 教师正常驳回申请**：`POST /enroll/reject`，role=teacher，expectedStatus=200，引用 API-17。断言：返回状态码200；申请状态更新为REJECTED；未落选课；已写入审批日志；已写入outbox事件
- **EP-12 [EP-12] 管理员越权驳回申请**：`POST /enroll/reject`，role=admin，expectedStatus=403，引用 API-17。断言：返回状态码403；未修改申请状态；未落选课；未写入审批日志；未写入outbox事件
- **EP-13 [EP-13] 管理员正常读取业务规则配置**：`GET /enroll/admin/config`，role=admin，expectedStatus=200，引用 API-22。断言：返回的业务规则配置包含冲突校验开关、时间窗起止、门数上限、是否审批
- **EP-14 [EP-14] 高风险异常：管理员尝试保存非法配置**：`POST /enroll/admin/config`，role=admin，expectedStatus=400，引用 API-21,API-28。断言：返回状态码 400；返回的配置保持原值；非法配置未被保存
- **EP-15 [EP-15] 管理员正常访问对账汇总**：`GET /integration/api/outbox`，role=admin，expectedStatus=200，引用 API-23。断言：返回状态码 200；返回数据包含 PENDING、SENT、DEAD 计数；返回数据包含 outbox 列表

## 被校验器拦截的用例（节选，全部记录在 generated.jsonl）

- [EP-01] reasons=citations_empty，title=正常登录
- [EP-02] reasons=role_not_allowed,status_out_of_contract，title=高风险异常：非学生角色访问选课与成绩单
- [EP-04] reasons=citations_empty，title=正常退课
- [EP-13] reasons=role_not_allowed,status_out_of_contract，title=非管理员访问业务规则配置被拦截
- [EP-14] reasons=citations_empty，title=正常路径：管理员保存有效业务规则配置
- [EP-15] reasons=role_not_allowed,status_out_of_contract，title=非管理员访问对账汇总

> 说明：生成结果只是草案，合法项仍需人工补充前置数据与断言后并入 tests/api；本工具不自动修改现有测试。
