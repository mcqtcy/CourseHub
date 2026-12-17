-- CourseHub 账号体系升级脚本（手工版）
-- 目的：把登录账号改成「学生学号 / 教师教工号」，每个账号一个独立密码，
--       并清理与学生、教师都无关的无用账号（abc / operator / guest 这类）。
-- 说明：应用启动时会自动执行同样的升级（见 AccountDataMigration），
--       一般不需要手动跑本脚本；仅在不想自动升级时使用。
-- 注意：第 1 步的 ADD COLUMN / ADD UNIQUE KEY 只能执行一次，重复执行会报错。

USE course_sys;

-- 1) 表结构：学号 / 教工号 / 姓名
ALTER TABLE t_student ADD COLUMN s_no VARCHAR(20) NULL COMMENT '学号（登录账号）';
ALTER TABLE t_teacher ADD COLUMN t_no VARCHAR(20) NULL COMMENT '教工号（登录账号）';
ALTER TABLE t_user ADD COLUMN real_name VARCHAR(20) NULL COMMENT '姓名';
ALTER TABLE t_student ADD UNIQUE KEY uk_student_sno (s_no);
ALTER TABLE t_teacher ADD UNIQUE KEY uk_teacher_tno (t_no);

-- 2) 回填学号 / 教工号
UPDATE t_student SET s_no = CONCAT('2024', LPAD(sid, 4, '0')) WHERE s_no IS NULL OR s_no = '';
UPDATE t_teacher SET t_no = CONCAT('T2024', LPAD(tid, 3, '0')) WHERE t_no IS NULL OR t_no = '';

-- 3) 已有账号的登录账号改成学号 / 教工号（先改临时名，避开唯一索引冲突）
UPDATE t_user SET username = CONCAT('__mig_', id) WHERE ref_id IS NOT NULL AND role IN (0, 2);
UPDATE t_user u JOIN t_student s ON u.ref_id = s.sid AND u.role = 0
   SET u.username = s.s_no, u.real_name = s.s_name;
UPDATE t_user u JOIN t_teacher t ON u.ref_id = t.tid AND u.role = 2
   SET u.username = t.t_no, u.real_name = t.t_name;

-- 4) 每个账号换成独立盐：初始密码仍是 123456，但库里的密文互不相同
UPDATE t_user u JOIN t_student s ON u.ref_id = s.sid AND u.role = 0
   SET u.salt = MD5(CONCAT(s.s_no, 'kcsj')),
       u.password = MD5(CONCAT('123456', MD5(CONCAT(s.s_no, 'kcsj'))));
UPDATE t_user u JOIN t_teacher t ON u.ref_id = t.tid AND u.role = 2
   SET u.salt = MD5(CONCAT(t.t_no, 'kcsj')),
       u.password = MD5(CONCAT('123456', MD5(CONCAT(t.t_no, 'kcsj'))));

-- 5) 删除无主账号（没有关联任何学生/教师的账号）
DELETE um FROM t_user_menu um JOIN t_user u ON um.uid = u.id
   WHERE (u.ref_id IS NULL AND u.role <> 1)
      OR (u.role = 0 AND u.ref_id IS NOT NULL AND u.ref_id NOT IN (SELECT sid FROM t_student))
      OR (u.role = 2 AND u.ref_id IS NOT NULL AND u.ref_id NOT IN (SELECT tid FROM t_teacher));
DELETE FROM t_user
   WHERE (ref_id IS NULL AND role <> 1)
      OR (role = 0 AND ref_id IS NOT NULL AND ref_id NOT IN (SELECT sid FROM t_student))
      OR (role = 2 AND ref_id IS NOT NULL AND ref_id NOT IN (SELECT tid FROM t_teacher));

-- 6) 给还没有账号的学生 / 教师开通账号（初始密码 123456，每个账号独立盐）
INSERT INTO t_user(username, password, salt, role, ref_id, real_name)
SELECT s.s_no,
       MD5(CONCAT('123456', MD5(CONCAT(s.s_no, 'kcsj')))),
       MD5(CONCAT(s.s_no, 'kcsj')),
       0, s.sid, s.s_name
FROM t_student s
LEFT JOIN t_user u ON u.ref_id = s.sid AND u.role = 0
WHERE u.id IS NULL;

INSERT INTO t_user(username, password, salt, role, ref_id, real_name)
SELECT t.t_no,
       MD5(CONCAT('123456', MD5(CONCAT(t.t_no, 'kcsj')))),
       MD5(CONCAT(t.t_no, 'kcsj')),
       2, t.tid, t.t_name
FROM t_teacher t
LEFT JOIN t_user u ON u.ref_id = t.tid AND u.role = 2
WHERE u.id IS NULL;

-- 7) 补齐菜单权限：教师管教学数据，学生看课程/成绩/推荐
INSERT INTO t_user_menu(uid, mid)
SELECT u.id, m.id FROM t_user u JOIN t_menu m
  ON m.url IN ('/student/list','/teacher/list','/course/list','/sc/list','/chart','/chart/dashboard','/recommend')
WHERE u.role = 2
  AND NOT EXISTS (SELECT 1 FROM t_user_menu um WHERE um.uid = u.id AND um.mid = m.id);

INSERT INTO t_user_menu(uid, mid)
SELECT u.id, m.id FROM t_user u JOIN t_menu m
  ON m.url IN ('/course/list','/sc/list','/chart','/chart/dashboard','/recommend','/sc/myCourses','/sc/report')
WHERE u.role = 0
  AND NOT EXISTS (SELECT 1 FROM t_user_menu um WHERE um.uid = u.id AND um.mid = m.id);

-- 校验：账号总数应为 1(管理员) + 学生数 + 教师数
SELECT (SELECT COUNT(*) FROM t_user) AS accounts,
       (SELECT COUNT(*) FROM t_student) AS students,
       (SELECT COUNT(*) FROM t_teacher) AS teachers;
