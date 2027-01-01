-- CourseHub 教务选课与成绩管理系统 · 初始化脚本
-- 账号规则：登录账号 = 学生学号(s_no) / 教师教工号(t_no)，每个账号一个独立密码
-- 初始密码统一 123456，但每个账号盐值不同，库里的密文互不相同；登录后可在右上角修改密码。

DROP DATABASE IF EXISTS course_sys;
CREATE DATABASE course_sys CHARACTER SET utf8mb4;
USE course_sys;

CREATE TABLE t_user (
    id INT PRIMARY KEY AUTO_INCREMENT,
    username VARCHAR(30) NOT NULL UNIQUE COMMENT '登录账号：学生=学号，教师=教工号',
    password VARCHAR(100) NOT NULL,
    salt VARCHAR(32) DEFAULT NULL COMMENT '密码盐，每个账号独立',
    role INT DEFAULT 0 COMMENT '0=学生(只读), 1=管理员(全部), 2=教师(教学数据增删改)',
    ref_id INT DEFAULT NULL COMMENT '关联业务身份: 学生=sid, 教师=tid',
    real_name VARCHAR(20) DEFAULT NULL COMMENT '姓名'
);
CREATE TABLE t_teacher (
    tid INT PRIMARY KEY AUTO_INCREMENT,
    t_no VARCHAR(20) UNIQUE COMMENT '教工号（登录账号）',
    t_name VARCHAR(20) NOT NULL,
    t_age INT,
    t_phone VARCHAR(20),
    t_dept VARCHAR(50)
);
CREATE TABLE t_student (
    sid INT PRIMARY KEY AUTO_INCREMENT,
    s_no VARCHAR(20) UNIQUE COMMENT '学号（登录账号）',
    s_name VARCHAR(20) NOT NULL,
    s_gender VARCHAR(4),
    s_major VARCHAR(30)
);
CREATE TABLE t_course (
    cid INT PRIMARY KEY AUTO_INCREMENT,
    cname VARCHAR(30) NOT NULL,
    credit DECIMAL(3,1) NOT NULL,
    tid INT,
    day_of_week INT DEFAULT 1 COMMENT '星期1-7',
    start_section INT DEFAULT 1 COMMENT '开始节次',
    end_section INT DEFAULT 2 COMMENT '结束节次',
    capacity INT NOT NULL DEFAULT 50 COMMENT '课程容量',
    KEY idx_course_tid (tid),
    FOREIGN KEY (tid) REFERENCES t_teacher(tid) ON DELETE SET NULL
);
CREATE TABLE t_sc (
    sid INT,
    cid INT,
    score DECIMAL(5,2),
    PRIMARY KEY (sid, cid),
    KEY idx_sc_cid (cid),
    FOREIGN KEY (sid) REFERENCES t_student(sid) ON DELETE CASCADE,
    FOREIGN KEY (cid) REFERENCES t_course(cid) ON DELETE CASCADE
);
CREATE TABLE t_log (
    id INT PRIMARY KEY AUTO_INCREMENT,
    username VARCHAR(50) COMMENT '操作用户',
    operation VARCHAR(100) COMMENT '操作描述',
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    method VARCHAR(200),
    params TEXT,
    trace_id VARCHAR(32) COMMENT '请求追踪ID，与响应头 X-Trace-Id 同值',
    KEY idx_log_time (create_time),
    KEY idx_log_trace (trace_id)
);
CREATE TABLE t_access_log (
    id INT PRIMARY KEY AUTO_INCREMENT,
    username VARCHAR(50) COMMENT '访问用户',
    request_uri VARCHAR(255) COMMENT '请求路径',
    request_method VARCHAR(10) COMMENT 'GET/POST',
    ip VARCHAR(50) COMMENT '客户端IP',
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '访问时间',
    trace_id VARCHAR(32) COMMENT '请求追踪ID，与响应头 X-Trace-Id 同值',
    KEY idx_access_time (create_time),
    KEY idx_access_trace (trace_id)
);
CREATE TABLE t_menu (
    id INT PRIMARY KEY AUTO_INCREMENT,
    pid INT DEFAULT 0 COMMENT '父菜单id，0为顶级',
    name VARCHAR(50) NOT NULL,
    url VARCHAR(100) COMMENT '菜单对应请求路径，同时用于权限校验'
);
CREATE TABLE t_user_menu (
    uid INT,
    mid INT,
    PRIMARY KEY (uid, mid)
);

-- 客户化业务规则配置（key-value）：冲突校验开关、选课时间窗、门数上限、审批模式，改完即时生效
CREATE TABLE t_biz_config (
    conf_key VARCHAR(64) PRIMARY KEY,
    conf_value VARCHAR(200) NOT NULL DEFAULT '',
    conf_desc VARCHAR(120) DEFAULT NULL,
    update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);
-- 选课申请单：DRAFT → PENDING → APPROVED / REJECTED / WITHDRAWN
-- active_key 仅对未终结状态生成 "sid-cid"，唯一索引保证同一学生同一课程同时只有一张待处理申请单
CREATE TABLE t_enroll_apply (
    id INT PRIMARY KEY AUTO_INCREMENT,
    sid INT NOT NULL,
    cid INT NOT NULL,
    reason VARCHAR(200) DEFAULT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    reviewer_id INT DEFAULT NULL,
    reviewer_name VARCHAR(30) DEFAULT NULL,
    review_comment VARCHAR(200) DEFAULT NULL,
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    finish_time DATETIME DEFAULT NULL,
    active_key VARCHAR(40) GENERATED ALWAYS AS (
        CASE WHEN status IN ('DRAFT','PENDING') THEN CONCAT(sid, '-', cid) ELSE NULL END) STORED,
    UNIQUE KEY uk_apply_active (active_key),
    KEY idx_apply_sid (sid),
    KEY idx_apply_status (status)
);
-- 候补队列：容量满时按申请顺序排队（WAITING），退课时同事务自动递补队首（PROMOTED / SKIPPED / CANCELLED）
-- active_key 仅对 WAITING 生成 "sid-cid"，唯一索引保证同一学生同一课程同时只有一条候补
CREATE TABLE t_enroll_waitlist (
    id INT PRIMARY KEY AUTO_INCREMENT,
    sid INT NOT NULL,
    cid INT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'WAITING',
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    finish_time DATETIME DEFAULT NULL,
    active_key VARCHAR(40) GENERATED ALWAYS AS (
        CASE WHEN status = 'WAITING' THEN CONCAT(sid, '-', cid) ELSE NULL END) STORED,
    UNIQUE KEY uk_wait_active (active_key),
    KEY idx_wait_cid (cid, status, create_time),
    KEY idx_wait_sid (sid, status)
);
-- 审批日志：谁把申请单从什么状态改成了什么状态
CREATE TABLE t_approval_log (
    id INT PRIMARY KEY AUTO_INCREMENT,
    apply_id INT NOT NULL,
    action VARCHAR(16) NOT NULL,
    from_status VARCHAR(16) DEFAULT NULL,
    to_status VARCHAR(16) NOT NULL,
    operator_id INT DEFAULT NULL,
    operator_name VARCHAR(30) DEFAULT NULL,
    comment VARCHAR(200) DEFAULT NULL,
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    KEY idx_log_apply (apply_id)
);
-- 登录失败计数持久化：重启 / 多实例共享；连续失败 5 次锁定 10 分钟
CREATE TABLE t_login_attempt (
    username VARCHAR(64) PRIMARY KEY,
    fail_count INT NOT NULL DEFAULT 0,
    lock_until DATETIME DEFAULT NULL,
    last_fail_at DATETIME DEFAULT NULL,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);
-- 集成 outbox：审批结果与申请单同事务入队，event_id 为幂等键；定时签名 POST 外部 OA
CREATE TABLE t_integration_outbox (
    id INT PRIMARY KEY AUTO_INCREMENT,
    event_id VARCHAR(64) NOT NULL UNIQUE,
    event_type VARCHAR(40) NOT NULL,
    payload TEXT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    retry_count INT NOT NULL DEFAULT 0,
    next_retry_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    last_http_status INT DEFAULT NULL,
    last_error VARCHAR(255) DEFAULT NULL,
    receipt_id VARCHAR(64) DEFAULT NULL,
    claim_owner VARCHAR(64) DEFAULT NULL COMMENT '当前认领实例（多实例投递）',
    lease_until DATETIME DEFAULT NULL COMMENT '认领租约到期时间，过期可被其他实例重新认领',
    created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY idx_outbox_status (status, next_retry_time),
    KEY idx_outbox_claim (status, next_retry_time, lease_until)
);

INSERT INTO t_biz_config(conf_key, conf_value, conf_desc) VALUES
('enroll.conflict_check.enabled', '1', '选课时间冲突校验：1 开启 / 0 关闭'),
('enroll.window.start', '', '选课时间窗开始（yyyy-MM-dd HH:mm:ss，留空不限）'),
('enroll.window.end', '', '选课时间窗结束（yyyy-MM-dd HH:mm:ss，留空不限）'),
('enroll.max_courses', '0', '每名学生已选课程门数上限，0 表示不限'),
('enroll.approval.required', '0', '选课审批模式：1 开启后直接选课被拒、需提交申请单 / 0 关闭'),
('enroll.waitlist.enabled', '1', '容量满时进入候补队列：1 开启（退课时自动递补）/ 0 关闭（满员直接提示）');

-- 管理员：登录账号固定为 admin
INSERT INTO t_user(username, password, salt, role, ref_id, real_name) VALUES
('admin', MD5(CONCAT('123456','kcsj2026salt')), 'kcsj2026salt', 1, NULL, '系统管理员');

INSERT INTO t_menu(pid, name, url) VALUES
(0, '学生管理', '/student/list'),
(0, '教师管理', '/teacher/list'),
(0, '课程管理', '/course/list'),
(0, '成绩管理', '/sc/list'),
(0, '数据图表', '/chart'),
(0, '日志中心', NULL),
(6, '操作日志', '/log/operationList'),
(6, '访问日志', '/log/accessList'),
(0, '用户管理', '/user/list'),
(0, '数据看板', '/chart/dashboard'),
(0, '课程推荐', '/recommend'),
(0, '我的选课', '/sc/myCourses'),
(0, '我的成绩单', '/sc/report'),
(0, '选课审批', '/enroll/pending'),
(0, '我的选课申请', '/enroll/my'),
(0, '业务规则配置', '/enroll/admin/config'),
(0, '集成对账', '/integration/outbox');

INSERT INTO t_teacher(tid,t_no,t_name,t_age,t_phone,t_dept) VALUES (1,'T2024001','张教授',45,'13800138001','计算机学院'),(2,'T2024002','李老师',32,'13800138002','计算机学院'),(3,'T2024003','王老师',38,'13800138003','数学学院'),(4,'T2024004','赵老师',29,'13800138004','计算机学院'),(5,'T2024005','陈老师',41,'13800138005','软件学院'),(6,'T2024006','刘老师',35,'13800138006','数学学院'),(7,'T2024007','杨老师',48,'13800138007','信息学院'),(8,'T2024008','黄老师',33,'13800138008','计算机学院'),(9,'T2024009','周老师',37,'13800138009','软件学院'),(10,'T2024010','吴老师',44,'13800138010','数学学院'),(11,'T2024011','徐老师',31,'13800138011','信息学院'),(12,'T2024012','孙老师',39,'13800138012','计算机学院'),(13,'T2024013','马老师',42,'13800138013','软件学院'),(14,'T2024014','朱老师',36,'13800138014','数学学院'),(15,'T2024015','胡老师',30,'13800138015','信息学院');
INSERT INTO t_student(sid,s_no,s_name,s_gender,s_major) VALUES (1,'20240001','冯明','男','计算机科学与技术'),(2,'20240002','冯杰','女','计算机科学与技术'),(3,'20240003','刘伟','男','计算机科学与技术'),(4,'20240004','刘强','女','计算机科学与技术'),(5,'20240005','吴思远','男','计算机科学与技术'),(6,'20240006','吴涛','女','计算机科学与技术'),(7,'20240007','唐语桐','男','计算机科学与技术'),(8,'20240008','孙杰','女','计算机科学与技术'),(9,'20240009','孙梓萱','男','计算机科学与技术'),(10,'20240010','宋超','女','计算机科学与技术'),(11,'20240011','张秀英','男','计算机科学与技术'),(12,'20240012','张超','女','计算机科学与技术'),(13,'20240013','彭梓萱','男','计算机科学与技术'),(14,'20240014','彭辉','女','计算机科学与技术'),(15,'20240015','徐伟','男','软件工程'),(16,'20240016','曹雨泽','女','软件工程'),(17,'20240017','曾文','男','软件工程'),(18,'20240018','曾辉','女','软件工程'),(19,'20240019','曾静','男','软件工程'),(20,'20240020','朱文','女','软件工程'),(21,'20240021','朱磊','男','软件工程'),(22,'20240022','朱芳','女','软件工程'),(23,'20240023','朱霞','男','软件工程'),(24,'20240024','李敏','女','软件工程'),(25,'20240025','杨军','男','数学与应用数学'),(26,'20240026','杨晨曦','女','数学与应用数学'),(27,'20240027','杨艳','男','数学与应用数学'),(28,'20240028','杨霞','女','数学与应用数学'),(29,'20240029','林文','男','信息管理'),(30,'20240030','林语桐','女','信息管理');

-- 学生账号：账号=学号；盐=MD5(学号+kcsj)，每个账号独立，初始密码 123456
INSERT INTO t_user(username, password, salt, role, ref_id, real_name)
SELECT s.s_no,
       MD5(CONCAT('123456', MD5(CONCAT(s.s_no, 'kcsj')))),
       MD5(CONCAT(s.s_no, 'kcsj')),
       0, s.sid, s.s_name
FROM t_student s;
-- 教师账号：账号=教工号
INSERT INTO t_user(username, password, salt, role, ref_id, real_name)
SELECT t.t_no,
       MD5(CONCAT('123456', MD5(CONCAT(t.t_no, 'kcsj')))),
       MD5(CONCAT(t.t_no, 'kcsj')),
       2, t.tid, t.t_name
FROM t_teacher t;

INSERT INTO t_course (cid,cname,credit,tid,day_of_week,start_section,end_section) VALUES (1,'Java程序设计',4.0,1,1,1,2),(2,'数据库原理',3.5,2,1,3,4),(3,'高等数学',5.0,3,2,1,2),(4,'Web开发技术',3.0,1,2,3,4),(5,'数据结构',4.0,1,3,1,2),(6,'操作系统',4.0,5,3,3,4),(7,'计算机网络',3.5,8,4,1,2),(8,'概率论与数理统计',3.5,6,4,3,4),(9,'机器学习导论',3.0,12,5,1,2),(10,'编译原理',4.0,4,5,3,4),(11,'软件工程',3.0,5,1,5,6),(12,'离散数学',3.5,6,2,5,6),(13,'人工智能导论',3.0,12,3,5,6),(14,'信息系统分析',3.0,7,4,5,6),(15,'线性代数',2.5,9,5,1,2);
INSERT INTO t_sc (sid,cid,score) VALUES (1,1,73.0),(1,5,80.5),(1,6,87.0),(1,7,94.5),(2,1,86.5),(2,5,93.0),(2,6,60.5),(2,7,67.0),(3,1,99.0),(3,5,66.5),(3,6,73.0),(3,7,80.5),(4,1,72.5),(4,5,79.0),(4,6,86.5),(4,7,93.0),(5,1,85.0),(5,5,92.5),(5,6,99.0),(5,7,66.5),(6,1,98.5),(6,5,65.0),(6,6,72.5),(6,7,80.5),(7,1,71.0),(7,5,78.5),(7,6,85.0),(7,7,92.5),(8,1,84.5),(8,5,91.0),(8,6,98.5),(8,7,65.0),(9,1,97.0),(9,5,64.5),(9,6,71.0),(9,7,78.5),(10,1,70.5),(10,5,77.0),(10,6,84.5),(10,7,91.0),(11,1,83.0),(11,5,90.5),(11,6,97.0),(11,7,64.5),(12,1,96.5),(12,5,63.0),(12,6,70.5),(12,7,77.0),(13,1,69.0),(13,5,76.5),(13,6,83.0),(13,7,89.5),(14,1,82.5),(14,5,89.0),(14,6,96.5),(14,7,63.0),(15,1,95.0),(15,5,62.5),(15,11,69.0),(15,4,76.5),(16,1,68.5),(16,5,75.0),(16,11,82.5),(16,4,89.0),(17,1,81.0),(17,5,88.5),(17,11,95.0),(17,4,62.5),(18,1,94.5),(18,5,61.0),(18,11,68.5),(18,4,75.0),(19,1,67.0),(19,5,74.5),(19,11,81.0),(19,4,88.5),(20,1,80.5),(20,5,87.0),(20,11,94.5),(20,4,61.0),(21,1,93.0),(21,5,60.5),(21,11,70.5),(21,4,77.0),(22,1,66.5),(22,5,73.0),(22,11,79.5),(22,4,86.0),(23,1,79.0),(23,5,86.5),(23,11,93.0),(23,4,62.5),(24,1,92.5),(24,5,99.0),(24,11,66.5),(24,4,73.0),(25,3,65.0),(25,8,72.5),(25,15,79.0),(25,12,86.5),(26,3,78.5),(26,8,85.0),(26,15,92.5),(26,12,99.0),(27,3,91.0),(27,8,98.5),(27,15,65.0),(27,12,72.5),(28,3,64.5),(28,8,71.0),(28,15,78.5),(28,12,85.0),(29,2,77.0),(29,14,84.5),(29,11,91.0),(29,15,98.5),(30,2,90.5),(30,14,97.0),(30,11,64.5),(30,15,71.0);

-- 菜单权限：管理员登录取全部菜单，无需逐条分配
-- 教师账号：教学管理 + 图表 + 看板 + 推荐
INSERT INTO t_user_menu (uid,mid)
SELECT u.id, m.id FROM t_user u JOIN t_menu m
  ON m.url IN ('/student/list','/teacher/list','/course/list','/sc/list','/chart','/chart/dashboard','/recommend','/enroll/pending')
WHERE u.role = 2;
-- 学生账号：课程 + 成绩 + 图表 + 看板 + 推荐 + 我的选课 + 我的成绩单 + 我的选课申请
INSERT INTO t_user_menu (uid,mid)
SELECT u.id, m.id FROM t_user u JOIN t_menu m
  ON m.url IN ('/course/list','/sc/list','/chart','/chart/dashboard','/recommend','/sc/myCourses','/sc/report','/enroll/my')
WHERE u.role = 0;

-- 默认登录：管理员 admin/123456；学生 20240001/123456；教师 T2024001/123456
