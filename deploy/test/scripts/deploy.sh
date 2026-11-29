#!/usr/bin/env bash
# 在本机执行：构建服务端 jar 与后台管理端，连同部署文件上传到服务器并滚动更新。
# 用法：scripts/deploy.sh [SSH 主机，默认 sp-test]
# 首次部署也是这一条：服务器没有 Docker 时执行 setup-host.sh，没有 .env 时生成，没有正式证书时签发。
set -euo pipefail
host="${1:-sp-test}"
domain="${DOMAIN:-spadm.hsait.net}"
remote=/opt/smartparking
here="$(cd "$(dirname "$0")/.." && pwd)"
repo="$(cd "$here/../.." && pwd)"

echo "== 构建服务端"
(cd "$repo/server" && ./gradlew -q :app:bootJar)
echo "== 构建后台管理端"
(cd "$repo/admin-web" && npm run -s build >/dev/null)

stage="$(mktemp -d)"
trap 'rm -rf "$stage"' EXIT
mkdir -p "$stage/app" "$stage/admin-web.new"
cp -R "$here/docker-compose.yml" "$here/.env.example" "$here/README.md" "$here/emqx" "$here/nginx" "$here/scripts" "$stage/"
rm -f "$stage/emqx/emqx.conf"
cp "$repo/server/app/build/libs/smartparking-server.jar" "$stage/app/smartparking-server.jar.new"
cp -R "$repo/admin-web/dist/." "$stage/admin-web.new/"
rev="$(git -C "$repo" rev-parse --short HEAD)$(git -C "$repo" diff --quiet HEAD -- server admin-web deploy || echo -dirty)"
echo "$rev" > "$stage/REVISION"

echo "== 上传到 $host:$remote（$rev）"
ssh "$host" "mkdir -p $remote"
# 只覆盖仓库里的文件；服务器上的 .env、emqx/emqx.conf、certs/、letsencrypt/ 不受影响
COPYFILE_DISABLE=1 tar --no-xattrs --no-mac-metadata -C "$stage" -czf - . | ssh "$host" "tar -C $remote -xzf - --no-same-owner"

ssh "$host" bash -s <<REMOTE
set -euo pipefail
cd $remote
command -v docker >/dev/null || scripts/setup-host.sh
scripts/init-env.sh $domain
REMOTE

echo "== 检查镜像"
"$here/scripts/push-images.sh" "$host"

ssh "$host" bash -s <<REMOTE
set -euo pipefail
cd $remote
mkdir -p app admin-web acme
chown 1000:1000 app
mv app/smartparking-server.jar.new app/smartparking-server.jar
find admin-web -mindepth 1 -delete
mv admin-web.new/* admin-web/ && rmdir admin-web.new
scripts/render.sh
scripts/cert.sh placeholder
docker compose up -d --remove-orphans
docker compose up -d --force-recreate --no-deps server
echo "== 等待业务服务就绪"
for i in \$(seq 1 60); do
  status=\$(docker inspect -f '{{.State.Health.Status}}' sp-server)
  [[ "\$status" == healthy ]] && break
  sleep 3
done
docker compose ps --format 'table {{.Service}}\t{{.Status}}'
[[ "\$status" == healthy ]] || { docker compose logs --tail 80 server; exit 1; }
[[ -d letsencrypt/live ]] || scripts/cert.sh issue
echo "已部署 $rev"
REMOTE
