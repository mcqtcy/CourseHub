#!/usr/bin/env bash
# CourseHub 一键启动脚本（Linux / macOS / WSL；Windows 用 IDEA 或 mvn spring-boot:run）
# 依赖：本机 JDK 17+、Maven，且 MySQL 3306 已启动、course_sys 库已建好
set -e
cd "$(dirname "$0")"

echo "==> 检查 Java"
java -version 2>&1 | head -1

echo "==> 检查 Maven"
mvn -version 2>&1 | head -1

echo "==> 检查 MySQL 3306（本机）"
if command -v nc >/dev/null 2>&1; then
  if nc -z 127.0.0.1 3306; then
    echo "    MySQL 3306 已就绪"
  else
    echo "    警告：3306 未连通，请先启动 MySQL 并确认 course_sys 库已建好"
  fi
fi

echo "==> 数据库：可用 DB_URL / DB_USER / DB_PASS 环境变量覆盖（默认 root/root@localhost:3306）"
echo "    首次运行需先建库并导入 sql/course_sys.sql"
echo "==> 启动 Spring Boot（DesignApplication），端口 8080"
echo "    浏览器打开 http://localhost:8080/  ；看板 http://localhost:8080/dashboard.html"
echo "    停止按 Ctrl+C"
if mvn -o -q dependency:resolve >/dev/null 2>&1; then
  exec mvn -o spring-boot:run
else
  echo "    本地 Maven 缓存不全，改为联网拉依赖"
  exec mvn spring-boot:run
fi
