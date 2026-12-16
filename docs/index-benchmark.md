# 索引调优对照实验（EXPLAIN 实测报告）

> 可复跑脚本：`sql/index_benchmark.sql`（幂等，可重复执行；跑完按脚本末尾注释清理恢复）
> 环境：MySQL 8.0.46（Windows），`t_log` 灌入 1 万条模拟操作日志（`t_log` 共 10409 行），`t_sc` 为真实选课表 120 行。
> 所有结论均来自 `EXPLAIN` 实测输出，不是背书。

## 实验一：日志按用户名筛选（单列索引 vs 联合索引）

查询：`SELECT * FROM t_log WHERE username='teacher01' ORDER BY create_time DESC LIMIT 8`

| 阶段 | type | key | rows | Extra |
|---|---|---|---|---|
| 无索引 | ALL | NULL | 10531 | Using where; **Using filesort** |
| 单列索引 `idx_log_username` | ref | idx_log_username | 2008 | Using where; **Using filesort** |
| 联合索引 `(username, create_time)` | ref | idx_log_username_time | 2008 | **Backward index scan**（filesort 消失） |

结论：单列索引把扫描行数从 1 万降到 2000，但 `ORDER BY create_time DESC` 仍要回表排序；
联合索引让排序在索引内完成（倒序扫索引即可），Extra 从 filesort 变为 Backward index scan——
**筛选命中行数和排序成本是两件事，分别由两个索引列解决**。

## 实验二：模糊搜索的左前缀问题

查询：`operation LIKE ...`（给 operation 建索引后对比）

| 写法 | type | rows | 说明 |
|---|---|---|---|
| `LIKE '%导出Excel%'`（左模糊） | ALL | 10531 | **% 开头用不上 B+ 树**，只能全扫 |
| `LIKE '操作1%'`（左前缀） | range | 2500 | B+ 树按前缀有序，前缀匹配走 range |

结论：B+ 树索引按列值**前缀**有序。左模糊 `%xx%` 无法定位有序区间的起点，索引失效；
左前缀 `xx%` 能走 range。业务上如果要"任意位置搜索"，要么接受全扫、要么上全文索引/搜索引擎，而不是硬建普通索引。

## 实验三：成绩范围查询与覆盖索引（含一个反直觉发现）

查询：`SELECT sid, cid, score FROM t_sc WHERE score >= 90`

| 阶段 | type | key | rows | Extra |
|---|---|---|---|---|
| 无索引 | ALL | NULL | 120 | Using where |
| 建索引 `idx_sc_score(score)` | range | idx_sc_score | 33 | **Using index**（覆盖） |
| 再建 `(score, sid, cid)` | range | idx_sc_score | 33 | Using index（优化器仍选第一个） |

反直觉发现：给 `score` 建单列索引后，Extra 已经出现 `Using index`——
**因为 InnoDB 的二级索引叶子节点自动携带主键 (sid, cid)**，所以 `(score)` 天然就覆盖了
`(score, sid, cid)` 三列的查询，显式建覆盖索引是冗余的。
这个细节说明"覆盖索引"不是机械地把 SELECT 列全塞进索引，要先想清楚二级索引里已经有什么。

## 复跑说明

1. 脚本幂等：开头用临时存储过程 `drop_idx` 清掉同名索引、清掉上一轮模拟日志后重建；
2. 灌数据用 MySQL 8 递归 CTE，需 `SET SESSION cte_max_recursion_depth = 10001`（默认 1000 会截断）；
3. 客户端需 `--default-character-set=utf8mb4`，否则中文写入报 `Incorrect string value`；
4. 跑完执行脚本末尾被注释的清理段，即可恢复教学库原状（实测已恢复：t_log 回到 401 条 AOP 真实日志）。

## 面试可讲的三句话

1. 联合索引 (username, create_time) 让 `ORDER BY` 从 filesort 变 Backward index scan——排序成本也要用索引消化；
2. `%xx%` 左模糊永远不走普通索引，B+ 树只对前缀有序；
3. InnoDB 二级索引叶子自动带主键，`(score)` 单列索引已经覆盖 `(score, sid, cid)` 查询，显式覆盖索引反而冗余。
