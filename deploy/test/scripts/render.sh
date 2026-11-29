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

# 告警通知（INF-08）：设置了企业微信群机器人地址才启用。地址写进只有 Grafana（uid 472）能读的文件，仓库里只有模板
mkdir -p monitoring/textfile
# 本脚本 umask 为 077；node-exporter 以 nobody 运行，要能读这个目录
chmod 755 monitoring/textfile
webhook="$(grep '^WECOM_WEBHOOK_URL=' .env | cut -d= -f2- || true)"
target=monitoring/grafana/provisioning/alerting/wecom.yaml
if [[ -n "$webhook" ]]; then
  [[ "$webhook" =~ ^https://qyapi\.weixin\.qq\.com/ ]] || { echo "WECOM_WEBHOOK_URL 应以 https://qyapi.weixin.qq.com/ 开头" >&2; exit 1; }
  sed "s|@WECOM_WEBHOOK_URL@|${webhook}|" monitoring/grafana/alerting-templates/wecom.yaml > "$target.tmp"
  chown 472:472 "$target.tmp"
  mv "$target.tmp" "$target"
  echo "告警通知：企业微信群"
else
  rm -f "$target"
  echo "告警通知：未配置（.env 的 WECOM_WEBHOOK_URL 为空），告警只在 Grafana 里可见"
fi
