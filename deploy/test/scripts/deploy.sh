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
cp -R "$here/docker-compose.yml" "$here/.env.example" "$here/README.md" "$here/emqx" "$here/nginx" "$here/monitoring" "$here/scripts" "$stage/"
rm -f "$stage/monitoring/grafana/provisioning/alerting/wecom.yaml"
rm -f "$stage/emqx/emqx.conf"
cp "$repo/server/app/build/libs/smartparking-server.jar" "$stage/app/smartparking-server.jar.new"
cp -R "$repo/admin-web/dist/." "$stage/admin-web.new/"
rev="$(git -C "$repo" rev-parse --short HEAD)$(git -C "$repo" diff --quiet HEAD -- server admin-web deploy || echo -dirty)"
echo "$rev" > "$stage/REVISION.new"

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
mkdir -p app admin-web acme backup .deployed
chown 1000:1000 app
# 保留上一版 jar 与静态文件，scripts/rollback.sh 一步回滚
if [[ -f app/smartparking-server.jar ]]; then
  cp -p app/smartparking-server.jar app/smartparking-server.jar.prev
  rm -rf admin-web.prev && cp -a admin-web admin-web.prev
  [[ -f REVISION ]] && mv REVISION REVISION.prev
fi
mv REVISION.new REVISION
mv app/smartparking-server.jar.new app/smartparking-server.jar
find admin-web -mindepth 1 -delete
mv admin-web.new/* admin-web/ && rmdir admin-web.new
scripts/render.sh
scripts/cert.sh placeholder
scripts/install-timers.sh
docker compose up -d --remove-orphans
# 配置文件挂载进容器，内容变化不会触发重建：有变化时才重启对应服务（重启 EMQX 会让设备重连一次）
changed() {
  local sum mark=".deployed/\$(basename "\$1").sha256"
  sum="\$(sha256sum "\$1" | cut -c1-64)"
  [[ -f "\$mark" && "\$(cat "\$mark")" == "\$sum" ]] && return 1
  echo "\$sum" > "\$mark"
}
if changed nginx/default.conf.template; then docker compose restart nginx; fi
emqx_changed=false
if changed emqx/emqx.conf; then emqx_changed=true; fi
if changed emqx/acl.conf; then emqx_changed=true; fi
if \$emqx_changed; then docker compose restart emqx; fi
# 监控（INF-08）：配置目录有变化时重启对应服务
changed_dir() {
  local sum mark=".deployed/\$(echo "\$1" | tr / _).sha256"
  sum="\$(find "\$1" -type f | sort | xargs sha256sum | sha256sum | cut -c1-64)"
  [[ -f "\$mark" && "\$(cat "\$mark")" == "\$sum" ]] && return 1
  echo "\$sum" > "\$mark"
}
for svc in prometheus loki alloy grafana; do
  if changed_dir "monitoring/\$svc"; then docker compose restart "\$svc"; fi
done
scripts/cert.sh metrics
# 首次接入监控时还没有备份状态，补一次全量备份，免得“备份过期”误报
[[ -f monitoring/textfile/backup.prom ]] || scripts/backup.sh full
docker compose up -d --force-recreate --no-deps server
scripts/wait-healthy.sh
[[ -d letsencrypt/live ]] || scripts/cert.sh issue
echo "已部署 $rev"
REMOTE
