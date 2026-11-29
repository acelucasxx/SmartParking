#!/usr/bin/env bash
# 在服务器上执行：签发或续期 Let's Encrypt 证书（HTTP-01，经 Nginx 的 /.well-known/acme-challenge/），
# 复制到 certs/ 供 Nginx 与 EMQX 共用。证书有变化时重载 Nginx、重启 EMQX（设备会自动重连）。
#   scripts/cert.sh placeholder  还没有证书时生成临时自签证书，让 Nginx 能先启动
#   scripts/cert.sh issue        首次签发
#   scripts/cert.sh renew        续期（每天由 systemd 定时器执行，到期前 30 天内才会真正续期）
#   scripts/cert.sh metrics      把当前证书的到期时间写给监控（INF-08），renew / issue 之后也会执行
set -euo pipefail
cd "$(dirname "$0")/.."

CERTBOT_IMAGE=certbot/certbot:v3.1.0
domain="$(grep '^DOMAIN=' .env | cut -d= -f2-)"
email="$(grep '^ACME_EMAIL=' .env | cut -d= -f2- || true)"
mkdir -p certs acme letsencrypt

install_certs() {
  local live="letsencrypt/live/${domain}"
  if [[ -f certs/fullchain.pem ]] && cmp -s "${live}/fullchain.pem" certs/fullchain.pem; then
    echo "证书未变化"
    return
  fi
  install -m 644 -o 1000 -g 1000 "${live}/fullchain.pem" certs/fullchain.pem
  install -m 600 -o 1000 -g 1000 "${live}/privkey.pem" certs/privkey.pem
  docker compose exec -T nginx nginx -s reload
  docker compose restart emqx
  echo "已更新证书并重载 Nginx、重启 EMQX"
}

# 证书到期时间写给 node-exporter 的 textfile 采集，剩余不到 14 天即告警
metrics() {
  [[ -f certs/fullchain.pem ]] || return 0
  local end dir=monitoring/textfile
  end="$(date -d "$(openssl x509 -enddate -noout -in certs/fullchain.pem | cut -d= -f2)" +%s)"
  mkdir -p "$dir"
  printf '# HELP smartparking_cert_expiry_timestamp_seconds 当前证书的到期时间\n# TYPE smartparking_cert_expiry_timestamp_seconds gauge\nsmartparking_cert_expiry_timestamp_seconds %s\n' \
    "$end" > "$dir/cert.prom.tmp"
  chmod 644 "$dir/cert.prom.tmp"
  mv "$dir/cert.prom.tmp" "$dir/cert.prom"
}

certbot() {
  docker run --rm \
    -v "$PWD/letsencrypt:/etc/letsencrypt" \
    -v "$PWD/acme:/var/www/acme" \
    "$CERTBOT_IMAGE" "$@"
}

case "${1:-}" in
  placeholder)
    if [[ ! -f certs/fullchain.pem ]]; then
      openssl req -x509 -nodes -newkey rsa:2048 -days 7 -subj "/CN=${domain}" \
        -keyout certs/privkey.pem -out certs/fullchain.pem 2>/dev/null
      chown 1000:1000 certs/*.pem
      chmod 600 certs/privkey.pem
      echo "已生成临时自签证书"
    fi
    ;;
  issue)
    args=(certonly --webroot -w /var/www/acme -d "$domain" --agree-tos --non-interactive --key-type ecdsa)
    if [[ -n "$email" ]]; then args+=(--email "$email"); else args+=(--register-unsafely-without-email); fi
    certbot "${args[@]}"
    install_certs
    metrics
    ;;
  renew)
    certbot renew --quiet
    install_certs
    metrics
    ;;
  metrics)
    metrics
    ;;
  *)
    echo "用法：cert.sh placeholder|issue|renew|metrics" >&2
    exit 1
    ;;
esac
