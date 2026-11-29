#!/usr/bin/env bash
# 在服务器上执行：回滚到上一次部署的业务服务与后台管理端（deploy.sh 每次部署前保留一份）。
# 数据库迁移只增不改、不回退：新版本加的表和字段留在库里，旧版本忽略它们（Flyway 默认忽略库里较新的迁移）。
# 因此每次迁移都必须兼容上一版代码，见 docs/ops/runbook.md。只能回滚一步；再次执行会切回刚才的版本。
set -euo pipefail
cd "$(dirname "$0")/.."

[[ -f app/smartparking-server.jar.prev && -d admin-web.prev ]] || { echo "没有上一版可回滚" >&2; exit 1; }
echo "当前 $(cat REVISION 2>/dev/null || echo '?')，回滚到 $(cat REVISION.prev 2>/dev/null || echo '?')"

mv app/smartparking-server.jar app/smartparking-server.jar.swap
mv app/smartparking-server.jar.prev app/smartparking-server.jar
mv app/smartparking-server.jar.swap app/smartparking-server.jar.prev

mkdir -p admin-web.swap
cp -a admin-web/. admin-web.swap/
find admin-web -mindepth 1 -delete
cp -a admin-web.prev/. admin-web/
rm -rf admin-web.prev && mv admin-web.swap admin-web.prev

if [[ -f REVISION.prev ]]; then
  mv REVISION REVISION.swap 2>/dev/null || true
  mv REVISION.prev REVISION
  [[ -f REVISION.swap ]] && mv REVISION.swap REVISION.prev
fi

docker compose up -d --force-recreate --no-deps server
scripts/wait-healthy.sh
echo "已回滚到 $(cat REVISION 2>/dev/null || echo '?')"
