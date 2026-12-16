-- ============================================================
-- CourseHub 索引调优对照实验（MySQL 8.x，纯 SQL 可复跑）
-- 场景：日志中心按角色+关键字筛选、成绩单年级排名在大数据量下的表现
-- 用法：mysql -uroot -proot course_sys < sql/index_benchmark.sql
-- ============================================================
USE course_sys;

-- 幂等清理：脚本可重复执行（MySQL 无 DROP INDEX IF EXISTS，用存储过程兜底）
DROP PROCEDURE IF EXISTS drop_idx;
DELIMITER $$
CREATE PROCEDURE drop_idx(IN tbl VARCHAR(64), IN idx VARCHAR(64))
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.statistics
               WHERE table_schema = DATABASE() AND table_name = tbl AND index_name = idx) THEN
        SET @s = CONCAT('DROP INDEX ', idx, ' ON ', tbl);
        PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;
    END IF;
END$$
DELIMITER ;
CALL drop_idx('t_log', 'idx_log_username');
CALL drop_idx('t_log', 'idx_log_username_time');
CALL drop_idx('t_log', 'idx_log_operation');
CALL drop_idx('t_sc', 'idx_sc_score');
CALL drop_idx('t_sc', 'idx_sc_score_cover');
DROP PROCEDURE drop_idx;
-- 清掉上一轮的模拟日志（保留 AOP 真实日志）
DELETE FROM t_log WHERE method LIKE 'jhx.design.springboot.controller.%method%';

-- 0. 准备 1 万条模拟操作日志（MySQL 8 递归 CTE 生成；复用现有表结构，不改动业务表）
SET SESSION cte_max_recursion_depth = 10001;
INSERT INTO t_log (username, operation, create_time, method, params)
WITH RECURSIVE seq(n) AS (
    SELECT 1 UNION ALL SELECT n + 1 FROM seq WHERE n < 10000
)
SELECT
    CASE MOD(n, 5) WHEN 0 THEN 'admin' WHEN 1 THEN 'teacher01' WHEN 2 THEN 'teacher02'
                   WHEN 3 THEN 'student01' ELSE 'student02' END,
    CONCAT('操作', MOD(n, 12), ELT(1 + MOD(n, 6), '查询列表', '新增记录', '修改记录', '删除记录', '导出Excel', '登录系统')),
    NOW() - INTERVAL n SECOND,
    CONCAT('jhx.design.springboot.controller.', ELT(1 + MOD(n, 4), 'UserController', 'ScoreController', 'LogController', 'CourseController'), '.method', MOD(n, 20)),
    CONCAT('{"page":', 1 + MOD(n, 8), '}')
FROM seq;

-- 1. 【实验一】日志按用户名筛选：无索引 vs 索引
-- 1a. 先确认 username 上没有索引，看执行计划（预期 type=ALL，全表扫描 10000 行）
EXPLAIN SELECT * FROM t_log WHERE username = 'teacher01' ORDER BY create_time DESC;

-- 1b. 建索引后再看执行计划（预期 type=ref，rows 从 10000 降到约 2000）
CREATE INDEX idx_log_username ON t_log (username);
EXPLAIN SELECT * FROM t_log WHERE username = 'teacher01' ORDER BY create_time DESC;

-- 1c. 覆盖高频组合：按用户名 + 时间倒序分页（联合索引避免 filesort）
DROP INDEX idx_log_username ON t_log;
CREATE INDEX idx_log_username_time ON t_log (username, create_time);
EXPLAIN SELECT * FROM t_log WHERE username = 'teacher01' ORDER BY create_time DESC LIMIT 8;
-- 结论写法：单列索引仍需回表后 filesort；联合索引 (username, create_time) 后
-- Extra 从 Using where; Using filesort 变为 Backward index scan，排序零成本。

-- 2. 【实验二】操作描述搜索：左前缀匹配 vs 左模糊
-- operation 上原本没有索引，两种写法都是全表扫描：
EXPLAIN SELECT * FROM t_log WHERE operation LIKE '%导出Excel%';
EXPLAIN SELECT * FROM t_log WHERE operation LIKE '操作1%';
-- 给 operation 建索引后：左模糊 '%导出%' 依然全扫（B+树按前缀有序，% 开头用不上），
-- 左前缀 '操作1%' 变为 type=range：
CREATE INDEX idx_log_operation ON t_log (operation);
EXPLAIN SELECT * FROM t_log WHERE operation LIKE '%导出Excel%';
EXPLAIN SELECT * FROM t_log WHERE operation LIKE '操作1%';
DROP INDEX idx_log_operation ON t_log;

-- 3. 【实验三】成绩单年级排名：函数计算使索引失效的典型反例
-- t_sc 上只有主键 (sid,cid)。给 score 建索引前：
EXPLAIN SELECT sid, cid, score FROM t_sc WHERE score >= 90;
CREATE INDEX idx_sc_score ON t_sc (score);
EXPLAIN SELECT sid, cid, score FROM t_sc WHERE score >= 90;
-- 进一步优化：覆盖索引让 Extra 出现 Using index（免回表）
CREATE INDEX idx_sc_score_cover ON t_sc (score, sid, cid);
EXPLAIN SELECT sid, cid, score FROM t_sc WHERE score >= 90;

-- 4. 清理基准数据与实验索引（跑完对照后执行，恢复教学库原状）
-- DELETE FROM t_log WHERE operation LIKE '操作类型%';
-- DROP INDEX idx_log_username_time ON t_log;
-- DROP INDEX idx_sc_score ON t_sc;
-- DROP INDEX idx_sc_score_cover ON t_sc;
