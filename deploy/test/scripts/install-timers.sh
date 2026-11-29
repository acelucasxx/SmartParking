#!/usr/bin/env bash
# 在服务器上执行（每次部署都会调用，可重复执行）：注册 systemd 定时任务。
#   smartparking-cert     每天 03:40 检查证书，到期前 30 天内续期
#   smartparking-backup   每天 03:00 全量备份数据库
#   smartparking-binlog   每小时归档 binlog
# 查看：systemctl list-timers 'smartparking-*'；日志：journalctl -u smartparking-backup
set -euo pipefail
cd "$(dirname "$0")/.."
root="$PWD"

unit() {
  local name="$1" desc="$2" exec="$3" calendar="$4" delay="$5"
  cat > "/etc/systemd/system/${name}.service" <<UNIT
[Unit]
Description=SmartParking: ${desc}
After=docker.service
Requires=docker.service

[Service]
Type=oneshot
WorkingDirectory=${root}
ExecStart=${exec}
UNIT
  cat > "/etc/systemd/system/${name}.timer" <<UNIT
[Unit]
Description=SmartParking: ${desc}

[Timer]
OnCalendar=${calendar}
RandomizedDelaySec=${delay}
Persistent=true

[Install]
WantedBy=timers.target
UNIT
}

unit smartparking-cert "renew Let's Encrypt certificate" "${root}/scripts/cert.sh renew" "*-*-* 03:40:00" 30m
unit smartparking-backup "daily full database backup" "${root}/scripts/backup.sh full" "*-*-* 03:00:00" 0
unit smartparking-binlog "hourly binlog archive" "${root}/scripts/backup.sh binlog" "*-*-* *:15:00" 0

systemctl daemon-reload
systemctl enable --now smartparking-cert.timer smartparking-backup.timer smartparking-binlog.timer >/dev/null
