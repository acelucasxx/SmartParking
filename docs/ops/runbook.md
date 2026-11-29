# 生产部署方案与上线手册（INF-07）

对应 PRD 9：服务可用性 ≥ 99.5%，数据库每日备份、可恢复 7 天内任意时点；一期按 5,000 台在线设备、峰值 50 条/秒指令设计。

部署文件与脚本在 [deploy/test](../../deploy/test/README.md)。测试、预发、生产用同一套文件，区别只在服务器、域名和 `.env`。

## 1. 部署方案

### 拓扑

一期每个环境一台云服务器，用 Docker Compose 运行全部服务：

| 服务 | 说明 |
| --- | --- |
| nginx | 唯一的 HTTP 入口（80 / 443）：后台管理端静态文件；`/api/` 转发到业务服务；按 IP 限流 |
| server | 业务服务（Spring Boot，profile `deploy`），不对外 |
| emqx | 设备接入，只对外开放 8883（TLS）；1883 只给容器内网的业务服务用 |
| mysql | 业务库，binlog 开启；只绑定服务器本机 |
| redis | 会话、运行态热数据（AOF） |

| 环境 | 服务器 | 域名 | 说明 |
| --- | --- | --- | --- |
| 测试 / 预发 | `sp-test`（121.196.45.113） | `spadm.hsait.net` | 当前唯一环境；`WECHAT_MODE=mock` |
| 生产 | 另购一台，同规格起步（4 核 8 GB） | 另定，备案后使用 | 与测试环境完全隔离：不共用服务器、库、密钥 |

**单机的取舍**：
- 一期设备量不大，单机能简化运维。99.5% 可用性每月允许约 3.6 小时不可用，单机加上下面的备份与恢复步骤可以满足。
- 主要风险是整台服务器故障：靠云盘快照加本机备份恢复，恢复时间见第 6 节。
- 设备量或可用性要求上去之后，按下面的顺序拆分：
  1. MySQL 换成云数据库 RDS（自带备份与主备）；
  2. Redis 换成云 Redis；
  3. 业务服务多实例部署在负载均衡后；
  4. EMQX 改为集群。
- 容量是否够用由压测（INF-09）确认。

### 生产与测试的配置差异

| 项 | 测试 | 生产 |
| --- | --- | --- |
| `WECHAT_MODE` | `mock`（任何 code 都能登录） | **`real`**，填 `WECHAT_APP_ID`、`WECHAT_APP_SECRET`（EXT-10） |
| `DEVICE_QR_URL_TEMPLATE` | `.invalid` 占位 | 机身二维码方案（EXT-13）确定的地址 |
| 订阅消息 | 关闭 | 模板审核通过（EXT-15）后打开，见 [subscribe.md](../biz/subscribe.md) |
| 密钥 | 随机生成 | 单独随机生成；**不能**从测试环境复制 |
| 云盘快照、异地备份 | 建议 | **必须**，见第 5 节 |
| 安全组 22 端口 | 建议只允许运维出口 IP | **必须**只允许运维出口 IP |

## 2. 首次上线

### 准备

1. 购买服务器（Alibaba Cloud Linux 4），安全组只放行 22（限定来源 IP）、80、443、8883。
2. 域名备案完成，A 记录指向服务器。
3. 本机生成 SSH 密钥，用 `ssh-copy-id` 装到服务器，在 `~/.ssh/config` 里配一个别名（例如 `sp-prod`），写法见 [deploy/test/README.md](../../deploy/test/README.md)。
4. 小程序后台的“服务器域名”里，把 `request` 合法域名设为 `https://<域名>`。

### 部署

在本机 `deploy/test` 目录执行：

```bash
DOMAIN=<生产域名> scripts/deploy.sh sp-prod
```

首次执行会依次：
1. 关闭 SSH 密码登录，安装 Docker；
2. 生成 `.env`；
3. 导入镜像，启动全部服务；
4. 签发证书；
5. 注册定时任务（证书续期、每日全量备份、每小时 binlog 归档）。

部署完成后：

1. 按第 1 节修改服务器上的 `.env`（`WECHAT_MODE=real` 等），然后执行 `docker compose up -d server`。
2. 把 `.env` 备份到密码管理器或其他安全位置。
3. 登录后台，修改超级管理员 `admin` 的临时密码，然后把 `.env` 里的 `ADMIN_BOOTSTRAP_PASSWORD` 清空。
4. 按第 4 节做一遍冒烟检查。
5. 按第 6 节做一次恢复演练，确认备份可用。

### 上线前检查清单

- [ ] CI 全部通过，本次发布的提交已合并到 `main` 并打了 tag
- [ ] `.env` 已备份；生产密钥与测试不同
- [ ] `WECHAT_MODE=real`，小程序能真机登录
- [ ] 后台 `admin` 临时密码已修改，`ADMIN_BOOTSTRAP_PASSWORD` 已清空
- [ ] 证书有效，续期定时器已注册（`systemctl list-timers 'smartparking-*'`）
- [ ] 当天的全量备份存在，恢复演练通过
- [ ] 云盘自动快照策略已开启，异地备份已配置
- [ ] 安全组只放行 22（限定来源 IP）、80、443、8883
- [ ] 真机设备（EXT-06）已确认支持 Let's Encrypt 根证书 ISRG Root X1，能连上 8883
- [ ] 压测（INF-09）结果满足 PRD 9 的性能指标
- [ ] 监控看板有数据，企业微信群能收到测试告警（INF-08）

## 3. 日常发布

1. 合并到 `main`，CI 通过后打 tag：

   ```bash
   git tag v<版本> && git push origin v<版本>
   ```

2. 切到该 tag，先发测试环境：

   ```bash
   scripts/deploy.sh sp-test
   ```

   冒烟检查通过后，再发生产：

   ```bash
   DOMAIN=<生产域名> scripts/deploy.sh sp-prod
   ```

3. `deploy.sh` 的行为：
   - 先保留上一版的 jar 和后台管理端，再替换并重建业务服务，等待健康检查通过。
   - Nginx、EMQX 的配置有变化时才重启对应服务。重启 EMQX 会让所有设备重连一次，尽量安排在低峰期。
4. 发布期间业务服务会重启，停机约 15 秒：
   - 进行中的指令由对账任务补齐（PRD 8.4⑤）；
   - 小程序请求失败后会提示重试。
5. 发布后观察 10 分钟日志：

   ```bash
   ssh sp-prod 'cd /opt/smartparking && docker compose logs -f --since 10m server'
   ```

### 数据库迁移规范

- **只增不改**：Flyway 迁移脚本只新增，不修改已发布的脚本（[conventions.md](../db/conventions.md)）。
- **不回退**：回滚只换代码。新版本加的表和字段会留在库里，旧版本忽略库里较新的迁移（Flyway 默认行为）。
- **因此每次迁移都必须兼容上一版代码**：
  - 只加表、加可空字段，或者加带默认值的字段；
  - 删字段、改名、改类型要分两次发布：先发布不再使用该字段的代码，下一次发布再删字段；
  - 大表加索引、改结构前，先在测试环境用接近生产的数据量试一遍耗时。

## 4. 冒烟检查

```bash
curl -s -o /dev/null -w '%{http_code}\n' https://<域名>/
```

```bash
curl -s https://<域名>/api/app/devices
```

- 第一条应返回 200；第二条应返回 401 和 `{"code":10002,...}`，说明请求确实到了业务服务。
- 在后台登录，打开仪表盘和设备列表。
- 小程序真机登录，打开设备列表；有已绑定的设备时，远程抬杆、落杆各试一次。

## 5. 备份

| 内容 | 频率 | 保留 | 位置 |
| --- | --- | --- | --- |
| 全量备份（`mysqldump --single-transaction`，记录 binlog 位置） | 每天 03:00 | 8 天 | `/opt/smartparking/backup/full` |
| binlog 归档 | 每小时（:15） | 从最早一份全量备份对应的位置起 | `/opt/smartparking/backup/binlog` |
| MySQL 卷内 binlog | 实时（每次提交落盘） | 8 天 | MySQL 数据卷 |
| `.env`（密钥） | 变更时 | 长期 | 密码管理器，人工备份 |

由定时器 `smartparking-backup`、`smartparking-binlog` 执行，脚本是 [backup.sh](../../deploy/test/scripts/backup.sh)。全量备份加上之后的 binlog，可以恢复 7 天内任意时点。

**本机备份防不了整盘损坏**：备份与数据库在同一块云盘上。生产必须另外做两件事：

1. **云盘自动快照**：在阿里云控制台给系统盘设置快照策略，每天一次，保留 7 天。防的是整台服务器或云盘损坏。
2. **异地备份**：把 `backup/` 每小时同步到 OSS 或另一地域，例如用 ossutil 配一个定时任务。防的是快照与云盘一起丢失。尚未配置：需要先开通 OSS。

各种情况下最多丢多少数据：

| 故障 | 恢复方式 | 数据最多丢失 |
| --- | --- | --- |
| 误删、误改数据（数据库还在） | 按时间点恢复到误操作之前 | 0（恢复到误操作前一秒） |
| MySQL 数据卷损坏，云盘还在 | 用 `backup/` 恢复 | 最近一次 binlog 归档之后的数据，约 1 小时 |
| 整盘损坏 | 云盘快照 + 异地备份 | 取决于快照和异地同步的频率 |

查看备份情况：

```bash
ssh sp-prod 'ls -lh /opt/smartparking/backup/full; journalctl -u smartparking-backup -n 20 --no-pager'
```

## 6. 恢复

脚本是 [restore.sh](../../deploy/test/scripts/restore.sh)：先选不晚于目标时间的最近一份全量备份导入，再从这份备份记录的 binlog 位置回放到目标时间（不含该时刻）。时间都按北京时间。

### 误删、误改数据（推荐做法：恢复到新库后核对）

1. 确定误操作发生的时间，例如在后台操作日志、服务日志里找。
2. 恢复到误操作之前的新库，业务库不受影响：

   ```bash
   ssh sp-prod "cd /opt/smartparking && scripts/restore.sh --until '2026-12-01 14:29:59' --target smartparking_0601"
   ```

3. 通过 SSH 隧道连上 MySQL，核对新库里的数据。
4. 如果只是少量数据出错，从新库把这些行补回业务库即可，不用停服务。
5. 如果要整库回到那个时间点：停业务服务，覆盖业务库，再启动。**覆盖之后，那个时间点之后的所有写入都会丢失。**

   ```bash
   ssh sp-prod "cd /opt/smartparking && docker compose stop server && scripts/restore.sh --until '2026-12-01 14:29:59' --replace-live && docker compose start server"
   ```

6. 恢复完成后删掉用来核对的新库。

### 整台服务器损坏

1. 用云盘快照创建新服务器，或者新购一台，按第 2 节重新部署。
2. 把 `.env`、`backup/` 恢复到 `/opt/smartparking`。
3. 用 `scripts/restore.sh --replace-live` 恢复到最新的时间点，再启动业务服务。
4. 如果服务器 IP 变了，修改 DNS 解析。设备是按域名连接的，解析生效后会自动重连。

预计恢复时间：数据量小的时候约 30 分钟，主要花在买服务器和部署上。

### 恢复演练

上线前做一次，之后每月一次，每次记录耗时。演练只在新库上进行，不动业务库：

```bash
ssh sp-prod "cd /opt/smartparking && scripts/restore.sh --until \"\$(date '+%F %T')\" --target smartparking_drill"
```

演练通过的标准：
- 表的数量和 `flyway_schema_history` 的条数与业务库一致；
- 抽查几张表的最新数据。

演练完删掉 `smartparking_drill`。

INF-07 在测试环境做过的演练：
- 在独立的 `drill` 库里写入数据，然后误删；分别恢复到两个时间点，结果都与预期一致，`UPDATE` 也被正确回放。
- 业务库恢复到新库后，19 张表、12 条迁移记录与业务库一致。
- binlog 文件损坏时，脚本报错退出，不会报告恢复成功。

## 7. 回滚

```bash
ssh sp-prod 'cd /opt/smartparking && scripts/rollback.sh'
```

- 业务服务和后台管理端切回上一次部署的版本，并等待健康检查通过。
- 只能回滚一步；再执行一次会切回刚才的版本。
- 不回退数据库迁移，见第 3 节的数据库迁移规范。
- 如果要回到更早的版本：切到对应的 tag，再执行一次 `deploy.sh`。

## 8. 限流

由 Nginx 按来源 IP 限流，超出时返回契约里的 429 / 10011（“操作过于频繁，请稍后再试”）：

| 范围 | 限制 | 说明 |
| --- | --- | --- |
| 全部 `/api/` | 每秒 20 次，突发 40 | 小程序用户可能共用运营商出口 IP，留足余量 |
| 后台登录 | 每分钟 10 次，突发 5 | 另外还有按账号的锁定：连续 5 次密码错误锁定 15 分钟 |
| 邀请、转让卡片 | 每分钟 30 次，突发 10 | token 本身是 256 位随机数，限流进一步限制猜测 |

激活码另有按 SN 的锁定（5 次错误锁 30 分钟）。上线后如果在 Nginx 日志里看到正常用户被限流（日志里有 `limiting requests`），调整 [default.conf.template](../../deploy/test/nginx/default.conf.template) 的参数后重新部署。

## 9. 密钥

全部在服务器的 `.env` 中，变量说明见 [.env.example](../../deploy/test/.env.example)。更换密钥的影响：

| 密钥 | 更换后的影响 |
| --- | --- |
| `MYSQL_*`、`REDIS_PASSWORD`、`MQTT_SERVER_PASSWORD`、`EMQX_HOOK_TOKEN` | 同时改服务配置并重启即可；数据库密码要先在 MySQL 里改 |
| `USER_DATA_KEY` | 已存的手机号无法解密，**不要更换** |
| `DEVICE_ACTIVATE_KEY` | 已导入设备的激活码全部失效 |
| `DEVICE_SECRET_KEY` | 所有设备的 MQTT 密码都要重新烧录 |

## 10. 常见故障

| 现象 | 排查 |
| --- | --- |
| 接口全部 502 | 业务服务没起来：`docker compose ps`、`docker compose logs --tail 200 server`；没找到原因前先 `scripts/rollback.sh` |
| 所有设备离线 | 业务服务不可用时 EMQX 的认证回调会失败，设备连不上，先查业务服务；再查 EMQX：`docker compose logs --tail 200 emqx`；证书是否过期：`systemctl status smartparking-cert` |
| 磁盘快满 | 查看 `du -sh /opt/smartparking/backup /var/lib/docker`；容器日志已做轮转（单文件 50 MB × 5）；必要时缩短 `BACKUP_KEEP_DAYS`，但不能少于 8 天 |
| 备份失败 | `journalctl -u smartparking-backup -n 50`；手动补一次：`scripts/backup.sh full` |
| 证书续期失败 | `journalctl -u smartparking-cert -n 50`；检查 80 端口与 DNS 解析；手动续期：`scripts/cert.sh renew` |

## 11. 监控与告警

Grafana 看板“智能车位 · 运行概览”（在线率、指令成功率、告警数、接口时延、主机资源、备份与证书）、Loki 日志检索、告警规则与企业微信群通知，见 [deploy/test/monitoring/README.md](../../deploy/test/monitoring/README.md)（INF-08）。发布后观察 10 分钟时，直接看这个看板。

生产环境上线前：
- 建一个只接收生产告警的企业微信群，把机器人地址写进生产 `.env` 的 `WECOM_WEBHOOK_URL`；
- 在 Grafana 的联系点页面发一条测试消息，确认群里能收到。
