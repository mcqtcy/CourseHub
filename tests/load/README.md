# CourseHub HTTP 压测

`http_loadtest.py` 只用 Python 标准库，对 8081 测试实例做本地闭环压测，不写业务数据。

## 前置

1. 启动 8081 测试实例（不要压 8080 日常实例）：

```bash
set CAPTCHA_ENABLED=false
set OUTBOX_ENABLED=false
java -jar target/kcsj-0.0.1-SNAPSHOT.jar --server.port=8081
```

2. 确认测试账号 `20240001 / 123456`、学生 sid=1 的种子选课（cid 1/5/6/7）还在。

## 运行

```bash
python tests/load/http_loadtest.py --base-url http://127.0.0.1:8081 \
  --levels 50,100,200 --duration 8 --json-out tests/load/result_20261222.json
```

参数：

- `--levels`：并发档位，默认 `50,100,200`，按最大档位提前登录同样数量的独立会话。
- `--duration`：每档持续时间（秒），默认 `8`。
- `--scenarios`：逗号分隔，可选 `course_list,my_courses,enroll`，默认全跑。
- `--baseline-count`：每场景单用户顺序基线请求数，默认 `20`。

## 压什么

| 场景 | 请求 | 是否写库 |
|---|---|---|
| `course_list` | `GET /course/list?pageNum=1&pageSize=8` | 不写业务数据，只由访问日志过滤器写 `t_access_log` |
| `my_courses` | `GET /sc/myCourses` | 同上 |
| `enroll` | `POST /sc/enroll?cid=99999` | 同事务锁 + 查课程，课程不存在提前返回，不插选课记录 |

判定成功：HTTP 200，页面响应包含预期关键字；`enroll` 要求 JSON 业务码 `500` 且文案含「课程不存在」。其余都记失败，错误原因会打印并写进 JSON。

## 注意

- 压测端和服务端在同一台机器上会互相抢 CPU/磁盘，结果只作本机前后对比，不代表生产容量。
- 连续跑太快可能遇到 `WinError 10048`（Windows 临时端口还在 TIME_WAIT），等 30 秒再跑。
- 当前压测没有覆盖真实选课落库、容量/超卖；这些需要独立测试账号与清理机制。
- 实测结果与瓶颈分析见 [docs/testing/load-test-report.md](../../docs/testing/load-test-report.md)。