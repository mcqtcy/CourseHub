-- 2026-12-22 课程容量与防超卖：老库手工补列脚本（应用启动时 AccountDataMigration 也会自动幂等执行）
-- 执行前请确认 t_course 还没有 capacity 列；已有则无需执行。
USE course_sys;
ALTER TABLE t_course
    ADD COLUMN capacity INT NOT NULL DEFAULT 50 COMMENT '课程容量' AFTER end_section;
UPDATE t_course SET capacity = 50 WHERE capacity IS NULL OR capacity <= 0;