# CourseHub 本地 HTTP 压测报告

日期：2026-12-22　脚本：[`tests/load/http_loadtest.py`](../../tests/load/http_loadtest.py)　原始数据：[`tests/load/result_20261222.json`](../../tests/load/result_20261222.json)

## 结论

- **50 / 100 / 200 并发共发 14,726 个请求，成功 14,726，失败 0。**
- 单用户基线 P50 只有 **11–15ms**；并发上来后吞吐封在 **170–210 QPS**，并发从 50 加到 200，QPS 基本不涨，P95 近似线性涨到 **1.9–2.1s**。说明请求在某个串行点排队，不是业务查不动。
- 定位到的瓶颈：`AccessLogFilter` 每个请求结束后同步写访问日志到 `t_access_log`；`log4j.properties` 把该 logger 绑到 `Log4jDbAppender`，而它**每次请求新建一条 JDBC 连接、单条 INSERT**，Log4j 1.2.17 的 `AppenderSkeleton.doAppend` 又带同步锁。所有请求在这把锁上串行，吞吐上不去。
- 本轮只测不修，没有改业务代码。后续把访问日志改成复用 Druid 连接池 + 异步/批量落库，或先异步写队列，再复跑本脚本对比。

## 环境与口径

| 项目 | 值 |
|---|---|
| 机器 | AMD Ryzen 7 4800H（8 核 16 线程）/ 15.4GB 内存 / Windows 11 |
| 服务端 | JDK 21.0.8，内嵌 Tomcat 10.1.16，`target/kcsj-0.0.1-SNAPSHOT.jar`，监听 8081 |
| 测试实例开关 | `CAPTCHA_ENABLED=false`、`OUTBOX_ENABLED=false`，使用本机 MySQL `course_sys` |
| 压测端 | 同一台机器上的 Python 3.13，纯标准库；200 个虚拟用户各有独立 `JSESSIONID` |
| 载荷 | 每档并发持续 8s，闭环发请求；每场景先做 20 次单用户基线，再测 50 / 100 / 200 并发 |

压测接口：

| 场景 | 请求 | 说明 |
|---|---|---|
| `course_list` | `GET /course/list?pageNum=1&pageSize=8` | 课程分页列表，走查询 + Thymeleaf 渲染 |
| `my_courses` | `GET /sc/myCourses` | 我的选课页，查已选和未选课程 |
| `enroll` | `POST /sc/enroll?cid=99999` | 选课写路径，走 `@Transactional` + 学生行锁；课程不存在，在插库前返回，不污染数据。返回业务码 `500 课程不存在` 按预期成功计 |

## 结果

单用户基线（20 次顺序请求）：

| 场景 | P50 | P95 | 平均 |
|---|---:|---:|---:|
| `course_list` | 15.4ms | 19.6ms | 15.7ms |
| `my_courses` | 11.9ms | 15.3ms | 13.0ms |
| `enroll` | 11.2ms | 13.0ms | 11.1ms |

并发结果（每档 8s，0 失败，错误率均为 0%）：

| 场景 | 并发 | 请求数 | QPS | P50 | P95 | P99 |
|---|---:|---:|---:|---:|---:|---:|
| `course_list` | 50 | 1396 | 169.5 | 289.9ms | 544.3ms | 617.3ms |
| `course_list` | 100 | 1457 | 171.9 | 542.7ms | 1081.5ms | 1175.4ms |
| `course_list` | 200 | 1582 | 175.1 | 1083.0ms | 2068.5ms | 2206.1ms |
| `my_courses` | 50 | 1587 | 191.8 | 253.8ms | 488.1ms | 550.7ms |
| `my_courses` | 100 | 1693 | 200.3 | 477.3ms | 942.8ms | 1005.8ms |
| `my_courses` | 200 | 1796 | 201.9 | 931.9ms | 1883.1ms | 2003.1ms |
| `enroll` | 50 | 1737 | 210.9 | 230.4ms | 437.1ms | 471.3ms |
| `enroll` | 100 | 1720 | 202.7 | 474.7ms | 918.5ms | 973.3ms |
| `enroll` | 200 | 1758 | 197.4 | 949.0ms | 1889.3ms | 1986.4ms |

## 瓶颈判断与边界

1. **曲线特征**：三个场景 QPS 都卡在 170–210；并发翻 4 倍，QPS 几乎不变，P50 从约 0.23–0.29s 涨到约 0.95–1.08s。按 Little 定律，200 并发 / 200 QPS ≈ 1s 平均耗时，与实测吻合，属于典型排队。
2. **代码对应**：`AccessLogFilter.doFilter` 在 `chain.doFilter` 返回后调用 `LOG.info("access|...")`；`src/main/resources/log4j.properties` 把 `AccessLogFilter` 绑到 `ACCESS_DB`，`Log4jDbAppender.append` 每次请求 `DriverManager.getConnection(...)` 新建连接并插入 `t_access_log`。请求线程要等这条日志落库后才返回，且 Log4j 1.2.17 `AppenderSkeleton.doAppend` 是同步方法，所有请求在这里排队。
3. **不是选课行锁单独导致**：行锁只影响同一学生的 `enroll`，但两个只读接口也卡在同样的 QPS 上限，说明共享的访问日志串行点才是主因；`enroll` 另有同学生行锁，200 并发时 QPS 比 50 并发略降（210.9 → 197.4）。
4. **限制**：压测端和服务端在同一台电脑上，抢 CPU/磁盘；每档只跑一次 8s，没有做 GC、线程 dump、MySQL 监控；`enroll` 用不存在的课程，未验证真实抢课/容量超卖。数字只能当本地优化前后的基线，不能当生产容量承诺。

复跑命令（先启动 8081 测试实例）：

```bash
python tests/load/http_loadtest.py --base-url http://127.0.0.1:8081 \
  --levels 50,100,200 --duration 8 --json-out tests/load/result_20261222.json
```

如果连续跑得太快遇到 `WinError 10048`，是 Windows 临时端口还在 TIME_WAIT，等半分钟再跑即可。