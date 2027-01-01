#!/usr/bin/env bash
# 统一 CI 入口：后端 H2 全量测试（含行为写入事务路径回归）+ 前端生产构建
# 用法：在仓库根目录执行 bash scripts/ci.sh
#   MVN_CMD        自定义 mvn 可执行文件（默认 mvn）
#   SKIP_NPM_CI=1  跳过 npm ci（本地已有 node_modules 时可加速）
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

MVN="${MVN_CMD:-mvn}"

echo "==> [1/2] 后端测试（内存 H2，含行为写入事务路径并发回归）"
( cd backend && "$MVN" -B -ntp test )

echo "==> [2/2] 前端构建"
(
  cd frontend
  if [ "${SKIP_NPM_CI:-0}" != "1" ]; then
    npm ci --no-audit --no-fund
  fi
  npm run build
)

echo "==> CI 通过：后端测试 + 前端构建"
