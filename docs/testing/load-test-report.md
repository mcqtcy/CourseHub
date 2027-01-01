# CourseHub 本地 HTTP 压测与访问日志优化报告

日期：2026-12-22（初测 + 同晚优化复测）；2027-01-01（索引与 SQL 优化后复测）　脚本：[`http_loadtest.py`](../../tests/load/http_loadtest.py)
原始数据：[优化前 JSON](../../tests/load/result_20261222.json) ｜ [优化后 JSON](../../tests/load/result_20261222_after.json)

## 结论

- 初测 50 / 100 / 200 并发：三个接口的 QPS 都卡在 **170–210**，200 并发 P95 约 **1.9–2.1s**，共 14,726 请求 0 失败。
- 定位到瓶颈：`AccessLogFilter` 每个请求结束后同步写访问日志，`Log4jDbAppender` **每次请求新建 JDBC 连接 + 单条 INSERT**，再加 Log4j 1.2.17 `AppenderSkeleton.doAppend` 的同步锁，所有请求在访问日志处串行。
- 改造：把 `Log4jDbAppender` 改成**有界队列 + 单后台线程 + 单连接批量写**（每批 100 条 / 200ms flush，队列上限 20000，满了丢弃并计数）；请求线程只入队，不再等数据库。
- 复测：9 档共 **62,556 请求、0 失败**。200 并发下：

| 场景 | QPS 优化前 → 优化后 | P95 优化前 → 优化后 |
|---|---:|---:|
| `course_list` | 175.1 → **564.2**（3.2×） | 2068.5 → **766.3ms**（-63%） |
| `my_courses` | 201.9 → **1008.6**（5.0×） | 1883.1 → **381.0ms**（-80%） |
| `enroll` | 197.4 → **911.0**（4.6×） | 1889.3 → **426.6ms**（-77%） |

- 复测后新瓶颈在 `course_list`（约 560 QPS 封顶，另两个约 900–1200 QPS），更像是整页 Thymeleaf 渲染 / 同机抢 CPU 的上限；本轮没有再优化页面渲染（该瓶颈已在 2026-12-23 的 SQL 一次带出 + 索引优化后解除，见文末 2027-01-01 复测）。
- 改动后 JUnit 76 条、接口 34 条全过（2026-12-22 当时口径；现行 78 / 38），管理员访问日志页面能正常查到新日志。

## 环境与口径

| 项目 | 值 |
|---|---|
| 机器 | AMD Ryzen 7 4800H（8C16T）/ 15.4GB 内存 / Windows 11 |
| 服务端 | JDK 21.0.8，内嵌 Tomcat 10.1.16，8081 端口，`target/kcsj-0.0.1-SNAPSHOT.jar` |
| 测试实例开关 | `CAPTCHA_ENABLED=false`、`OUTBOX_ENABLED=false`，本机 MySQL `course_sys`；2027-01-01 起新增的选课限流（默认开）复跑时用 `ENROLL_RATE_LIMIT_ENABLED=false` 关闭 |
| 压测端 | 同一台机器 Python 3.14 纯标准库；200 个虚拟用户各自独立 `JSESSIONID` |
| 载荷 | 每档并发持续 8s 闭环；每场景先 20 次单用户基线；两轮使用同一脚本与同一台机器 |

压测接口：

| 场景 | 请求 | 说明 |
|---|---|---|
| `course_list` | `GET /course/list?pageNum=1&pageSize=8` | 课程分页列表 + Thymeleaf 渲染 |
| `my_courses` | `GET /sc/myCourses` | 我的选课页，查已选和未选课程 + 容量 |
| `enroll` | `POST /sc/enroll?cid=99999` | 选课写事务，锁学生行 + 课程行；课程不存在提前返回，不写选课数据。业务码 `500 课程不存在` 计为预期成功 |

## 优化前（2026-12-22 初测）

单用户 P50：`course_list` 15.4ms、`my_courses` 11.9ms、`enroll` 11.2ms。

| 场景 | 并发 | 请求数 | QPS | P50 | P95 | P99 |
|---|---:|---:|---:|---:|---:|---:|
| `course_list` | 50 | 1396 | 169.5 | 289.9 | 544.3 | 617.3 |
| `course_list` | 100 | 1457 | 171.9 | 542.7 | 1081.5 | 1175.4 |
| `course_list` | 200 | 1582 | 175.1 | 1083.0 | 2068.5 | 2206.1 |
| `my_courses` | 50 | 1587 | 191.8 | 253.8 | 488.1 | 550.7 |
| `my_courses` | 100 | 1693 | 200.3 | 477.3 | 942.8 | 1005.8 |
| `my_courses` | 200 | 1796 | 201.9 | 931.9 | 1883.1 | 2003.1 |
| `enroll` | 50 | 1737 | 210.9 | 230.4 | 437.1 | 471.3 |
| `enroll` | 100 | 1720 | 202.7 | 474.7 | 918.5 | 973.3 |
| `enroll` | 200 | 1758 | 197.4 | 949.0 | 1889.3 | 1986.4 |

特征：并发 50→200，QPS 几乎不变，P50/P95 与并发数近似成正比（200 并发 / 200 QPS ≈ 1s 平均耗时），是典型的串行排队。代码对应 `AccessLogFilter.doFilter` 请求后 `LOG.info(...)` → `Log4jDbAppender.append` 每个请求 `DriverManager.getConnection` + INSERT，且 `AppenderSkeleton.doAppend` 是 `synchronized`；三个接口走同一条访问日志链路，所以一起卡在同一个上限。

## 优化后（2026-12-22 复测）

单用户 P50：`course_list` 16.5ms、`my_courses` 12.4ms、`enroll` 8.6ms。

| 场景 | 并发 | 请求数 | QPS | P50 | P95 | P99 |
|---|---:|---:|---:|---:|---:|---:|
| `course_list` | 50 | 4065 | 501.5 | 92.2ms | 185.4ms | 245.3ms |
| `course_list` | 100 | 4508 | 552.2 | 161.4ms | 345.8ms | 460.0ms |
| `course_list` | 200 | 4620 | 564.2 | 304.1ms | 766.3ms | 1076.4ms |
| `my_courses` | 50 | 9723 | 1209.3 | 39.9ms | 64.9ms | 83.6ms |
| `my_courses` | 100 | 9121 | 1130.8 | 81.0ms | 157.5ms | 205.6ms |
| `my_courses` | 200 | 8235 | 1008.6 | 176.9ms | 381.0ms | 496.0ms |
| `enroll` | 50 | 7022 | 872.6 | 53.3ms | 94.9ms | 119.9ms |
| `enroll` | 100 | 7838 | 970.5 | 93.7ms | 190.0ms | 246.6ms |
| `enroll` | 200 | 7424 | 911.0 | 198.1ms | 426.6ms | 559.5ms |

同上 8s 档位，总请求量从 14,726 提到 62,556；`my_courses` 在 200 并发下 QPS 提升 5 倍、P95 降至原来的 1/5。`course_list` 增幅最小，且 100→200 并发 QPS 基本停住，成为新的相对瓶颈（整页表格渲染 + 同机压测端争 CPU）。`enroll` 在 200 并发下比 100 略降，是同课程行锁 + 同学生行锁在大并发下的排队，属预期权衡。

## 实现与取舍

- `Log4jDbAppender`：`append()` 解析 `access|user|uri|method|ip` 后 `offer` 进 `ArrayBlockingQueue`；后台线程 `coursehub-access-log-writer` 每 200ms 或凑够 100 条用一条 JDBC 连接 `addBatch/executeBatch + commit`。数据库异常时关闭连接、下一批重连，不阻塞业务线程。
- 队列上限 20000，满了丢弃并 `dropped` 计数，避免日志把内存撑爆；`close()` 时打断后台线程并把剩余队列刷完。代价是进程异常退出时尾部日志可能丢一小段，访问日志是可接受取舍，操作日志 AOP 没动。
- 没有改 `AccessLogFilter` 的日志格式，也没有把日志塞进业务事务，原有 `/log/accessList` 与导出功能不变。

## 边界与限制

1. 压测端和服务端在同一台电脑，抢 CPU/磁盘；每档只跑一次 8s，没有做 GC、线程 dump、MySQL 监控，数字只作本机前后对比，不是生产容量承诺。
2. `enroll` 用不存在的课件走真实事务前半段，不写选课记录；真实抢课与超卖由单独的容量并发测试覆盖（见 [capacity-and-oversell.md](capacity-and-oversell.md)）。
3. 复测时 `course_list` 接近 560 QPS 封顶，本轮没有继续对模板渲染/分页查询做优化；如果还要往上提，下一步是页面片段缓存或减少列表页查询次数，而不是继续动访问日志。
4. 连续跑太快可能遇到 Windows `WinError 10048`（临时端口 TIME_WAIT），脚本已加登录重试，仍失败就等 30 秒再跑。

复跑命令（先启动 8081 测试实例）：

```bash
python tests/load/http_loadtest.py --base-url http://127.0.0.1:8081 \
  --levels 50,100,200 --duration 8 --json-out tests/load/result_20261222_after.json
```

## 索引与 SQL 优化后复测（2027-01-01）

背景：2026-12-23 把 `course_list` 的已选人数统计收进 SQL 一次带出、教师列表走 SQL 分页，并补了 `t_sc(cid)`、`t_course(tid)`、`t_log(create_time)`、`t_access_log(create_time)` 索引；此前只做过单请求感受，没有复跑压测。本次用同一脚本、同一台机器、同一实例参数（8081，`CAPTCHA_ENABLED=false`、`OUTBOX_ENABLED=false`、`ENROLL_RATE_LIMIT_ENABLED=false`，重新 `mvn package` 的 jar）补跑，命令：

```bash
python tests/load/http_loadtest.py --base-url http://127.0.0.1:8081 \
  --levels 50,100,200 --duration 8 --json-out tests/load/result_20270101_warm.json
```

共跑两轮：首轮是重新打包、新起 JVM 后直接压（冷启动，原始数据 [result_20270101.json](../../tests/load/result_20270101.json)）；隔 30 秒后第二轮（JVM 已预热，原始数据 [result_20270101_warm.json](../../tests/load/result_20270101_warm.json)），与 12-22 对比采用暖机轮。

### 暖机第二轮（2027-01-01，同口径）

单用户 P50：`course_list` 6.3ms、`my_courses` 5.7ms、`enroll` 4.3ms。

| 场景 | 并发 | 请求数 | QPS | P50 | P95 | P99 |
|---|---:|---:|---:|---:|---:|---:|
| `course_list` | 50 | 7422 | 921.5 | 50.2ms | 97.5ms | 131.5ms |
| `course_list` | 100 | 8330 | 1026.5 | 86.7ms | 185.5ms | 238.2ms |
| `course_list` | 200 | 7248 | 888.9 | 188.1ms | 500.0ms | 674.0ms |
| `my_courses` | 50 | 9532 | 1185.3 | 40.0ms | 68.9ms | 95.0ms |
| `my_courses` | 100 | 8883 | 1099.4 | 84.0ms | 158.2ms | 203.6ms |
| `my_courses` | 200 | 7697 | 940.3 | 192.2ms | 416.4ms | 541.1ms |
| `enroll` | 50 | 7863 | 976.9 | 48.4ms | 83.5ms | 102.3ms |
| `enroll` | 100 | 8248 | 1022.1 | 89.3ms | 180.2ms | 233.6ms |
| `enroll` | 200 | 7839 | 961.8 | 186.6ms | 403.5ms | 534.4ms |

9 档共 73,062 请求、0 失败。

### 与 2026-12-22 优化后的同并发对比

| 场景 | 并发 | QPS 12-22 → 01-01 | P95 12-22 → 01-01 |
|---|---:|---:|---:|
| `course_list` | 50 | 501.5 → 921.5（1.84×） | 185.4 → 97.5ms（−47%） |
| `course_list` | 100 | 552.2 → 1026.5（1.86×） | 345.8 → 185.5ms（−46%） |
| `course_list` | 200 | 564.2 → 888.9（1.58×） | 766.3 → 500.0ms（−35%） |
| `my_courses` | 200 | 1008.6 → 940.3（−7%） | 381.0 → 416.4ms（+9%） |
| `enroll` | 200 | 911.0 → 961.8（+6%） | 426.6 → 403.5ms（−5%） |

结论：

- `course_list` 三档并发 QPS 提升 1.6–1.9 倍、P95 降 35–47%，12-22 报告里「新瓶颈在 `course_list` 整页渲染 + 逐个统计人数」的定位已被 SQL 一次带出 + 索引解除；200 并发下三个场景回到同一量级（889–962 QPS），瓶颈转到同机压测端与服务端争 CPU。
- `my_courses` 与 `enroll` 本轮没有相关代码改动，200 并发 QPS 波动在 ±10% 内，属于本机噪声；两者未退化，也说明对比口径可信。
- 冷启动首轮（新 JVM 直接压，见 `result_20270101.json`）：9 档 49,025 请求 0 失败；200 并发下 `course_list` 388.1 QPS / P95 1196ms、`my_courses` 754.8 QPS / P95 528.3ms、`enroll` 765.9 QPS / P95 516.9ms；单用户 P50 是暖机轮的 3–4 倍（27.5ms vs 6.3ms），只作冷启动参考，不作为退化结论。对比数字应同口径使用（都取暖机轮，或都看冷启动）。