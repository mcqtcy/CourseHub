# 本地 Docker Compose 部署 CourseHub

目标：在装了 Docker 的本机一条命令拉起 MySQL + Spring Boot + Nginx，访问 `http://localhost`，不需要手工装 JDK/MySQL。

> 说明：交付这套文件的本机没有安装 Docker，因此这里只做了配置编写与静态检查，**没有在本机实际跑过容器**；首次在你机器上启动时，以实际日志为准。

## 启动

```bash
docker compose up -d --build
docker compose ps
```

启动后访问 <http://localhost>，默认账号：

- 管理员：`admin` / `123456`
- 学生：`20240001` / `123456`
- 教师：`T2024001` / `123456`

首次启动时 MySQL 会自动执行 `sql/course_sys.sql` 完成建库建表；数据存在名为 `mysql_data` 的 volume 里，`docker compose down` 不会删数据，只有 `down -v` 才会清空。

## 常用命令

```bash
docker compose logs -f app          # 看应用日志
docker compose logs -f mysql        # 看数据库初始化
docker compose restart app          # 改环境变量后重启应用
docker compose down                 # 停止，保留数据库
docker compose down -v              # 停止并清空数据库
```

## 环境变量

可在项目根目录新建 `.env`，或直接在当前 shell 设置：

| 变量 | 默认值 | 说明 |
|---|---|---|
| `MYSQL_ROOT_PASSWORD` | `root` | MySQL root 密码，也是应用连库密码；正式环境请改掉 |
| `HTTP_PORT` | `80` | Nginx 映射到宿主机的端口，80 被占用时改成 8080 等 |
| `CAPTCHA_ENABLED` | `true` | 是否开启登录验证码；本地演示想省一步可设 `false` |
| `OUTBOX_ENABLED` | `false` | 审批回调 outbox；单机演示默认关闭，避免回调地址不可达时产生重试日志 |

如果还要验证审批回调，需要另起 mock OA（`tools/mock_oa/MockOaServer.java`，端口 18080），把 `OUTBOX_ENABLED` 改成 `true`，并让应用能访问到 `http://host.docker.internal:18080/oa/enroll-callback`（Linux 下可加 `extra_hosts: host.docker.internal:host-gateway`）。

## 文件说明

- `Dockerfile`：多阶段构建，Maven 里打包，运行用 JRE 17，非 root 用户启动，带 `/login` 健康检查。
- `docker-compose.yml`：MySQL 8（带初始化 SQL + 健康检查）+ app + Nginx，app 只在容器网络内暴露 8080。
- `deploy/nginx.conf`：80 端口反向代理到 `app:8080`，把 `Host` / `X-Real-IP` / `X-Forwarded-*` 传给应用，请求体上限 20MB。
- `.dockerignore`：不把 `.git`、`target`、`tests`、本地脚本打进构建上下文。

## 常见问题

- **80 端口被占用**：`.env` 里写 `HTTP_PORT=8080`，访问 `http://localhost:8080`。
- **MySQL 初始化没成功**：看 `docker compose logs mysql`；如果是旧 volume 已经存在，`docker compose down -v` 后重来（会清空容器库）。
- **应用反复重启**：看 `docker compose logs app`，多数是数据库没起来或 `DB_URL` 被外部环境变量覆盖；本 compose 已在 `app.environment` 显式指定 `DB_URL`。
- **登录后静态资源/跳转异常**：确认 Nginx 配的是 `proxy_set_header Host $host;`，不要改成容器名。
- **没有公网 HTTPS**：这套只做本机 HTTP 演示；要上公网还需要域名、HTTPS 证书和服务器安全组，不要把它当成已经上线的部署。

## 边界

- 这是本地演示/课程项目部署，不是高可用生产架构：MySQL 单实例、没有备份与监控、没有 HTTPS。
- 压测数据仍看 `docs/testing/load-test-report.md`（2026-12-22 本机 200 并发前后对比），**不是**这套容器环境的性能测试。