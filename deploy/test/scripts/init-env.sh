#!/usr/bin/env bash
# 在服务器上执行：首次部署时生成 .env（随机密码与密钥）。已存在时只补上后来新增的变量，已有的值一律不动，避免覆盖密钥导致数据无法解密。
set -euo pipefail
cd "$(dirname "$0")/.."

rand() { openssl rand -base64 48 | tr -d '/+=\n' | cut -c1-"$1"; }

if [[ -f .env ]]; then
  # 后续任务新增的变量：已有 .env 里缺少时补上，已有的值一律不动
  add() { grep -q "^$1=" .env || { echo "$1=$2" >> .env; echo ".env 补充 $1"; }; }
  add GRAFANA_ADMIN_PASSWORD "$(rand 24)"
  add WECOM_WEBHOOK_URL ""
  exit 0
fi

domain="${1:?用法：init-env.sh <域名> [邮箱]}"
email="${2:-}"

umask 077
cat > .env <<ENV
DOMAIN=${domain}
ACME_EMAIL=${email}
MYSQL_ROOT_PASSWORD=$(rand 32)
MYSQL_PASSWORD=$(rand 32)
REDIS_PASSWORD=$(rand 32)
EMQX_COOKIE=$(rand 32)
EMQX_DASHBOARD_PASSWORD=$(rand 24)
MQTT_SERVER_PASSWORD=$(rand 32)
EMQX_HOOK_TOKEN=$(rand 40)
DEVICE_SECRET_KEY=$(rand 48)
USER_DATA_KEY=$(rand 48)
DEVICE_ACTIVATE_KEY=$(rand 48)
DEVICE_QR_URL_TEMPLATE=https://smartparking.invalid/bind?sn={sn}
ADMIN_BOOTSTRAP_PASSWORD=Sp$(rand 20)1
WECHAT_MODE=mock
WECHAT_APP_ID=
WECHAT_APP_SECRET=
GRAFANA_ADMIN_PASSWORD=$(rand 24)
WECOM_WEBHOOK_URL=
ENV
echo "已生成 .env（权限 600）。请备份到安全的地方：密钥丢失后手机号与激活码无法恢复。"
