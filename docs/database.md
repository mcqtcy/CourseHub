# 数据库设计

9 张表，按「账号与权限」「教学业务」「审计日志」三组划分。建表脚本见 [`sql/course_sys.sql`](../sql/course_sys.sql)。

## ER 图

```mermaid
erDiagram
    t_user ||--o{ t_user_menu : "授权"
    t_menu ||--o{ t_user_menu : "被授权"
    t_menu ||--o{ t_menu : "父子（pid）"
    t_teacher ||--o{ t_course : "开课"
    t_student ||--o{ t_sc : "选课"
    t_course ||--o{ t_sc : "被选"

    t_user {
        int id PK
        varchar username UK "唯一登录名"
        varchar password "加盐 MD5"
        varchar salt "每用户独立盐值"
        int role "0 普通 1 管理员"
    }

    t_menu {
        int id PK
        int pid "0 表示顶级"
        varchar name "菜单名"
        varchar url "请求路径，兼作权限标识"
    }

    t_user_menu {
        int uid PK "FK -> t_user.id"
        int mid PK "FK -> t_menu.id"
    }

    t_teacher {
        int tid PK
        varchar t_name
        char t_sex
        int t_age
        varchar t_phone
        varchar t_dept
    }

    t_student {
        int sid PK
        varchar s_name
        varchar s_gender
        varchar s_major
    }

    t_course {
        int cid PK
        varchar cname
        decimal credit
        int tid FK "FK -> t_teacher.tid"
    }

    t_sc {
        int sid PK "FK -> t_student.sid"
        int cid PK "FK -> t_course.cid"
        decimal score "无成绩时为 NULL"
    }

    t_log {
        int id PK
        varchar username
        varchar operation "业务语义描述"
        datetime create_time
        varchar method "类名.方法名"
        text params "入参快照"
    }

    t_access_log {
        int id PK
        varchar username
        varchar request_uri
        varchar request_method
        varchar ip
        datetime create_time
    }
```

## 表说明

| 表 | 分组 | 作用 | 关键设计 |
|---|---|---|---|
| `t_user` | 账号权限 | 登录账号 | `username` 唯一；密码 = `MD5(明文 + salt)`，盐值存库，避免彩虹表直接命中 |
| `t_menu` | 账号权限 | 菜单树 + 权限表 | `pid` 自关联成树；`url` 既渲染菜单又当权限标识，**一张表两用** |
| `t_user_menu` | 账号权限 | 用户—菜单授权 | 联合主键 `(uid, mid)`，天然去重 |
| `t_teacher` | 教学业务 | 教师档案 | 被 `t_course.tid` 引用，删除时 `SET NULL`，不连带删课 |
| `t_student` | 教学业务 | 学生档案 | 被 `t_sc.sid` 引用，删除时 `CASCADE` |
| `t_course` | 教学业务 | 课程 | `credit` 用 `DECIMAL(3,1)`，避免浮点误差 |
| `t_sc` | 教学业务 | 选课与成绩 | 联合主键 `(sid, cid)` **在库层面阻止重复选课**；`score` 允许 NULL 表示未录入 |
| `t_log` | 审计 | 操作日志 | 由 AOP 切面写入，含方法名与参数快照 |
| `t_access_log` | 审计 | 访问日志 | 由 `AccessLogFilter` 写入，请求级、含 IP 与 URI |

## 几个刻意的取舍

**1. 选课表用联合主键，不用自增 id**
`PRIMARY KEY (sid, cid)` 让“同一个学生选同一门课两次”在数据库层就写不进去。业务代码不用再写“查重”判断，减少了并发下的竞态。代价是插入冲突时要捕获 `DuplicateKeyException` 并翻译成用户可读的提示。

**2. 权限不建独立的 `t_permission` 表**
常规做法是 `角色—权限—资源`三张表。本项目规模只有一套后台菜单，再拆一层会带来额外的一次 join 和维护成本，因此让 `t_menu.url` 直接承担权限标识：有这条菜单记录 = 有访问这个 URL 的权限。当权限粒度需要细到“按钮级”时，这个设计就要重构——这是已知的边界。

**3. 日志表不做外键**
`t_log.username`、`t_access_log.username` 都存字符串而不是 `uid` 外键。原因：审计日志必须在用户被删除后仍然可读，外键会把“删用户”和“删日志”绑在一起。用字符串是冗余换独立。

**4. 教师删除用 `SET NULL`，学生删除用 `CASCADE`**
删教师不该删掉他开过的课（课程记录本身有价值），所以 `t_course.tid` 设为 `SET NULL`；删学生则应该连带清掉他的选课成绩，否则会留下孤儿记录。

## 索引情况

当前仅依赖主键与唯一约束（`t_user.username`），未额外建索引。在 9 张表、万级数据的课程设计规模下，分页查询与图表统计的响应都在毫秒级。若数据量上升到十万级，优先补的索引是：

- `t_sc(cid)`：`/chart/courseEnroll` 按课程统计选课人数会全表扫；
- `t_log(create_time)`：日志列表按时间倒序分页。
