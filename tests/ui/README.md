# CourseHub UI 自动化测试（Playwright + pytest）

9 条端到端用例覆盖登录校验、学生选课/冲突/退课、成绩单、权限隔离、教师成绩搜索、修改密码校验、管理员日志。

## 为什么用测试实例

登录页有图形验证码。测试实例用 `CAPTCHA_ENABLED=false` 关闭验证码校验，并用 `ENROLL_RATE_LIMIT_ENABLED=false` 关闭选课限流（一条用例里同一学生连续选课/退课可能超过默认 10 秒 5 次的上限）；`application.yml` 默认仍为开启，日常运行不受影响。不要直接用 8080 正式实例跑。

## 启动测试实例（8081 端口，不打断日常 8080）

```powershell
# 在 CourseHub 目录
$env:CAPTCHA_ENABLED = "false"
$env:ENROLL_RATE_LIMIT_ENABLED = "false"
mvn spring-boot:run "-Dspring-boot.run.arguments=--server.port=8081"
```

## 安装依赖并运行

```powershell
python -m venv .venv
.\.venv\Scripts\pip install -r tests/ui/requirements.txt
# 默认复用系统 Edge（Windows 自带），无需 playwright install chromium；
# 如要用 Chrome：$env:PLAYWRIGHT_CHANNEL="chrome"；装 Chromium 则设 PLAYWRIGHT_CHANNEL=""

$env:COURSEHUB_BASE_URL = "http://127.0.0.1:8081"
.\.venv\Scripts\python -m pytest tests/ui -v
```

- 失败用例会把整页截图写到 `tests/ui/test-results/`。
- 选课用例会在结束时自动退课清理数据；如果中断，`finally` 也会调用 `/sc/drop?cid=9` 兜底。
- 默认无头运行；设置 `HEADED=1` 可看见浏览器窗口。
