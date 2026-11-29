#!/usr/bin/env bash
# 在服务器上执行一次（root）：关闭 SSH 密码登录，安装 Docker 与 compose 插件，设置时区与日志轮转，定时任务由 install-timers.sh 注册。
# 适用于 Alibaba Cloud Linux 4（发行版自带 moby 与 docker-compose-plugin）。
set -euo pipefail
cd "$(dirname "$0")/.."
root="$PWD"

timedatectl set-timezone Asia/Shanghai

# SSH 只允许密钥登录（执行本脚本本身就走的密钥，不会把自己锁在外面；阿里云控制台的远程连接仍可兜底）
sed -i -E 's/^#?PasswordAuthentication .*/PasswordAuthentication no/; s/^#?PermitRootLogin .*/PermitRootLogin prohibit-password/' /etc/ssh/sshd_config
sshd -t && systemctl reload sshd

if ! command -v docker >/dev/null; then
  dnf install -y moby docker-compose-plugin
fi

mkdir -p /etc/docker
if [[ ! -f /etc/docker/daemon.json ]]; then
  cat > /etc/docker/daemon.json <<JSON
{
  "log-driver": "json-file",
  "log-opts": { "max-size": "50m", "max-file": "5" },
  "live-restore": true
}
JSON
fi
systemctl enable --now docker
systemctl restart docker

docker version --format 'docker {{.Server.Version}}'
docker compose version
