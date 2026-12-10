# CourseHub

教务选课管理系统，Spring Boot 3 + MyBatis + Shiro，服务端渲染，没有前后端分离。

这套东西原来是《Java Web 应用开发》的课程设计，放在本地目录 `kcsj` 里，整理成仓库时才改名 CourseHub，代码没动。规模不大：47 个 Java 类、约 2400 行、9 张表、20 个页面，功能就是课程、教师、学生、成绩、选课五块常规增删改查，另外加了菜单级权限、操作日志、Excel 导入导出和两张 ECharts 统计图。

花时间最多的不是 CRUD，是权限。Shiro 自带的权限是字符串码（`perms["course:add"]` 这种），而课程设计的要求是"用户能看到哪些菜单，就只能访问哪些地址"。为了不额外维护一套权限码，我直接拿菜单表当权限表用，写了个过滤器按 URL 前缀匹配。这么做的代价写在下面了。

## 做了什么

| 模块 | 内容 |
|---|---|
| 登录注册 | 图形验证码、Shiro 认证、加盐 MD5 存密码 |
| 权限 | 自定义 `MenuAuthorizationFilter`，按 `t_menu.url` 做前缀匹配，菜单和权限共用一张表 |
| 课程 / 教师 / 学生 | 分页列表、增删改查、Excel 导出 |
| 成绩 | 录入、修改、按学生或课程查、分页 |
| 选课 | 选课退课、课程下拉联动、选课记录维护 |
| 课程推荐 | 按被选次数排序，推没选过的课，`@ResponseBody` 返回 JSON |
| 统计图 | 各课程选课人数、成绩分数段分布（ECharts） |
| 日志 | 操作日志走 AOP 切面，访问日志走 Filter，分两张表 |
| 导入导出 | Apache POI，日志、课程、学生、教师都能导 |

## 技术栈

JDK 17、Spring Boot 3.2.0、Spring MVC、Thymeleaf 3.1、MyBatis 3.0.3 + PageHelper 1.4.7、MySQL 8 + Druid 1.2.20、Shiro 2.0.2、Spring AOP、Lombok、Apache POI、Log4j，前端 jQuery 3.6 + ECharts + zTree，构建用 Maven。

## 一个请求会经过什么

```mermaid
flowchart LR
    A["浏览器<br/>Thymeleaf 页面"] -->|HTTP| B["Shiro 过滤器链<br/>authc + menu"]
    B --> C["Controller<br/>参数校验 / 返回视图"]
    C --> D["Service<br/>业务逻辑"]
    D --> E["Mapper<br/>MyBatis XML"]
    E --> F[("MySQL<br/>course_sys")]
    C -.->|AOP 切面| G[("操作日志<br/>t_log")]
    B -.->|AccessLogFilter| H[("访问日志<br/>t_access_log")]
```

权限这套是这样搭的：`t_user` 存账号和加盐 MD5 密码；`t_menu` 既是菜单树（`pid` 自关联），`url` 又直接当权限标识；`t_user_menu` 记谁被授权了哪些菜单。请求进 Controller 之前，`MenuAuthorizationFilter` 拿当前用户的菜单 URL 集合和请求路径做前缀匹配，不匹配就跳回登录页。

这样"加一条菜单"和"给一个角色开一个权限"是同一个动作，少维护一张表。代价是权限粒度只到页面和接口，做不到按钮级——真要细到按钮，这套设计得重做。

## 数据库

脚本是 `sql/course_sys.sql`，建库、建表、初始数据都在里面。ER 图、字段说明和当时的设计考虑在 [docs/database.md](docs/database.md)。

| 表 | 说明 |
|---|---|
| `t_user` | 账号、加盐 MD5 密码、角色（0 普通 / 1 管理员） |
| `t_menu` | 菜单树，`pid` 自关联，`url` 兼作权限标识 |
| `t_user_menu` | 用户和菜单的授权关系 |
| `t_teacher` / `t_student` | 教师、学生档案 |
| `t_course` | 课程，`tid` 关联授课教师 |
| `t_sc` | 选课与成绩，联合主键 `(sid, cid)` |
| `t_log` | 操作日志，AOP 写入 |
| `t_access_log` | 访问日志，Filter 写入 |

## 本地跑起来

环境：JDK 17+、Maven 3.6+、MySQL 8.0+。

```bash
# 1. 建库
mysql -uroot -p < sql/course_sys.sql

# 2. 改 application.yml 里的 datasource（默认 root/root，端口 3306）

# 3. 启动
mvn spring-boot:run
```

内嵌 Tomcat 监听 8080，访问 <http://localhost:8080>。默认账号 `admin` / `123456`。

密码是 `MD5(明文 + salt)`，盐存在 `t_user.salt` 里，每个用户不一样，所以同一个密码在库里密文也不同。

## 目录

```
CourseHub
├── pom.xml
├── sql/course_sys.sql                    # 建库建表 + 初始数据
└── src/main/
    ├── java/jhx/design/springboot/
    │   ├── DesignApplication.java
    │   ├── aop/                          # LogAspect
    │   ├── config/                       # ShiroConfig、UserRealm、MenuAuthorizationFilter、Druid
    │   ├── controller/                   # 用户、课程、教师、学生、成绩、选课、推荐、图表、日志
    │   ├── entity/  mapper/  service/
    │   ├── filter/                       # AccessLogFilter
    │   └── util/                         # ExcelUtil、MD5Util
    └── resources/
        ├── application.yml
        ├── mapper/                       # MyBatis XML
        ├── static/                       # jQuery、ECharts、zTree
        └── templates/                    # Thymeleaf 页面，20 个
```

## 接口

基本都是页面跳转，只有推荐和图表返回 JSON。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET / POST | `/login`、`/register` | 登录、注册 |
| GET | `/captcha` | 图形验证码 |
| GET | `/home` | 首页 |
| GET | `/course/list` | 课程分页列表 |
| GET / POST | `/course/add`、`/course/update`、`/course/delete` | 课程增改删 |
| GET | `/course/export` | 导出 Excel |
| GET | `/student/list`、`/teacher/list` | 学生、教师列表 |
| GET | `/sc/list` | 选课列表 |
| GET | `/recommend/api?sid={sid}` | 按热度推荐课程（JSON） |
| GET | `/chart/courseEnroll`、`/chart/scoreDistribution` | 选课人数、成绩分布 |
| GET | `/chart/dashboard` | 数据看板（汇总上面两个接口，一屏展示） |
| GET | `/log/operationList`、`/log/accessList` | 操作日志、访问日志 |
| GET / POST | `/log/operationExport`、`/log/operationImport` | 日志导出、导入 |

## 另外两篇

- [docs/database.md](docs/database.md)：9 张表的 ER 图、字段、四处设计上的取舍（联合主键、菜单即权限、日志不设外键、删除策略）
- [docs/auth-flow.md](docs/auth-flow.md)：登录、权限校验、日志采集三张时序图，加 Excel 导入导出的流程，每个分支都能对上代码

## 常见问题

**启动报 `Unknown database 'course_sys'`**
库还没建，先跑 `mysql -u root -p < sql/course_sys.sql`。

**一直提示验证码错误**
验证码存在 Session 里，同一个浏览器开两个登录页会互相覆盖，关掉多余的标签页再试。另外看看 Cookie 有没有被拦。

**中文乱码**
三处都要是 utf8mb4：建库语句、连接串（`characterEncoding=utf8&useUnicode=true`）、`server.servlet.encoding.charset=UTF-8`。

**8080 被占用**
改 `application.yml` 里的 `server.port`，或者启动时加 `--server.port=8081`。

**数据库账号密码在哪改**
`src/main/resources/application.yml` 的 `spring.datasource` 段，Druid 参数也外置在这里，Java 里没写死。

**Excel 导入报错**
表头必须和导出的模板一致。不一致的行会被收集成错误清单返回到页面，不会整批失败。

## 几个说明，包括没做好的地方

- 为什么是单体：课设规模，单机跑就够了，上微服务纯属给自己加活。
- 权限为什么自己写过滤器：想让"菜单即权限"，就用 `t_menu.url` 当权限标识，省一次权限表维护；粒度到不了按钮级，这是明确的短板。
- 日志为什么两条通道：操作日志要业务语义（谁改了哪条成绩），只能从方法参数里拿；访问日志要 IP、耗时、URI，只有 Filter 拿得到。混一张表会出现一半字段为空。
- 密码用 MD5 + salt 是课程设计时期的做法，按现在的标准应该换 BCrypt 或 Argon2。知道该换，没换，因为要动存量数据和登录逻辑。
- 没做过压力测试。"万级数据分页是毫秒级"是本地试出来的感受，不是测出来的数。索引也只建了主键和 `t_user.username`，数据量真上去，`t_sc(cid)` 和 `t_log(create_time)` 得补。

## License

MIT

<sub>文档整理过程中有 AI 工具（WorkBuddy / TRAE）辅助，表结构与类名均对照代码核对过。</sub>
