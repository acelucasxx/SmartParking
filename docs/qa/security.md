# 安全测试（QA-04）

对应 QA-04：越权（横向访问他人设备）、激活码爆破、token 猜测与重放、前端绕过。PRD 9 安全基线：闸杆是物理设备，误动作或被他人控制的代价远高于普通 App。

测试全部是服务端集成测试（真实 MySQL / Redis 容器），随 `./gradlew build` 在 CI 里每次运行。新增的在 `server/app/src/test/java/com/smartparking/security/`，其余引用各模块已有的测试。

## 结论

| 方向 | 结论 |
| --- | --- |
| 越权 | 未发现问题。按契约对每个接口检查：无关的人、被授权人调主人级接口、授权已结束、后台角色不在 `x-roles` 内，全部被拒，且不透露设备是否存在或是否被禁用 |
| 激活码爆破 | 未发现问题。按 SN 计数，5 次锁定 30 分钟，换账号与并发都不能多试 |
| token 猜测与重放 | 未发现问题。登录 token、卡片 token 都是 256 位随机数、库里只存哈希；卡片一次性；退出、过期即失效；小程序与后台会话互不相通 |
| 前端绕过 | 未发现问题。拼接他人设备的子资源 ID、多传字段、改写请求方法、伪造后台身份头都无效 |
| 顺带发现 | **已修复**：路径存在但请求方法或 Content-Type 不匹配（如用 JSON 调上传接口、对只读接口发 PUT）时返回 500 并打错误日志。这类请求在路由阶段就失败，不会执行接口逻辑，不构成越权；改为按参数错误返回 400 / 10001 |
| 缺失的测试 | **已补**：他人重放已用过的幂等键时返回 10001、不带出他人的指令（实现已有，此前没有测试） |

## 越权

### 按契约逐个接口检查

`ContractAccessMatrixIntegrationTest` 读取 `docs/api/openapi-app.yaml` 与 `openapi-admin.yaml`，对每个接口发请求。契约新增接口时自动纳入，不需要改测试。

| 检查 | 期望 |
| --- | --- |
| 小程序：路径含 `{deviceId}` 的每个接口，未登录 | 401 / 10002 |
| 同上，与设备无关的人 | 404 / 10004 |
| 同上，对“已禁用的设备”和“不存在的设备” | 响应完全相同（不透露设备是否存在、是否被禁用） |
| 主人级接口（契约 `x-error-codes` 含 30004），被授权人 | 403 / 30004 |
| 授权已撤销的被授权人 | 主人级 30004，其余 30005 |
| 主人调用每个设备接口 | 不被权限判定拦下（反向检查，防止判定过严） |
| 后台：每个声明了 `x-roles` 的接口，未登录 | 401 / 10002 |
| 不在 `x-roles` 内的角色 | 403 / 10003 |
| 在 `x-roles` 内的角色 | 不被角色拦下（`@AdminRoles` 与契约一致，不严不松） |

其余路径参数用不存在的 ID，允许的调用也只会落到 10001 / 10004 等错误上，测试不产生副作用。

此外，服务启动时会检查：小程序路径含 `{deviceId}` 却没标 `@DeviceAccess`、后台接口没标 `@AdminRoles`，一律拒绝启动（[permission.md](../biz/permission.md)、[device-import.md](../biz/device-import.md)）。

### 各模块已有的越权测试

| 场景 | 测试 |
| --- | --- |
| 被授权人只看本人指令，主人看全部；新主人看不到之前的指令；别的设备的指令按不存在处理 | `RemoteControlApiIntegrationTest` |
| 权限判定在指令落库之前 | `RemoteControlApiIntegrationTest.permissionIsCheckedBeforeAnythingIsRecorded` |
| 被授权人只看本人的操作记录 | `OperationRecordsIntegrationTest` |
| 封禁用户全部接口拒绝；被禁用设备的控制、邀请、转让拒绝 | `DisableBanIntegrationTest`、`AppAuthIntegrationTest` |
| 他人的蓝牙票据、不匹配的票据 | `BleTicketIntegrationTest.foreignUnknownAndMismatchedTicketsAreRejected` |

## 激活码爆破

| 场景 | 测试 |
| --- | --- |
| 错误码倒数剩余次数，第 5 次锁定 30 分钟，锁定期间再试不延长 | `BindIntegrationTest.wrongCodeCountsDownThenLocks`、`fifthFailureLocksForFullThirtyMinutesAndLockIsNotExtended` |
| 并发猜测不能超过 5 次（先占用、后校验） | `BindIntegrationTest.concurrentGuessesCannotExceedFiveAttempts` |
| 已被绑定等情况不消耗次数；格式不对不计数 | `BindIntegrationTest.deviceBoundByOtherIsRejectedWithoutConsumingAttempts`、`invalidInputsAreRejectedWithoutCounting` |
| 绑定前必须授权手机号 | `BindIntegrationTest.phoneMustBeAuthorizedFirst` |
| 激活码只存 HMAC，换密钥后旧码全部失效 | [device-import.md](../biz/device-import.md)，`AdminDeviceImportIntegrationTest` |

计数按 SN 而不是按用户，换账号重试也被限住。代价是他人可以故意输错让某个 SN 锁定 30 分钟，PRD 接受此取舍，被锁的业主可联系客服（[bind.md](../biz/bind.md)）。

后台登录：连续 5 次密码错误锁定 15 分钟，账号不存在时同样做一次哈希比对，不从提示或耗时暴露账号是否存在（`AdminAuthIntegrationTest.consecutiveFailuresLockTheAccount`、`unknownUserAndDisabledAccount`）。

## token 猜测与重放

`TokenAndReplayIntegrationTest`：

| 场景 | 期望 |
| --- | --- |
| 随机、空、`null`、无签名 JWT、超长字符串作为登录 token | 小程序与后台都是 10002 |
| 小程序 token 调后台接口 | 10002（两套会话互不相通） |
| 会话到期、退出登录后重放 | 10002 |
| 100 个随机的合法格式卡片 token：预览、接受邀请 / 转让 | 全部 10004，没有产生任何授权 |
| 格式异常的卡片 token（过短、过长、SQL 片段、路径穿越） | 4xx，不报 500 |
| 卡片 token 长度与存储 | 43 个 URL 安全 Base64 字符（256 位）；库里只有 SHA-256，查不到明文 |
| 邀请被接受后重放 | 本人 30015，他人 30013，主人 30016；成员数不变 |
| 转让被接受后重放 | 他人 30021；原主人想用旧卡片收回 30016；原主人随即失去权限 |

已有测试：蓝牙票据一次性、重复上报只记一次（`BleTicketIntegrationTest`）；后台会话 12 小时绝对超时（`AdminAuthIntegrationTest.sessionExpiresAfterAbsoluteLimit`）；他人重放幂等键（`RemoteControlApiIntegrationTest.reusedIdempotencyKeyOfAnotherUserDoesNotRevealTheirCommand`，本次补充）。

## 前端绕过

前端只是隐藏按钮，服务端必须自己挡住。`BypassIntegrationTest`：

| 场景 | 期望 |
| --- | --- |
| 用自己设备的 ID 拼上他人设备的成员 / 邀请 / 指令 ID（修改、撤销成员，撤回邀请，查指令） | 10004，且数据未被改动 |
| 改名时夹带 `ownerUserId`、`enabled`、`bindStatus` | 主人、启用状态、绑定状态都不变 |
| 发邀请时夹带 `userId`、`status` | 只生成卡片，不会直接产生授权 |
| 标记他人的消息已读；查看消息列表 | 他人的消息仍未读，列表里看不到 |
| 被授权人用 `POST` + `X-HTTP-Method-Override: PATCH` 改名 | 仍按 PATCH 判定为主人级接口，30004 |
| 改写成 `DELETE` | 不被接受（只支持 POST → PATCH） |
| 带伪造的后台身份头访问小程序接口 | 10002，后台身份对小程序接口无效 |

其余“只靠前端拦截”的点都有服务端校验与对应测试：邀请名额与有效期（`InviteIntegrationTest`）、成员修改的字段白名单（`MemberIntegrationTest`）、不能停用自己或改自己的角色（`AdminAuthIntegrationTest`）、业务参数范围与相互约束（同上）、导出跨度（`AdminQueryIntegrationTest`）。

## 不在本次范围

- 小程序与后台前端本身（XSS 等）：两端都用框架模板渲染，代码里没有 `v-html`、`rich-text` 等插入 HTML 的写法。上线前随渗透测试一并检查。
- 设备侧（MQTT）：设备只能订阅、发布自己 IMEI 的主题，按 IMEI 派生密码，见 [device-access.md](../iot/device-access.md) 与 `MqttAccessIntegrationTest`。
- 速率限制：除激活码与后台登录的错误次数锁定外，INF-07 在 Nginx 按来源 IP 限流（全部接口、后台登录、邀请 / 转让卡片分别设限），超出时返回 429 / 10011，见 [上线手册](../ops/runbook.md) 第 8 节。
