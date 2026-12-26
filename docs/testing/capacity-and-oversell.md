# 课程容量与防超卖测试说明

日期：2026-12-22　代码：`ScoreServiceImpl.enroll`、`EnrollPolicy.checkCapacity`　用例：[`tests/api/test_capacity_api.py`](../../tests/api/test_capacity_api.py)

## 做了什么

- `t_course` 新增 `capacity INT NOT NULL DEFAULT 50`；老库由 `AccountDataMigration` 启动自动补列，也可手工执行 [`sql/migrate_course_capacity.sql`](../../sql/migrate_course_capacity.sql)。
- 课程新增 / 修改 / Excel 导入导出带容量（不传默认 50，小于 1 按 1 处理）；课程列表显示“已选人数 / 容量”，学生选课页显示“已选 / 容量”，满员时按钮变成“已满”。
- 选课时先锁学生行，再锁课程行，再在锁内统计该课程已选人数，`enrolled >= capacity` 抛业务异常，接口返回 `409 课程容量已满（3/3）`。学生重复选同一门课仍返回“已选过”，不占额外名额。

## 为什么能防超卖

关键在锁顺序和读最新数据：

1. `lockStudentForUpdate(sid)`：同一学生的选课串行，保留原来的时间冲突校验与门数上限。
2. `lockByIdForUpdate(cid)`：同一门课的选课也串行；并发抢最后一个名额时，没拿到课程行锁的事务在 InnoDB 行锁上等。
3. 拿到课程行锁后，用 `lockEnrolledStudentIds(cid)`（`SELECT sid FROM t_sc WHERE cid = ? FOR UPDATE`）做锁定读，读的是最新已提交数据，不会读到 REPEATABLE READ 的旧快照；再插入选课记录。前一个事务不提交，后一个事务拿不到课程行锁，也就看不到“还差一个名额”的旧值。
4. 最后仍有 `(sid, cid)` 主键兜底重复提交；审批通过落选课也走同一个 `enroll`，同样受容量限制，满员时审批报错并回滚状态机，申请单保持 PENDING。

已选人数不存冗余列，直接 `COUNT` 子查询/统计 `t_sc`，避免退课、审批回滚、手工改库导致计数漂移；代价是选课时多一次计数查询，由课程行锁保护正确性。

## 验证

- 单测：`EnrollPolicyTest` 增加容量边界断言（`null` 不限、`3/2` 放行、`3/3` 拒绝并提示 `3/3`、`3/4` 拒绝），JUnit 76 条全过（2026-12-22 当时口径；现行 78 条）。
- 接口并发用例 `test_capacity_blocks_oversell_concurrent_enroll`：
  - 教师 `T2024012` 把 cid=9 机器学习导论的容量临时设为 3；
  - 10 个种子学生（20240002–20240011）用各自会话在 `threading.Barrier` 后同时 `POST /sc/enroll?cid=9`；
  - 断言 HTTP 全 200，业务码恰好 **3 个 200、7 个 409**，409 文案都含“课程容量已满”；
  - 再让第 11 个学生选，仍返回 409，确认没有多放第 4 个人；
  - `finally` 里退掉这 10 个学生的 cid=9 并恢复容量 50，用例可重复跑。
- 现有 34 条接口测试全过（当时口径；现行 38 条）（含审批、退课、并发重复选课），页面冒烟看到“已选人数 / 容量”和 `2/50` 这类展示。

## 边界

- 容量为 50 是默认值，管理员可以把容量改小到低于已选人数；已选学生不受影响，只是不再放新名额，这比反过来算超卖安全。
- 没有候补队列、没有抢课时间片/限流；高并发同一门课时请求会在课程行锁上排队，属于用串行换一致性。
- 没有在真实多实例 + MySQL 集群上压；同一数据库上的 InnoDB 行锁逻辑多实例同样适用，但连接池和数据库连接数需要按部署调整。
- 没做容量变更审计历史，只在操作日志里记录课程修改。