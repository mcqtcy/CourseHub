DROP DATABASE IF EXISTS course_sys;
CREATE DATABASE course_sys CHARACTER SET utf8mb4;
USE course_sys;

CREATE TABLE t_user (
    id INT PRIMARY KEY AUTO_INCREMENT,
    username VARCHAR(30) NOT NULL UNIQUE,
    password VARCHAR(50) NOT NULL,
    salt VARCHAR(32) DEFAULT NULL COMMENT '密码盐',
    role INT DEFAULT 0 COMMENT '0=学生(只读), 1=管理员(全部), 2=教师(教学数据增删改)',
    ref_id INT DEFAULT NULL COMMENT '关联业务身份: 学生=sid, 教师=tid'
);
INSERT INTO t_user(username, password, salt, role, ref_id) VALUES
('admin', MD5(CONCAT('123456','kcsj2026salt')), 'kcsj2026salt', 1, NULL),
('abc', MD5(CONCAT('123456','kcsj2026salt')), 'kcsj2026salt', 0, NULL),
('teacher01', MD5(CONCAT('123456','kcsj2026salt')), 'kcsj2026salt', 2, 1),
('teacher02', MD5(CONCAT('123456','kcsj2026salt')), 'kcsj2026salt', 2, 2),
('student01', MD5(CONCAT('123456','kcsj2026salt')), 'kcsj2026salt', 0, 1),
('student02', MD5(CONCAT('123456','kcsj2026salt')), 'kcsj2026salt', 0, 2),
('operator', MD5(CONCAT('123456','kcsj2026salt')), 'kcsj2026salt', 0, NULL),
('guest', MD5(CONCAT('123456','kcsj2026salt')), 'kcsj2026salt', 0, NULL);

CREATE TABLE t_teacher (
    tid INT PRIMARY KEY AUTO_INCREMENT,
    t_name VARCHAR(20) NOT NULL,
    t_age INT,
    t_phone VARCHAR(20),
    t_dept VARCHAR(50)
);

CREATE TABLE t_student (
    sid INT PRIMARY KEY AUTO_INCREMENT,
    s_name VARCHAR(20) NOT NULL,
    s_gender VARCHAR(4),
    s_major VARCHAR(30)
);

CREATE TABLE t_course (
    cid INT PRIMARY KEY AUTO_INCREMENT,
    cname VARCHAR(30) NOT NULL,
    credit DECIMAL(3,1) NOT NULL,
    tid INT,
    FOREIGN KEY (tid) REFERENCES t_teacher(tid) ON DELETE SET NULL
);

CREATE TABLE t_sc (
    sid INT,
    cid INT,
    score DECIMAL(5,2),
    PRIMARY KEY (sid, cid),
    FOREIGN KEY (sid) REFERENCES t_student(sid) ON DELETE CASCADE,
    FOREIGN KEY (cid) REFERENCES t_course(cid) ON DELETE CASCADE
);

CREATE TABLE t_log (
    id INT PRIMARY KEY AUTO_INCREMENT,
    username VARCHAR(50) COMMENT '操作用户',
    operation VARCHAR(100) COMMENT '操作描述',
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    method VARCHAR(200),
    params TEXT
);

CREATE TABLE t_access_log (
    id INT PRIMARY KEY AUTO_INCREMENT,
    username VARCHAR(50) COMMENT '访问用户',
    request_uri VARCHAR(255) COMMENT '请求路径',
    request_method VARCHAR(10) COMMENT 'GET/POST',
    ip VARCHAR(50) COMMENT '客户端IP',
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '访问时间'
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
(0, '我的成绩单', '/sc/report');

INSERT INTO t_teacher (tid,t_name,t_age,t_phone,t_dept) VALUES (1,'张教授',45,'13800138001','计算机学院'),(2,'李老师',32,'13800138002','计算机学院'),(3,'王老师',38,'13800138003','数学学院'),(4,'赵老师',29,'13800138004','计算机学院'),(5,'陈老师',41,'13800138005','软件学院'),(6,'刘老师',35,'13800138006','数学学院'),(7,'杨老师',48,'13800138007','信息学院'),(8,'黄老师',33,'13800138008','计算机学院'),(9,'周老师',37,'13800138009','软件学院'),(10,'吴老师',44,'13800138010','数学学院'),(11,'徐老师',31,'13800138011','信息学院'),(12,'孙老师',39,'13800138012','计算机学院'),(13,'马老师',42,'13800138013','软件学院'),(14,'朱老师',36,'13800138014','数学学院'),(15,'胡老师',30,'13800138015','信息学院');
INSERT INTO t_student (sid,s_name,s_gender,s_major) VALUES (1,'冯明','男','计算机科学与技术'),(2,'冯杰','女','计算机科学与技术'),(3,'刘伟','男','计算机科学与技术'),(4,'刘强','女','计算机科学与技术'),(5,'吴思远','男','计算机科学与技术'),(6,'吴涛','女','计算机科学与技术'),(7,'唐语桐','男','计算机科学与技术'),(8,'孙杰','女','计算机科学与技术'),(9,'孙梓萱','男','计算机科学与技术'),(10,'宋超','女','计算机科学与技术'),(11,'张秀英','男','计算机科学与技术'),(12,'张超','女','计算机科学与技术'),(13,'彭梓萱','男','计算机科学与技术'),(14,'彭辉','女','计算机科学与技术'),(15,'徐伟','男','软件工程'),(16,'曹雨泽','女','软件工程'),(17,'曾文','男','软件工程'),(18,'曾辉','女','软件工程'),(19,'曾静','男','软件工程'),(20,'朱文','女','软件工程'),(21,'朱磊','男','软件工程'),(22,'朱芳','女','软件工程'),(23,'朱霞','男','软件工程'),(24,'李敏','女','软件工程'),(25,'杨军','男','数学与应用数学'),(26,'杨晨曦','女','数学与应用数学'),(27,'杨艳','男','数学与应用数学'),(28,'杨霞','女','数学与应用数学'),(29,'林文','男','信息管理'),(30,'林语桐','女','信息管理');
INSERT INTO t_course (cid,cname,credit,tid) VALUES (1,'Java程序设计',4.0,1),(2,'数据库原理',3.5,2),(3,'高等数学',5.0,3),(4,'Web开发技术',3.0,1),(5,'数据结构',4.0,1),(6,'操作系统',4.0,5),(7,'计算机网络',3.5,8),(8,'概率论与数理统计',3.5,6),(9,'机器学习导论',3.0,12),(10,'编译原理',4.0,4),(11,'软件工程',3.0,5),(12,'离散数学',3.5,6),(13,'人工智能导论',3.0,12),(14,'信息系统分析',3.0,7),(15,'线性代数',2.5,9);
INSERT INTO t_sc (sid,cid,score) VALUES (1,1,73.0),(1,5,80.5),(1,6,87.0),(1,7,94.5),(2,1,86.5),(2,5,93.0),(2,6,60.5),(2,7,67.0),(3,1,99.0),(3,5,66.5),(3,6,73.0),(3,7,80.5),(4,1,72.5),(4,5,79.0),(4,6,86.5),(4,7,93.0),(5,1,85.0),(5,5,92.5),(5,6,99.0),(5,7,66.5),(6,1,98.5),(6,5,65.0),(6,6,72.5),(6,7,79.0),(7,1,71.0),(7,5,78.5),(7,6,85.0),(7,7,92.5),(8,1,84.5),(8,5,91.0),(8,6,98.5),(8,7,65.0),(9,1,97.0),(9,5,64.5),(9,6,71.0),(9,7,78.5),(10,1,70.5),(10,5,77.0),(10,6,84.5),(10,7,91.0),(11,1,83.0),(11,5,90.5),(11,6,97.0),(11,7,64.5),(12,1,96.5),(12,5,63.0),(12,6,70.5),(12,7,77.0),(13,1,69.0),(13,5,76.5),(13,6,83.0),(13,7,90.5),(14,1,82.5),(14,5,89.0),(14,6,96.5),(14,7,63.0),(15,1,95.0),(15,5,62.5),(15,11,69.0),(15,4,76.5),(16,1,68.5),(16,5,75.0),(16,11,82.5),(16,4,89.0),(17,1,81.0),(17,5,88.5),(17,11,95.0),(17,4,62.5),(18,1,94.5),(18,5,61.0),(18,11,68.5),(18,4,75.0),(19,1,67.0),(19,5,74.5),(19,11,81.0),(19,4,88.5),(20,1,80.5),(20,5,87.0),(20,11,94.5),(20,4,61.0),(21,1,93.0),(21,5,60.5),(21,11,67.0),(21,4,74.5),(22,1,66.5),(22,5,73.0),(22,11,80.5),(22,4,87.0),(23,1,79.0),(23,5,86.5),(23,11,93.0),(23,4,60.5),(24,1,92.5),(24,5,99.0),(24,11,66.5),(24,4,73.0),(25,3,65.0),(25,8,72.5),(25,15,79.0),(25,12,86.5),(26,3,78.5),(26,8,85.0),(26,15,92.5),(26,12,99.0),(27,3,91.0),(27,8,98.5),(27,15,65.0),(27,12,72.5),(28,3,64.5),(28,8,71.0),(28,15,78.5),(28,12,85.0),(29,2,77.0),(29,14,84.5),(29,11,91.0),(29,15,98.5),(30,2,90.5),(30,14,97.0),(30,11,64.5),(30,15,71.0);

-- uid=1 管理员：登录时取全部菜单，无需逐条分配
-- 教师(uid=3,4)：教学管理 + 图表 + 看板
INSERT INTO t_user_menu (uid,mid) VALUES
(3,1),(3,2),(3,3),(3,4),(3,5),(3,10),(3,11),
(4,1),(4,2),(4,3),(4,4),(4,5),(4,10),(4,11),
-- 学生(uid=2,5,6,7,8)：课程 + 成绩 + 图表 + 看板 + 课程推荐 + 我的选课 + 我的成绩单（只读+自助）
(2,3),(2,4),(2,5),(2,10),(2,11),(2,12),(2,13),
(5,3),(5,4),(5,5),(5,10),(5,11),(5,12),(5,13),
(6,3),(6,4),(6,5),(6,10),(6,11),(6,12),(6,13),
(7,3),(7,4),(7,5),(7,10),(7,11),(7,12),(7,13),
(8,3),(8,4),(8,5),(8,10),(8,11),(8,12),(8,13);
