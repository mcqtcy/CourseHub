# 接口说明 · 认证、选课与成绩

- Base URL：本地 `http://127.0.0.1:8080`（测试实例 8081）
- 会话：登录成功后由 Shiro 维护 Cookie（`JSESSIONID`），后续请求带同一 Cookie
- 返回：页面接口返回 HTML（Thymeleaf）；交互接口返回 JSON，HTTP 状态通常为 200，业务结果看 `code`

## 1. 登录

`POST /login`（`application/x-www-form-urlencoded`）

| 参数 | 说明 |
|---|---|
| username | 学号 / 教工号 / admin |
| password | 密码（初始 123456） |
| captcha | 图形验证码（测试实例关闭校验时可传任意 4 位，如 0000） |

成功：
```json
{"code":200,"msg":"登录成功","redirect":"/home"}
```
失败示例：
```json
{"code":500,"msg":"学号/教工号或密码错误（剩余4次机会）"}
```
说明：连续失败 5 次锁定 10 分钟，返回 `code=429`。

## 2. 未登录与权限

- 未登录访问受保护页面：302 重定向到 `/login`。
- 已登录但无菜单权限：由 `MenuAuthorizationFilter` 返回 **HTTP 403**，页面显示“403 没有权限”。
- 学生可读取 `/sc/list`（只读），但 `/student/list`、`/teacher/list`、`/sc/add`、`/log/operationList`、`/sc/batchInput` 等返回 403。
- 教师数据隔离：仅能查询/导出/批量录入本人任教课程（`tid = user.refId`）。

## 3. 学生选课 / 退课

### 选课 `POST /sc/enroll?cid={cid}`

| 场景 | HTTP | 响应 |
|---|---|---|
| 成功 | 200 | `{"code":200,"msg":"选课成功"}` |
| 时间冲突（同星期且节次区间重叠，含相接边界） | 200 | `{"code":409,"msg":"选课时间冲突：与已选课程《...》上课时间重叠"}` |
| 已选过 / 课程不存在 | 200 | `{"code":500,"msg":"选课失败：课程不存在或已选过该课程"}` |
| 非学生 / 未绑定学生 | 200 | `{"code":403,"msg":"当前账号未绑定学生信息，无法选课"}` |

一致性保证：
- `@Transactional` 包裹选课；先 `select sid from t_student where sid=? for update` 锁定学生行，同一学生的选课/退课串行执行；
- 已选集合与冲突检查在同一事务内完成；
- `t_sc` 联合主键 `(sid, cid)` 防重复，并发重复提交捕获 `DuplicateKeyException` 转为业务失败 JSON。

### 退课 `POST /sc/drop?cid={cid}`

| 场景 | 响应 |
|---|---|
| 成功（无成绩） | `{"code":200,"msg":"退课成功"}` |
| 未选或已有成绩 | `{"code":500,"msg":"退课失败：未选该课程或已有成绩不可退"}` |

### 我的选课 `GET /sc/myCourses`、成绩单 `GET /sc/report`

- 返回 HTML 页面；`/sc/report` 计算按学分加权 GPA、加权均分、已修学分与年级排名。

## 4. 教师批量录入成绩

`POST /sc/batchInput`（教师/管理员）

| 参数 | 说明 |
|---|---|
| cid | 课程编号（教师只能操作本人任教课程） |
| lines | 多行文本，每行 `学号,分数`，支持中文逗号/空白分隔 |

- 分数需在 0–100，越界或格式错误计入 `errors` 并跳过；
- 不存在记录则新增，存在则更新；
- 返回示例：
```json
{"code":200,"msg":"批量录入完成：新增0条，更新0条，跳过2条","added":0,"updated":0,"errors":["分数越界(0-100)：1,120","格式错误：bad-line"]}
```
- 越权录入非本人课程：`{"code":403,"msg":"越权拦截：只能录入本人所教课程的成绩"}`

## 5. 测试与验证

- 接口自动化：`tests/api/`（38 条：test_api_coursehub 13 + test_enroll_approval_api 10 + test_security_api 14 + test_capacity_api 1）
- UI 自动化：`tests/ui/test_ui_coursehub.py`（9 条）
- 单元测试：`src/test/java`（78 条，15 个测试类）
