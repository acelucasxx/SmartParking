#!/usr/bin/env bash
# 在服务器上执行：等待业务服务健康检查通过（最多 3 分钟），失败时打印最近日志并返回非零。
set -euo pipefail
cd "$(dirname "$0")/.."
echo "== 等待业务服务就绪"
status=starting
for _ in $(seq 1 60); do
  status="$(docker inspect -f '{{.State.Health.Status}}' sp-server)"
  [[ "$status" == healthy ]] && break
  sleep 3
done
docker compose ps --format 'table {{.Service}}\t{{.Status}}'
[[ "$status" == healthy ]] || { docker compose logs --tail 80 server; exit 1; }
