# CourseHub 测试计划

> 注：本文件为 2026-12-17 的测试计划基线（32 / 13 / 9）。2026-12-18 新增审批流、客户化配置、outbox 与安全用例、2026-12-22 新增容量并发用例后，当前口径为 **JUnit 76 + 接口 34 + UI 9 = 119 条**（全量通过），另有安全基线扫描 17 项；设计依据与三块测试点追溯见 [test-design.md](test-design.md)。

## 1. 测试目标与范围

CourseHub（教务选课与成绩管理系统）核心风险集中在三块：

1. **认证与权限**：Shiro 登录、验证码、连续失败锁定、菜单级权限、学生/教师数据隔离；
2. **选课业务**：重复选课、时间冲突、已出成绩不可退、并发提交下的数据一致性；
3. **成绩与统计**：教师批量录入的任课校验与 0-100 分数校验、GPA/排名、分页筛选、操作/访问日志。

范围：CourseHub 单体应用（Spring Boot 3.2 + MyBatis + MySQL + Thymeleaf），不含外部系统。

## 2. 测试分层与策略

| 层级 | 工具 | 数量 | 关注点 | 运行方式 |
|---|---|---|---|---|
| 单元测试 | JUnit 5 | 76 条 | 工具类、权限过滤器、账号改密、选课冲突算法、选课人数统计 | `mvn -o test`，不依赖 MySQL |
| 接口自动化 | pytest + requests | 34 条 | HTTP 状态、JSON 业务码、Session 权限、选课/退课、并发、输入校验 | `pytest tests/api`，依赖运行中的 8081 实例 |
| UI 自动化 | Playwright + pytest | 9 条 | 登录校验、选课/冲突/退课交互、越权页面、教师搜索、改密校验、日志页 | `pytest tests/ui`，默认无头，失败截图 |

测试数据：种子数据库 `sql/course_sys.sql`；学生 `20240001` 基线 4 门有成绩课程；测试用无成绩课程 cid 9（周五 1-2 节）与 cid 15（同为周五 1-2 节，用于冲突场景）。

## 3. 环境与入口

- 独立测试实例：8081 端口，启动参数 `--coursehub.captcha.enabled=false`（`CAPTCHA_ENABLED=false`）；默认配置仍开启验证码。
- 不在 8080 日常实例上直接跑选课/UI 测试，避免写入测试数据。
- 接口与 UI 用例在执行前后清理 cid 9/15，保证幂等可重复。

## 4. 准入与退出准则

- 准入：MySQL 种子库可连、8081 `/login` 返回 200、测试依赖已安装。
- 退出：
  - `mvn -o test` 全绿（32/32）；
  - `pytest tests/api` 全绿（13/13，含 2 条并发用例）；
  - `pytest tests/ui` 全绿（9/9）；
  - 测试结束后学生选课恢复 4 门基线，无脏数据。

## 5. 风险与后续

- 验证码测试开关默认关闭仅用于测试环境，不能在生产误开为 false。
- `LoginAttempt` 锁定状态保存在进程内存，重启清零（当前单机范围可接受）。
- UI 用例依赖系统 Edge（Windows）或 Chromium（Linux/CI）；失败截图落在 `tests/ui/test-results/`。
- 后续可补：Excel 导入导出接口用例、候补队列/抢课限流。课程容量与防超卖已补（[capacity-and-oversell.md](capacity-and-oversell.md)，10 抢 3 接口并发用例）；性能压测已于 2026-12-22 补本地 HTTP 基线并做完一轮访问日志优化（[load-test-report.md](load-test-report.md)）。
