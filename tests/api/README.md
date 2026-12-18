# CourseHub 接口自动化测试（pytest + requests）

13 条 HTTP 接口用例，与 JUnit 单测（32 条）、Playwright UI 测试（9 条）组成三层测试。

## 覆盖范围

- 认证：未登录访问被重定向、错误账号登录拒绝、学生登录态
- 权限：学生访问管理页 403、学生调用教师批量录入接口 403、教师仅能操作本人任教课程
- 选课业务：选课成功、时间冲突 409、退课恢复、重复选课幂等、不存在的课程、已有成绩不可退
- 并发：5 线程并发选同一门课只成功 1 次；2 线程并发选时间冲突的两门课只成功 1 门
- 查询：我的选课、成绩单 GPA/排名页、教师成绩列表按姓名筛选
- 输入校验：批量录入分数越界/格式错误跳过，不污染数据库

## 运行

```powershell
# 测试实例使用 8081 并关闭验证码（不要用 8080 日常实例）
$env:CAPTCHA_ENABLED = "false"
mvn spring-boot:run "-Dspring-boot.run.arguments=--server.port=8081"

# 安装依赖（可复用 tests/ui 的 venv）
D:\trae_envs\coursehub-ui\Scripts\pip install -r tests/api/requirements.txt
$env:COURSEHUB_BASE_URL = "http://127.0.0.1:8081"
D:\trae_envs\coursehub-ui\Scripts\python -m pytest tests/api -v
```

## 数据清理与隔离

- 测试使用学生 `20240001 / 123456`，依赖种子基线：已选 4 门有成绩课程（cid 1/5/6/7）。
- 每个用例前后都会调用 `/sc/drop?cid=9`、`/sc/drop?cid=15` 清理无成绩测试选课，保证可重复执行。
- 教师用例使用 `T2024001 / 123456`，批量录入越界数据会被跳过，不修改真实成绩。
