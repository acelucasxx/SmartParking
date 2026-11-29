# 端到端测试（QA-02）

黑盒测试：只通过契约里的 HTTP 接口和 MQTT 访问一个**运行中的环境**，设备由 [DTU 模拟器](../dtu-sim/README.md) 在测试进程里冒充，经 EMQX 一机一密认证接入。和 `server/app` 里的集成测试互补：集成测试在进程内逐条覆盖规则，这里验证部署起来的整套系统（Nginx / 业务服务 / EMQX / MySQL / Redis）能走通完整流程。

## 覆盖的流程

[JourneyE2eTest](src/test/java/com/smartparking/e2e/JourneyE2eTest.java)：一台设备的完整生命周期，6 步按顺序执行。

| 步骤 | 内容 |
| --- | --- |
| 准备 | 后台录入一台新设备（随机 SN / IMEI），拿到激活码；启动模拟器连上 EMQX |
| 1 绑定 | 主人 mock 登录、授权手机号；扫码预览 `BINDABLE`；激活码错误 30001；正确激活码绑定成功，预览变为 `BOUND_BY_ME` |
| 2 联网 | 云端查询到设备状态：在线、落杆、`statusRefreshedAt` 非空（“联网成功”） |
| 3 远程控制 | 抬杆到位 `SUCCESS`、闸杆 `OPENED`；同一幂等键重试返回同一条指令；落杆到位；操作记录可查 |
| 4 授权 | 主人发永久邀请；被授权人预览、接受；主人接受自己的邀请 30016、被授权人重复接受 30015；被授权人能远程控制，不能发邀请 / 转让 / 解绑（30004）；成员列表 1 人 |
| 5 转让 | 主人发起转让，重复发起 30023；第三人接受成为主人；卡片重放 30016 / 30021；原主人 10004；被授权人被撤销 30005；原主人和被授权人都收到站内消息；新主人能控制，只看到接收之后的操作记录 |
| 6 解绑 | 新主人解绑后失去设备，预览回到 `BINDABLE`；原主人凭原激活码重新绑定；名称被清空；他人预览 `BOUND_BY_OTHER`；最后解绑收尾 |

每次运行都用新的 SN / IMEI 和新的小程序用户，互不影响，也不依赖库里已有的数据。运行结束后留下一台待激活的测试设备，批次为 `E2E-<运行编号>`。

**目标环境必须用 `smartparking.wechat.mode=mock` 运行**：登录用 `test:<名字>` 造用户，手机号授权的 code 直接是手机号。

## 运行

在 `server/` 目录执行，不加 `-Pe2e` 时跳过（`./gradlew build` 不会运行它）：

```bash
./gradlew :e2e:test -Pe2e
```

| 环境变量 | 默认 | 说明 |
| --- | --- | --- |
| `E2E_BASE_URL` | `http://localhost:8080` | 业务服务地址，不含 `/api` |
| `E2E_BROKER` | `tcp://127.0.0.1:1883` | 设备接入地址 |
| `E2E_DEVICE_SECRET_KEY` | 环境变量 `DEVICE_SECRET_KEY`，再默认本地开发值 | 必须与目标环境一致 |
| `E2E_ADMIN_USERNAME` | `admin` | 需要能录入设备：超级管理员或运维 |
| `E2E_ADMIN_PASSWORD` | 本地开发的初始密码 | |
| `E2E_ADMIN_NEW_PASSWORD` | — | 账号仍在用临时密码时，测试把它改成这个值。**只用于一次性环境**（CI、临时库）；不设时遇到临时密码直接失败 |

### 本机

1. 按 [deploy/local](../../deploy/local/README.md) 启动本地环境，再启动业务服务。
2. 执行上面的命令。

本地库的 `admin` 如果还在用临时密码，测试会失败，提示先去后台改密码。不要给本地日常使用的库设置 `E2E_ADMIN_NEW_PASSWORD`。

如果要在临时库上跑：业务服务除了指定库名，还要用**单独的 Redis 库号**。运行态缓存按设备 ID 存放，新库的设备 ID 又从 1 开始，共用 Redis 会读到日常库里同 ID 设备的旧状态。

```bash
MYSQL_DATABASE=smartparking_e2e SPRING_DATA_REDIS_DATABASE=5 ./gradlew :app:bootRun
```

### CI

`e2e · api + simulator` job：用 `deploy/local` 拉起 MySQL、Redis、EMQX，运行上一步构建的 jar，然后执行本测试。库是新建的，初始管理员的密码由测试改成随机值。失败时上传业务服务日志、EMQX 日志和测试报告。

### 测试环境

需要一个后台账号（运维角色即可），密码由你自己保管，不要写进仓库。先在后台“账号管理”里新建账号（例如 `e2e`）并登录改掉临时密码，然后在 `server/` 目录执行下面这条。平台密钥直接从服务器读进环境变量，不会落盘，也不会打印：

```bash
E2E_BASE_URL=https://spadm.hsait.net E2E_BROKER=ssl://spadm.hsait.net:8883 E2E_ADMIN_USERNAME=e2e E2E_ADMIN_PASSWORD='<e2e 账号密码>' E2E_DEVICE_SECRET_KEY="$(ssh sp-test grep ^DEVICE_SECRET_KEY= /opt/smartparking/.env | cut -d= -f2-)" ./gradlew :e2e:test -Pe2e
```

## 实现

- [Api](src/test/java/com/smartparking/e2e/Api.java)：只认契约的 HTTP 客户端（统一信封、Bearer token），断言成功或某个错误码。
- [E2eConfig](src/test/java/com/smartparking/e2e/E2eConfig.java)：目标环境配置，`toString` 不输出密码和密钥。
- 等待都是轮询加超时：联网最多 75 秒，指令最多 20 秒。超时时失败信息里带最后一次的状态。
- 模拟器动作耗时设为 500 ms，其余与真机的默认假设一致：不主动上报，状态靠云端查询。

## 首次运行发现的问题（已修复）

- **转让卡片预览返回 500**：发起人没有昵称时（微信不再默认下发昵称），`TransferService.nicknameOf` 读到 NULL，空指针异常。已修复，并补了集成测试。
- **业务服务刚启动时，设备上线后的状态查询丢失**：业务服务已经能处理 EMQX 的连接事件，自己的 MQTT 客户端却还没连上 broker，上线查询发不出去。而连接事件已经刷新了 `last_seen_at`，定时查询要等一个完整周期（默认 5 分钟）才会再查。这期间闸杆状态显示未知，绑定后也迟迟不显示“联网成功”。每次部署都会重启业务服务，所以会遇到。修复了两处：
  - 上线查询在链路不可用时每 5 秒重试，最多 12 次；
  - 定时查询认领后如果没发出去，撤销认领。

  两处都补了集成测试。
