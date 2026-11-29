#!/usr/bin/env bash
# 在本机执行：服务器访问不了 Docker Hub，在本机拉取 linux/amd64 镜像，经 SSH 导入服务器。
# 只在首次部署或升级镜像版本时需要。用法：scripts/push-images.sh [SSH 主机，默认 sp-test]
set -euo pipefail
host="${1:-sp-test}"
here="$(cd "$(dirname "$0")/.." && pwd)"
images=(
  mysql:8.4.13
  smartparking/mysql-tools:8.4.13
  redis:7.4-alpine
  emqx/emqx:5.8.6
  eclipse-temurin:17-jre
  nginx:1.27-alpine
  certbot/certbot:v3.1.0
  prom/prometheus:v3.2.1
  prom/node-exporter:v1.9.0
  grafana/loki:3.4.2
  grafana/alloy:v1.7.1
  grafana/grafana:11.5.2
)

missing=()
for image in "${images[@]}"; do
  if ssh "$host" docker image inspect "$image" >/dev/null 2>&1; then
    echo "服务器已有 $image"
  else
    missing+=("$image")
  fi
done
[[ ${#missing[@]} -gt 0 ]] || exit 0

for image in "${missing[@]}"; do
  if [[ "$image" == smartparking/* ]]; then
    # 自建镜像：在本机构建
    dir="${image#smartparking/}"
    docker build -q --platform linux/amd64 -t "$image" "$here/${dir%%:*}" >/dev/null
  else
    docker pull -q --platform linux/amd64 "$image"
  fi
done
echo "上传 ${missing[*]}"
docker save --platform linux/amd64 "${missing[@]}" | gzip -1 | ssh "$host" 'gunzip | docker load'
