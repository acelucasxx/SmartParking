#!/usr/bin/env bash
# 在服务器上执行：用 .env 中的密钥生成 emqx/emqx.conf。改了 EMQX_HOOK_TOKEN 后需重跑并重启 emqx 与 server。
set -euo pipefail
cd "$(dirname "$0")/.."

token="$(grep '^EMQX_HOOK_TOKEN=' .env | cut -d= -f2-)"
[[ -n "$token" ]] || { echo ".env 缺少 EMQX_HOOK_TOKEN" >&2; exit 1; }

umask 077
sed "s|@EMQX_HOOK_TOKEN@|${token}|g" emqx/emqx.conf.template > emqx/emqx.conf.tmp
# EMQX 容器内以 uid 1000 运行，需要能读取
chown 1000:1000 emqx/emqx.conf.tmp emqx/acl.conf
mv emqx/emqx.conf.tmp emqx/emqx.conf
echo "已生成 emqx/emqx.conf"
