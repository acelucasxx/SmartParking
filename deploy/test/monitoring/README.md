# 监控（INF-08）

与业务服务部署在同一台服务器、同一个 Compose 项目里（[../docker-compose.yml](../docker-compose.yml)），随 `scripts/deploy.sh` 一起部署。

```text
 server  /actuator/prometheus ─┐
 emqx    /api/v5/prometheus    ├─► Prometheus ─┐
 node-exporter（主机 + textfile）┘              ├─► Grafana ──► 企业微信群
 全部容器的日志 ─► Alloy ─► Loki ───────────────┘   看板 / 告警 / 日志检索
```

| 组件 | 镜像 | 作用 | 保留 |
| --- | --- | --- | --- |
| Prometheus | `prom/prometheus:v3.2.1` | 每 30 秒采集业务服务、EMQX、主机指标 | 30 天 |
| node-exporter | `prom/node-exporter:v1.9.0` | 主机 CPU / 内存 / 磁盘；`textfile/` 下的备份时间与证书到期时间 | — |
| Loki | `grafana/loki:3.4.2` | 日志存储与检索 | 14 天 |
| Alloy | `grafana/alloy:v1.7.1` | 采集全部容器的日志推送到 Loki，标签 `container`、`service`、`level` | — |
| Grafana | `grafana/grafana:11.5.2` | 看板、告警规则、通知 | — |

全部只在容器内网互通，不对外开放；Grafana 只绑定服务器本机 3000 端口。内存上限合计约 1.6 GB（`mem_limit`）。

## 访问 Grafana

先建隧道，再打开 <http://localhost:3000>。用户 `admin`，密码是服务器 `.env` 中的 `GRAFANA_ADMIN_PASSWORD`（首次部署时随机生成）：

```bash
ssh -N -L 3000:127.0.0.1:3000 sp-test
```

复制密码到剪贴板（不显示在屏幕上）：

```bash
ssh sp-test "grep ^GRAFANA_ADMIN_PASSWORD= /opt/smartparking/.env | cut -d= -f2-" | pbcopy
```

看板在“智能车位”文件夹：**智能车位 · 运行概览**。看板、数据源、告警规则都由文件加载（provisioning），界面上只读，改动在仓库里改后重新部署。

## 看板

| 区域 | 内容 |
| --- | --- |
| 业务 | 已绑定设备在线率、已绑定设备数、近 1 小时指令数与成功率、未处理告警数、MQTT 链路；在线 / 休眠 / 离线随时间变化；近 1 小时指令结果；未处理告警按类型；EMQX 在线连接 |
| 服务 | 接口请求量（按 HTTP 状态）、接口时延 P95（PRD 9：≤ 300 ms）、JVM 堆内存、主机 CPU / 内存 / 系统盘、距上次全量备份、证书剩余天数 |
| 日志 | 业务服务的 WARN / ERROR |

业务指标由业务服务每 30 秒从库里汇总（`BusinessMetrics`），**口径与后台仪表盘一致**：在线状态只统计已绑定设备，没有运行态的计为离线；指令只算 App 抬杆 / 落杆中已终结的，成功含“已在目标状态”。区别是指令按最近 1 小时滚动统计，后台仪表盘按“今天”。

## 日志检索

Grafana 左侧“探索”，数据源选 Loki：

| 要找 | 查询 |
| --- | --- |
| 业务服务全部日志 | `{container="sp-server"}` |
| 只看错误 | `{container="sp-server", level="ERROR"}` |
| 某台设备 | `{container="sp-server"} \|= "860000000000009"` |
| EMQX | `{container="sp-emqx"}` |
| Nginx 访问日志里的 429（被限流） | `{container="sp-nginx"} \|= " 429 "` |

## 告警

规则在 [grafana/provisioning/alerting/rules.yaml](grafana/provisioning/alerting/rules.yaml)：

| 分组 | 告警 | 条件 | 级别 |
| --- | --- | --- | --- |
| 服务 | 业务服务不可用 | 采集不到业务服务 1 分钟 | 严重 |
| | EMQX 不可用 | 采集不到 EMQX 1 分钟 | 严重 |
| | 业务服务与 broker 断开 | `smartparking_mqtt_connected = 0` 持续 2 分钟 | 严重 |
| | 业务指标停止更新 | 超过 5 分钟没有汇总成功（通常是数据库不可用） | 警告 |
| | 业务服务错误日志增多 | 5 分钟内 ERROR 日志超过 5 条 | 警告 |
| 业务 | 设备在线率低 | 已绑定 ≥ 10 台时，在线率 < 80% 持续 10 分钟 | 警告 |
| | 远程控制成功率低 | 近 1 小时指令 ≥ 20 条时，成功率 < 90% 持续 10 分钟 | 警告 |
| | 有新的设备告警 | 最近 15 分钟有未处理的设备告警（电机故障、遇阻、红外防砸、连续超时、离线超 24 小时） | 警告 |
| 主机 | 磁盘空间不足 | 系统盘已用 > 85% 持续 10 分钟 | 警告 |
| | 内存不足 | 可用内存 < 10% 持续 10 分钟 | 警告 |
| | 数据库备份过期 | 超过 26 小时没有成功的全量备份 | 严重 |
| | 证书即将到期 | 剩余不到 14 天（自动续期应在 30 天前完成） | 警告 |

阈值是一期的初始值，试点（QA-06）期间按实际数据调整。

### 企业微信群通知

1. 在企业微信群里添加“群机器人”，复制它的 Webhook 地址。
2. 把地址写进服务器的 `.env`。**地址相当于发消息的密钥，不要发到聊天里，也不要提交到仓库**：

   ```bash
   ssh sp-test "cd /opt/smartparking && sed -i 's|^WECOM_WEBHOOK_URL=.*|WECOM_WEBHOOK_URL=<机器人地址>|' .env"
   ```

3. 重新部署一次（`scripts/deploy.sh`），或在服务器上执行下面这条。`render.sh` 把地址写进只有 Grafana 能读的 `grafana/provisioning/alerting/wecom.yaml`（仓库里只有模板 `alerting-templates/wecom.yaml`；Grafana 不对告警配置文件做环境变量替换）：

   ```bash
   ssh sp-test 'cd /opt/smartparking && scripts/render.sh && docker compose restart grafana'
   ```

告警按名称分组，30 秒内同名告警合并成一条；未恢复时每 4 小时重复提醒一次；恢复时发“已恢复”。没有配置地址时告警只在 Grafana 的“告警”页可见，Grafana 日志里会有默认邮件联系点发送失败（SMTP 未配置）的错误，可以忽略。

在 Grafana“告警 → 联系点”里可以对“企业微信群”点“测试”，发一条测试消息确认群里能收到。

## 备份与证书状态

`scripts/backup.sh full` 成功后、`scripts/cert.sh` 签发 / 续期 / `metrics` 后，分别写 `monitoring/textfile/backup.prom`、`cert.prom`，由 node-exporter 采集。首次部署监控时，如果还没有备份状态，`deploy.sh` 会补一次全量备份。
