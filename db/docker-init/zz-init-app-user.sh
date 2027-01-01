#!/bin/bash
# MySQL 容器首次初始化时由 docker-entrypoint-initdb.d 执行（按文件名顺序，位于 init-mysql.sql 之后）。
# 作用：创建/同步应用最小权限账号——仅对业务库拥有 SELECT / INSERT / UPDATE / DELETE，
# 无 DDL、无 mysql 库权限；root 仅用于初始化与维护，不写入应用配置。
#
# 环境变量（由 docker-compose.yml 传入）：
#   MYSQL_ROOT_PASSWORD  必填，容器内可用
#   MYSQL_DATABASE       默认 kaoyan
#   KAOYAN_DB_USER       默认 kaoyan
#   KAOYAN_DB_PASSWORD   必填，应用账号口令
set -e

DB_NAME="${MYSQL_DATABASE:-kaoyan}"
DB_USER="${KAOYAN_DB_USER:-kaoyan}"
DB_PASS="${KAOYAN_DB_PASSWORD:-}"

if [ -z "${MYSQL_ROOT_PASSWORD:-}" ]; then
  echo "[init-app-user] 缺少 MYSQL_ROOT_PASSWORD" >&2
  exit 1
fi
if [ -z "$DB_PASS" ]; then
  echo "[init-app-user] 缺少 KAOYAN_DB_PASSWORD（应用账号口令）" >&2
  exit 1
fi

# 账号/库名仅允许字母、数字、下划线；口令拒绝单引号与反斜杠，避免拼 SQL 时被注入或截断
case "$DB_USER" in
  ''|*[!A-Za-z0-9_]*) echo "[init-app-user] KAOYAN_DB_USER 仅允许字母、数字、下划线" >&2; exit 1 ;;
esac
case "$DB_NAME" in
  ''|*[!A-Za-z0-9_]*) echo "[init-app-user] MYSQL_DATABASE 仅允许字母、数字、下划线" >&2; exit 1 ;;
esac
case "$DB_PASS" in
  *[\'\\]*) echo "[init-app-user] KAOYAN_DB_PASSWORD 不能包含单引号或反斜杠" >&2; exit 1 ;;
esac

mysql -uroot -p"${MYSQL_ROOT_PASSWORD}" <<SQL
CREATE USER IF NOT EXISTS '${DB_USER}'@'%' IDENTIFIED BY '${DB_PASS}';
ALTER USER '${DB_USER}'@'%' IDENTIFIED BY '${DB_PASS}';
GRANT SELECT, INSERT, UPDATE, DELETE ON \`${DB_NAME}\`.* TO '${DB_USER}'@'%';
FLUSH PRIVILEGES;
SQL

echo "[init-app-user] 应用账号 ${DB_USER} 就绪：仅 ${DB_NAME}.* 的 SELECT/INSERT/UPDATE/DELETE"
