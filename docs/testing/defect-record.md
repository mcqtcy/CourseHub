# 缺陷记录 · D-2026-1217-01 选课时间冲突校验失效

## 基本信息

| 字段 | 内容 |
|---|---|
| 缺陷编号 | D-2026-1217-01 |
| 标题 | 选课时间冲突校验恒不生效，冲突课程可被成功选上 |
| 发现方式 | 新增 Playwright UI 用例 `test_student_enroll_conflict_and_drop_flow` |
| 所属模块 | 我的选课 / 后端 `ScoreServiceImpl.enroll` / `ScoreMapper.findSelectedCourses` |
| 严重级别 | 高（核心业务规则失效，数据可能被写脏） |
| 状态 | 已修复并回归通过 |

## 环境与版本

- Spring Boot 3.2 + MyBatis + MySQL `course_sys`，8081 测试实例，`coursehub.captcha.enabled=false`
- 种子数据：cid 9 机器学习导论 与 cid 15 线性代数 同为周五 1-2 节

## 复现步骤

1. 用学生 `20240001 / 123456` 登录；
2. 进入 `/sc/myCourses`，选择课程 9（机器学习导论，周五 1-2 节）→ 选课成功；
3. 再选择课程 15（线性代数，同为周五 1-2 节）；
4. 预期：后端返回 `code=409` 且前端弹出“选课时间冲突”；实际：课程 15 也被成功选上。

## 根因分析

1. UI 测试在“选课成功”后等待“已选课程（5 门）”失败，页面保持 4 门；
2. 直接调用接口发现 enroll 9 返回 409“与 Java 程序设计冲突”（Java 是周一 1-2 节，本不应冲突）；
3. 说明 `Course.dayOfWeek/startSection/endSection` 全部为 `null` 或取值异常；
4. 检查 `ScoreMapper.xml` 的 `findSelectedCourses`：SELECT 只查了 `cid/cname/credit/tid/tname/score`，**漏查 `day_of_week/start_section/end_section`**，导致已选课程时间字段为 null，`Course.hasTimeConflict` 直接 `return false`；
5. 进一步检查数据库：15 门课的 `day_of_week/start/end` 被改成了统一的 `1/1/2`（与种子 SQL 不一致），进一步掩盖了时间差异。

## 修复方案

1. `ScoreMapper.xml` 的 `findSelectedCourses` 增加三列：`c.day_of_week, c.start_section, c.end_section`；
2. 按 `sql/course_sys.sql` 恢复 15 门课的星期/节次种子值；
3. 清理测试残留选课记录（cid 15），恢复 sid=1 基线（cid 1/5/6/7）；
4. 重新编译并重启 8081 测试实例。

## 回归验证

- 单元测试：`CourseTimeConflictTest` 5 条通过，`mvn -o test` 32/32 通过；
- UI 测试：9/9 通过（选 cid 9 成功 → 选 cid 15 返回 409 并弹窗 → 退课恢复 4 门）；
- 接口测试：13/13 通过，新增并发场景验证（5 线程重复选课只成功 1 次；2 线程并发选冲突课程只成功 1 门）。

## 后续改进（同轮已完成）

- `ScoreServiceImpl.enroll/drop` 增加 `select ... for update` 锁定学生行，避免同一学生并发选两门冲突课程时都绕过冲突检查；
- 捕获 `DuplicateKeyException`，并发重复提交返回统一业务 JSON（code=500），不暴露 500 异常页。
