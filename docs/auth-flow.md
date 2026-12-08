# 核心流程

三张时序图分别对应登录、权限校验、日志采集。所有分支都以实际代码为准，涉及类名可在 `src/main/java/jhx/design/springboot/` 下对照。

## 关键类

| 类 | 位置 | 职责 |
|---|---|---|
| `ShiroConfig` | `config/` | 注册 `UserRealm`、`menu` 过滤器，定义 URL 过滤链 |
| `UserRealm` | `config/` | 从 `t_user` 取账号，校验加盐 MD5 密码 |
| `MenuAuthorizationFilter` | `config/` | 菜单级权限校验（`t_menu.url` 前缀匹配） |
| `LogAspect` | `aop/` | 切 Controller，写操作日志 |
| `AccessLogFilter` | `filter/` | 请求级日志，写访问日志 |
| `MD5Util` | `util/` | `MD5(明文 + salt)` |

## 一、登录

```mermaid
sequenceDiagram
    autonumber
    participant B as 浏览器
    participant C as UserController
    participant S as Shiro Subject
    participant R as UserRealm
    participant M as UserMapper
    participant DB as MySQL

    B->>C: GET /login（页面）
    C-->>B: 渲染登录页
    B->>C: GET /captcha
    C-->>B: 图片流 + 验证码写入 Session

    B->>C: POST /login（用户名/密码/验证码）
    C->>C: 比对 Session 中的验证码
    alt 验证码不符
        C-->>B: 回到登录页 + 错误提示
    else 验证码正确
        C->>S: login(UsernamePasswordToken)
        S->>R: doGetAuthenticationInfo(token)
        R->>M: selectByUsername
        M->>DB: SELECT ... FROM t_user
        DB-->>M: 用户行（含 salt / password）
        M-->>R: User
        R->>R: MD5(明文 + salt) 与库中密码比对
        alt 密码不符
            R-->>S: 抛 AuthenticationException
            S-->>C: 登录失败
            C-->>B: 错误提示
        else 密码正确
            R-->>S: 返回认证信息
            S-->>C: 登录成功
            C->>C: 按 uid 查 t_user_menu → t_menu 建菜单树，存入 Session
            C-->>B: 302 跳转 /home
        end
    end
```

要点：

- **验证码先于密码校验**，避免密码被脚本暴力尝试；
- 密码不存明文也不存裸 MD5，而是 `MD5(明文 + 每用户独立 salt)`。盐值随用户行一起存，因此**两个用户用同一个密码，库里的密文也不同**；
- 菜单树在登录时一次算好放 Session，后续每次请求直接读，不再查库。

## 二、权限校验

```mermaid
sequenceDiagram
    autonumber
    participant B as 浏览器
    participant F1 as Shiro authc
    participant F2 as MenuAuthorizationFilter
    participant SS as Session
    participant C as Controller

    B->>F1: 请求 /course/list
    alt 未登录
        F1-->>B: 302 → /login
    else 已登录
        F1->>F2: 放行到 menu 过滤器
        F2->>SS: 取当前用户菜单 url 集合
        SS-->>F2: ["/home","/course/list","/student/list",...]
        F2->>F2: requestURI 与菜单 url 做前缀匹配
        alt 命中
            F2->>C: 放行
            C-->>B: 200 正常渲染
        else 未命中
            F2-->>B: 302 → /login（无权限）
        end
    end
```

要点：

- `ShiroConfig` 里的过滤链是 `/ **` → `authc,menu`，`/login`、`/register`、`/captcha`、静态资源走 `anon`；
- `authc` 管“有没有登录”，`menu` 管“能不能访问这个地址”；
- **用前缀匹配而不是精确匹配**，是为了让 `/course/update?id=3`、`/course/delete?id=3` 这类带参数的地址能被 `/course/list` 之外的菜单项统一管住；
- 这套做法的代价写在 [database.md](database.md) 里：权限粒度只能到“页面/接口”，做不到按钮级。

## 三、日志双通道

```mermaid
sequenceDiagram
    autonumber
    participant B as 浏览器
    participant AF as AccessLogFilter
    participant LA as LogAspect
    participant C as Controller
    participant DB as MySQL

    B->>AF: 任意请求
    AF->>AF: 记录开始时间
    AF->>LA: 进入 Controller 调用
    LA->>C: proceed()
    C-->>LA: 返回视图/JSON
    LA->>LA: 取当前用户、类名.方法名、入参
    LA->>DB: INSERT INTO t_log
    LA-->>AF: 返回结果
    AF->>AF: 计算耗时，取 URI/Method/IP
    AF->>DB: INSERT INTO t_access_log
    AF-->>B: 响应
```

两条通道的差别：

| | `t_log`（AOP） | `t_access_log`（Filter） |
|---|---|---|
| 触发点 | 方法调用，**只覆盖 Controller** | 请求进入，**覆盖所有路径** |
| 记什么 | 谁、做了什么业务操作、入参快照 | 谁、访问了哪个地址、耗时、IP |
| 用途 | 追“谁改了成绩” | 追“这个接口为什么慢/被谁刷” |
| 失败时 | 异常也会走切面（可记录失败操作） | 只要请求进来就记，包括 404 |

**为什么不用一套**：操作日志需要业务语义（“修改了 3 号学生的成绩”），只能从方法参数里拿；访问日志需要请求级信息（IP、耗时、URI），只有 Filter 拿得到。混在一张表里会让字段一半为空，查的时候还要判空。

## 四、Excel 导入导出

`ExcelUtil` + Apache POI，课程/学生/教师/成绩/日志五处复用同一套工具：

- 导出：`Controller` 查列表 → `ExcelUtil.write(...)` 写 `Workbook` → `response` 输出流，文件名带时间戳；
- 导入：`MultipartFile` → `ExcelUtil.read(...)` 逐行解析 → 失败行收集成错误清单返回给页面，**不做“一行失败整批回滚”**，因为课设场景下用户更希望看到哪几行有问题、改完再传。
