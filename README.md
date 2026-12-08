<div align="center">

# CourseHub · 教务选课管理系统

基于 **Spring Boot 3 + MyBatis + Shiro** 的教学管理系统，覆盖课程、教师、学生、成绩与选课全流程

![Java](https://img.shields.io/badge/Java-17-orange?logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.2.0-6DB33F?logo=springboot&logoColor=white)
![MyBatis](https://img.shields.io/badge/MyBatis-3.0.3-DC382D)
![MySQL](https://img.shields.io/badge/MySQL-8.0-4479A1?logo=mysql&logoColor=white)
![Shiro](https://img.shields.io/badge/Shiro-2.0.2-9C6ADE)
![Thymeleaf](https://img.shields.io/badge/Thymeleaf-3.1-005F0F)
![License](https://img.shields.io/badge/License-MIT-3DA639)

</div>

---

## 📖 项目简介

CourseHub 是一个面向高校教务场景的课程管理系统。后端采用 Spring Boot 3 与 MyBatis，权限层使用 Shiro 并通过自定义过滤器实现**菜单级**访问控制，前端使用 Thymeleaf + jQuery + ECharts + zTree 服务端渲染。

系统围绕「**课程—学生—教师—成绩—选课**」五个核心实体建模，同时提供操作日志审计、Excel 数据导入导出与统计图表，用于教学场景中的日常排课、选课与成绩管理。

## ✨ 功能特性

| 模块 | 能力 |
|---|---|
| 用户与权限 | 登录 / 注册 / 图形验证码 / 登出；基于 Shiro 的认证与授权，**自定义 `MenuAuthorizationFilter` 按用户的菜单配置做请求级拦截** |
| 课程管理 | 课程列表分页、新增、修改、删除、Excel 导出 |
| 教师管理 | 教师信息 CRUD、分页查询、Excel 导出 |
| 学生管理 | 学生信息 CRUD、分页查询、Excel 导出 |
| 成绩管理 | 成绩录入、修改、按学生/课程查询、分页 |
| 选课管理 | 选课与退课、课程下拉联动、选课列表维护 |
| 课程推荐 | 基于课程热度（被选次数）推荐未选课程，使用 `@ResponseBody` 提供 JSON 接口 |
| 数据统计 | ECharts 图表展示各课程选课人数、成绩分数段分布 |
| 操作审计 | AOP 切面拦截全部 Controller，记录方法名、参数、操作人、时间；访问日志由 Filter 单独采集 |
| 数据导入导出 | 基于 Apache POI 的 Excel 导入/导出（日志、课程、学生、教师） |

## 🛠 技术栈

| 层次 | 选型 | 版本 |
|---|---|---|
| 运行环境 | JDK | 17 |
| 应用框架 | Spring Boot | 3.2.0 |
| Web 层 | Spring MVC + Thymeleaf | 3.1 |
| 持久层 | MyBatis + PageHelper | 3.0.3 / 1.4.7 |
| 数据库 | MySQL + Druid 连接池 | 8.x / 1.2.20 |
| 权限 | Apache Shiro | 2.0.2 |
| 切面 | Spring AOP | — |
| 工具 | Lombok、Apache POI、Log4j | 5.2.5 |
| 前端 | Thymeleaf、jQuery 3.6、ECharts、zTree | — |
| 构建 | Maven | — |

## 🏗 系统架构

```mermaid
flowchart LR
    A["浏览器<br/>Thymeleaf 页面"] -->|HTTP 请求| B["Shiro 过滤器链<br/>authc + menu"]
    B --> C["Controller<br/>参数校验 / 视图返回"]
    C --> D["Service<br/>业务逻辑"]
    D --> E["Mapper<br/>MyBatis XML"]
    E --> F[("MySQL<br/>course_sys")]
    C -.->|AOP 切面| G[("操作日志<br/>t_log")]
    B -.->|AccessLogFilter| H[("访问日志<br/>t_access_log")]
```

**权限设计**：`t_user` 保存账号与加盐 MD5 密码；`t_menu` 既是菜单树（`pid` 自关联），其 `url` 又作为权限标识；`t_user_menu` 维护用户与菜单的授权关系。`MenuAuthorizationFilter` 在请求进入 Controller 前校验当前用户是否有对应菜单权限，未授权统一跳转登录页。

## 🗄 数据库设计

数据库脚本：`sql/course_sys.sql`（建库 + 建表 + 初始数据）。**完整 ER 图、字段说明与设计取舍见 [docs/database.md](docs/database.md)。**

| 表名 | 说明 |
|---|---|
| `t_user` | 用户账号、加盐 MD5 密码、角色（0 普通 / 1 管理员） |
| `t_menu` | 菜单树，`pid` 自关联，`url` 兼作权限标识 |
| `t_user_menu` | 用户—菜单授权关系 |
| `t_teacher` | 教师信息 |
| `t_student` | 学生信息 |
| `t_course` | 课程信息 |
| `t_sc` | 选课与成绩关联表（学生 × 课程） |
| `t_log` | 操作日志（AOP 采集） |
| `t_access_log` | 访问日志（Filter 采集） |

## 🚀 快速开始

### 1. 环境要求

- JDK 17+
- Maven 3.6+
- MySQL 8.0+

### 2. 初始化数据库

```bash
mysql -uroot -p < sql/course_sys.sql
```

脚本会自动创建 `course_sys` 库、9 张表，并写入管理员账号与菜单数据。

### 3. 修改连接配置

编辑 `src/main/resources/application.yml`，按本机情况调整：

```yaml
spring:
  datasource:
    url: jdbc:mysql://localhost:3306/course_sys?useUnicode=true&characterEncoding=utf8&serverTimezone=GMT%2B8&useSSL=false&allowPublicKeyRetrieval=true
    username: root
    password: root
```

### 4. 启动

```bash
mvn spring-boot:run
```

内嵌 Tomcat 默认监听 **8080**，浏览器访问 <http://localhost:8080>。

### 5. 默认账号

| 账号 | 密码 | 角色 |
|---|---|---|
| `admin` | `123456` | 管理员 |

> 密码以「原文 + 盐值」做 MD5 后入库，盐值存于 `t_user.salt`。

## 📁 项目结构

```
CourseHub
├── pom.xml
├── sql/
│   └── course_sys.sql              # 建库、建表、初始数据
└── src/main/
    ├── java/jhx/design/springboot/
    │   ├── DesignApplication.java  # 启动类
    │   ├── aop/                    # LogAspect 操作日志切面
    │   ├── config/                 # ShiroConfig、UserRealm、
    │   │                           # MenuAuthorizationFilter、Druid 参数、Log4j 入库
    │   ├── controller/             # 用户、课程、教师、学生、成绩、选课、
    │   │                           # 推荐、图表、日志、验证码
    │   ├── entity/                 # 实体类
    │   ├── filter/                 # AccessLogFilter 访问日志
    │   ├── mapper/                 # MyBatis Mapper 接口
    │   ├── service/                # 业务接口
    │   │   └── impl/               # 业务实现
    │   └── util/                   # ExcelUtil（POI）、MD5Util
    └── resources/
        ├── application.yml
        ├── mapper/                 # MyBatis XML 映射
        ├── static/                 # jQuery、ECharts、zTree
        └── templates/              # Thymeleaf 页面（20 个）
```

## 🔌 主要接口

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/login`、`/register` | 登录 / 注册页 |
| POST | `/login`、`/register` | 登录 / 注册提交 |
| GET | `/captcha` | 图形验证码 |
| GET | `/home` | 首页 |
| GET | `/course/list` | 课程分页列表 |
| GET/POST | `/course/add`、`/course/update`、`/course/delete` | 课程增改删 |
| GET | `/course/export` | 课程 Excel 导出 |
| GET | `/student/list`、`/teacher/list` | 学生 / 教师列表 |
| GET | `/sc/list` | 选课列表 |
| GET | `/recommend/api?sid={sid}` | 按热度推荐课程（JSON） |
| GET | `/chart/courseEnroll` | 各课程选课人数 |
| GET | `/chart/scoreDistribution` | 成绩分数段分布 |
| GET | `/log/operationList`、`/log/accessList` | 操作日志 / 访问日志 |
| GET/POST | `/log/operationExport`、`/log/operationImport` | 日志 Excel 导出 / 导入 |

## 📚 进阶文档

| 文档 | 内容 |
|---|---|
| [docs/database.md](docs/database.md) | 9 张表的 ER 图、字段说明、4 处刻意取舍（联合主键选课、菜单即权限、日志不外键、两种删除策略）、索引现状与下一步 |
| [docs/auth-flow.md](docs/auth-flow.md) | 登录、权限校验、日志双通道三张时序图 + Excel 导入导出流程，含每个分支的代码落点 |

## ❓ 常见问题

**启动报 `Unknown database 'course_sys'`**
先执行建库脚本，再启动：`mysql -u root -p < sql/course_sys.sql`。

**登录一直提示验证码错误**
验证码存在 Session 里，**同一浏览器开多个登录页会互相覆盖**，只留一个标签页重试。另外确认没有禁用 Cookie。

**页面中文乱码**
三处都要是 `utf8mb4`：建库语句（脚本里已指定）、连接串（`characterEncoding=utf8&useUnicode=true`）、以及 `server.servlet.encoding.charset=UTF-8`。

**8080 被占用**
`application.yml` 里改 `server.port`，或启动时加 `--server.port=8081`。

**数据库账号密码在哪改**
`src/main/resources/application.yml` 的 `spring.datasource` 段，Druid 连接池参数同样在此处外置，未硬编码在 Java 里。

**Excel 导入报错**
导入文件必须和汇出的模板表头一致；不一致的行会被收集成错误清单返回页面上，不会整批失败。

## 📝 设计说明

- **为什么是单体**：课程设计规模，单机部署即可支撑；未引入微服务与分布式组件，避免过度设计。
- **权限为何自研过滤器**：Shiro 原生 `perms` 基于字符串通配，本系统希望「菜单即权限」，因此让 `t_menu.url` 直接承担权限标识，配合自定义 Filter 做前缀匹配校验，减少一次权限表维护。
- **日志双通道**：操作日志用 AOP 切面（业务语义、含参数），访问日志用 Filter（请求级、含 URI 与耗时），两者分开便于不同场景排查。
- **推荐策略**：按课程被选次数排序并排除已选课程，属于热度推荐，未使用协同过滤或模型。

## 📄 License

[MIT](LICENSE)
