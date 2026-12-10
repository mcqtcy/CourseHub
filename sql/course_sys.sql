DROP DATABASE IF EXISTS course_sys;
CREATE DATABASE course_sys CHARACTER SET utf8mb4;
USE course_sys;

CREATE TABLE t_user (
    id INT PRIMARY KEY AUTO_INCREMENT,
    username VARCHAR(30) NOT NULL UNIQUE,
    password VARCHAR(50) NOT NULL,
    salt VARCHAR(32) DEFAULT NULL COMMENT '密码盐',
    role INT DEFAULT 0 COMMENT '0=普通用户, 1=管理员'
);
INSERT INTO t_user(username, password, salt, role)
VALUES ('admin', MD5(CONCAT('123456','kcsj2026salt')), 'kcsj2026salt', 1);

CREATE TABLE t_teacher (
    tid INT PRIMARY KEY AUTO_INCREMENT,
    t_name VARCHAR(20) NOT NULL,
    t_sex CHAR(2) DEFAULT '男',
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
(0, '数据看板', '/chart/dashboard');

INSERT INTO t_teacher (t_name, t_sex, t_age, t_phone, t_dept) VALUES
('张教授', '男', 45, '13800138001', '计算机学院'),
('李老师', '女', 32, '13800138002', '计算机学院'),
('王老师', '男', 38, '13800138003', '数学学院');

INSERT INTO t_student(sid, s_name, s_gender, s_major) VALUES
(1,'张三','男','计算机科学与技术'),
(2,'李四','女','软件工程'),
(3,'王五','男','计算机科学与技术'),
(4,'赵六','女','软件工程'),
(5,'孙七','男','数学与应用数学'),
(6,'周八','女','计算机科学与技术'),
(7,'吴九','男','软件工程'),
(8,'郑十','女','信息管理'),
(9,'钱一','男','计算机科学与技术'),
(10,'孙三','男','数学与应用数学'),
(11,'周四','女','计算机科学与技术'),
(12,'吴五','男','软件工程'),
(13,'郑六','女','信息管理'),
(14,'钱七','男','计算机科学与技术');

INSERT INTO t_course (cname, credit, tid) VALUES
('Java程序设计', 4.0, 1),
('数据库原理', 3.5, 2),
('高等数学', 5.0, 3),
('Web开发技术', 3.0, 1);

INSERT INTO t_sc (sid, cid, score) VALUES
(1, 1, 85.5),
(1, 2, 90.0),
(2, 1, 78.0),
(2, 3, 88.5),
(3, 1, 72.0),
(3, 3, 95.0),
(4, 2, 81.5),
(5, 3, 60.0),
(6, 1, 88.0),
(6, 4, 76.5),
(7, 2, 92.0),
(8, 4, 55.0),
(9, 1, 83.0),
(10, 3, 70.5);
