# 测试 / 预发环境（INF-06）

一台服务器运行全部服务，用 Docker Compose 管理。生产环境用同一套文件，部署方案、发布、备份恢复、回滚见 [上线手册](../../docs/ops/runbook.md)（INF-07）。

| 项 | 值 |
| --- | --- |
| 服务器 | `121.196.45.113`，Alibaba Cloud Linux 4，4 核 8 GB，80 GB |
| 域名 | `spadm.hsait.net`（已备案），Let's Encrypt 证书，自动续期 |
| 部署目录 | `/opt/smartparking` |
| SSH | 只允许密钥登录，本机别名 `sp-test`（见下文“本机准备”） |

## 访问地址

| 用途 | 地址 |
| --- | --- |
| 后台管理端 | <https://spadm.hsait.net/> |
| 小程序接口 | `https://spadm.hsait.net/api/app` |
| 后台接口 | `https://spadm.hsait.net/api/admin` |
| 设备接入（MQTT over TLS） | `ssl://spadm.hsait.net:8883` |
| EMQX 控制台 | 只绑定服务器本机，经 SSH 隧道访问，见“运维” |
| MySQL | 只绑定服务器本机，经 SSH 隧道访问 |

## 组成

```text
           443 / 80                             8883 (TLS)
              │                                     │
         ┌────▼────┐   /api/   ┌──────────┐   ┌────▼────┐
 浏览器 → │  nginx  ├──────────►│  server  │◄──┤  emqx   │ ← 设备
 小程序   │ 静态文件 │           │ (jar)    ├──►│ 1883 内网│
         └─────────┘           └─┬──────┬─┘   └─────────┘
                                 │      │   认证 / 连接事件回调 server:8080/internal/emqx/*
                            ┌────▼─┐ ┌──▼───┐
                            │mysql │ │redis │
                            └──────┘ └──────┘
```

| 服务 | 镜像 | 对外端口 | 说明 |
| --- | --- | --- | --- |
| nginx | `nginx:1.27-alpine` | 80、443 | 后台管理端静态文件；只转发 `/api/`，`/internal/`、`/actuator/` 不对外；按 IP 限流（上线手册第 8 节）；80 只用于证书签发与跳转 HTTPS |
| server | `eclipse-temurin:17-jre` | 无 | 直接运行上传的 `app/smartparking-server.jar`，profile `deploy`（[application-deploy.yml](../../server/app/src/main/resources/application-deploy.yml)），以 uid 1000 运行 |
| emqx | `emqx/emqx:5.8.6` | 8883 | 设备只能从 8883（TLS）接入；1883 只给容器内网的业务服务用；WebSocket 关闭。认证、主题权限、连接事件与本地环境一致 |
| mysql | `mysql:8.4.13` | 无（本机 3306） | 数据在卷 `smartparking_mysql-data`；binlog 保留 8 天 |
| redis | `redis:7.4-alpine` | 无 | AOF 持久化 |
| 监控 | Prometheus、node-exporter、Loki、Alloy、Grafana | 无（Grafana 本机 3000） | 看板、日志检索、告警到企业微信群，见 [monitoring/README.md](monitoring/README.md)（INF-08） |
| mysql-tools | `smartparking/mysql-tools:8.4.13` | — | 只在恢复时临时运行：官方镜像没有 `mysqlbinlog`，由 [mysql-tools/Dockerfile](mysql-tools/Dockerfile) 在本机构建 |

安全组只需放行 22、80、443、8883。

## 部署

在本机仓库的 `deploy/test` 目录执行，首次部署和日常更新都是这一条：

```bash
scripts/deploy.sh
```

它会：

1. 在本机构建服务端 jar 与后台管理端；
2. 上传部署文件、jar、静态文件到 `/opt/smartparking`（服务器上的 `.env`、`emqx/emqx.conf`、`certs/`、`letsencrypt/` 不会被覆盖）；
3. 服务器没有 Docker 时执行 `scripts/setup-host.sh`（关闭 SSH 密码登录、安装 Docker、设置时区与日志轮转）；
4. 没有 `.env` 时执行 `scripts/init-env.sh` 生成随机密码与密钥；
5. 服务器缺少镜像时执行 `scripts/push-images.sh`：服务器访问不了 Docker Hub，由本机拉取 `linux/amd64` 镜像（自建的 `mysql-tools` 在本机构建）经 SSH 导入；
6. 注册定时任务（`scripts/install-timers.sh`）：证书续期、每日全量备份、每小时 binlog 归档；
7. 保留上一版 jar 与静态文件（供 `scripts/rollback.sh` 回滚），生成 `emqx/emqx.conf`，启动全部服务；Nginx、EMQX 配置有变化时才重启它们；重建 server 并等待健康检查通过；
8. 还没有正式证书时签发 Let's Encrypt 证书。

回滚到上一次部署：

```bash
ssh sp-test 'cd /opt/smartparking && scripts/rollback.sh'
```

当前部署的版本：

```bash
ssh sp-test cat /opt/smartparking/REVISION
```

## 本机准备

SSH 只允许密钥登录。本机 `~/.ssh/config`：

```text
Host sp-test
  HostName 121.196.45.113
  User root
  IdentityFile ~/.ssh/smartparking
  IdentitiesOnly yes
```

另外需要 Docker（拉取镜像）、JDK 17、Node（构建）。

## 密码与密钥

全部在服务器的 `/opt/smartparking/.env`（权限 600），首次部署时随机生成，不进仓库，变量说明见 [.env.example](.env.example)。

- **`.env` 要另外备份**：`USER_DATA_KEY` 丢失后已存手机号无法解密，`DEVICE_ACTIVATE_KEY` 丢失后已导入设备的激活码全部失效，`DEVICE_SECRET_KEY` 更换后所有设备都要重新烧录。
- 后台初始超级管理员 `admin` 的临时密码是 `ADMIN_BOOTSTRAP_PASSWORD`，首次登录必须修改：

  ```bash
  ssh sp-test grep ADMIN_BOOTSTRAP_PASSWORD /opt/smartparking/.env
  ```

- 小程序资质（EXT-10）下来前 `WECHAT_MODE=mock`：任何 `wx.login` 的 code 都能登录。拿到 AppID 后改为 `real` 并填 `WECHAT_APP_ID`、`WECHAT_APP_SECRET`，然后：

  ```bash
  ssh sp-test 'cd /opt/smartparking && docker compose up -d server'
  ```

## 证书

`scripts/cert.sh` 用 certbot 经 Nginx 的 `/.well-known/acme-challenge/` 签发，复制到 `certs/` 供 Nginx 与 EMQX 共用。定时器 `smartparking-cert.timer` 每天检查一次，到期前 30 天内续期，续期后重载 Nginx、重启 EMQX（设备会自动重连）。

```bash
ssh sp-test systemctl list-timers smartparking-cert.timer
```

设备侧信任 Let's Encrypt 根证书 ISRG Root X1；模组是否内置该根证书待 EXT-06 确认。

## 运维

```bash
ssh sp-test 'cd /opt/smartparking && docker compose ps'
```

```bash
ssh sp-test 'cd /opt/smartparking && docker compose logs -f --tail 200 server'
```

监控看板（Grafana）建好隧道后打开 <http://localhost:3000>，用法见 [monitoring/README.md](monitoring/README.md)：

```bash
ssh -N -L 3000:127.0.0.1:3000 sp-test
```

EMQX 控制台（用户 `admin`，密码是 `.env` 中的 `EMQX_DASHBOARD_PASSWORD`），建好隧道后打开 <http://localhost:18083>：

```bash
ssh -N -L 18083:127.0.0.1:18083 sp-test
```

MySQL（用户 `smartparking`，密码是 `.env` 中的 `MYSQL_PASSWORD`），建好隧道后连本机 13306：

```bash
ssh -N -L 13306:127.0.0.1:3306 sp-test
```

## 用模拟器验证设备接入

先在后台导入设备，或把模拟器的 IMEI 登记到 `device` 表。模拟器的平台密钥必须与服务器 `.env` 的 `DEVICE_SECRET_KEY` 一致；在 `server/` 目录执行：

```bash
DEVICE_SECRET_KEY="$(ssh sp-test grep ^DEVICE_SECRET_KEY= /opt/smartparking/.env | cut -d= -f2-)" ./gradlew -q :dtu-sim:run --args="--broker ssl://spadm.hsait.net:8883 --count 1"
```

## 备份与恢复

每天 03:00 全量备份、每小时归档 binlog，保留 8 天，可恢复 7 天内任意时点；默认恢复到新库，不动业务库。用法、演练与注意事项见 [上线手册](../../docs/ops/runbook.md) 第 5、6 节。

```bash
ssh sp-test systemctl list-timers 'smartparking-*'
```

```bash
ssh sp-test "cd /opt/smartparking && scripts/restore.sh --until '2026-12-01 14:29:59' --target smartparking_check"
```

## 尚未包含

- 异地备份（OSS）与云盘自动快照：上线手册第 5 节，需在阿里云控制台配置。
