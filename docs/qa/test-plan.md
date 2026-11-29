# 测试计划与用例（QA-01）

对应 QA-01：测试计划与用例，重点是**指令状态机、权限矩阵、级联规则、有效期边界**。依据 [PRD](../prd/PRD.md) 与 `docs/biz`、`docs/iot` 下的业务规则文档。

本文件回答三个问题：

1. 怎么测：分哪几层、在哪些环境测、什么时候算测完（第 1–3 节）；
2. 测什么：四个重点方向的用例，每条都写明期望结果和对应的自动化测试（第 4–7 节）；
3. 还缺什么：哪些只能手工或真机测、什么时候测（第 8 节）。

用例里的“自动化”一列写的是测试类和方法名，测试在 `server/app/src/test/java`（集成测试）和各模块的 `src/test/java`（单元测试）下，随 `./gradlew build` 在 CI 中每次运行。

## 1. 测试分层

| 层 | 是什么 | 在哪 | 何时运行 |
| --- | --- | --- | --- |
| 单元测试 | 纯函数与规则：指令判定（`CommandJudge`）、在线判定（`OnlinePolicy`）、编解码、有效期解析等 | 各模块 `src/test` | 每次构建 |
| 集成测试 | 业务服务在进程内，连真实 MySQL / Redis / EMQX 容器（Testcontainers），逐条验证规则；设备由内存中的 DTU 模拟器冒充 | `server/app/src/test` | 每次构建（CI `server · build & test`） |
| 契约测试 | 按 `docs/api` 的接口契约逐个接口检查权限与错误码（QA-04） | `security/ContractAccessMatrixIntegrationTest` | 每次构建 |
| 端到端测试 | 黑盒，只经 HTTP 与 MQTT 访问部署好的整套系统，走完一台设备的生命周期（QA-02） | [tools/e2e](../../tools/e2e/README.md) | 每个 PR（CI `e2e · api + simulator`），部署测试环境后手动跑 |
| 前端单元测试 | 小程序与后台的纯逻辑模块（页面状态、表单校验、轮询节奏等） | `miniapp/test`、`admin-web/test` | 每次构建 |
| 真机联调 | 真实 DTU + 闸板，验证协议、时延、粘包、心跳（IOT-11） | [docs/iot/bench.md](../iot/bench.md) | 样机到位后（EXT-01） |
| 手工测试 | 小程序真机界面、后台界面、微信能力（登录、手机号、分享、订阅消息） | 本文第 8 节 | G3 验收（QA-05）前 |

原则：**规则只在一处测透**。业务规则在集成测试里逐条覆盖（含边界和并发），端到端只验证主流程能走通，前端只测自己的逻辑，不重复测服务端规则。

## 2. 测试环境

| 环境 | 用途 | 数据 |
| --- | --- | --- |
| 本机 | 开发自测；`deploy/local` + 本机启动业务服务 | 开发数据；跑端到端或改动大时用临时库（另用单独的 Redis 库号，见 [tools/e2e/README.md](../../tools/e2e/README.md)） |
| CI | 每个 PR 自动运行全部自动化测试 | 每次全新的容器 |
| 测试环境 | `https://spadm.hsait.net`（[deploy/test](../../deploy/test/README.md)），部署验证、端到端、手工测试、内测 | 测试数据；端到端每次留一台批次为 `E2E-<编号>` 的待激活设备 |
| 生产 | 只做上线冒烟检查（[上线手册](../ops/runbook.md) 第 4 节） | 真实数据，不做破坏性测试 |

## 3. 准入、准出与缺陷

**准入**（开始测一个任务）：需求在 PRD 或 `docs/biz` 中有明确规则；接口已写进契约；自动化测试已随代码提交。

**准出**（任务可以合并）：

- CI 全部通过：构建、单元、集成、契约、端到端、前端测试与类型检查；
- 新规则都有对应的自动化测试；修复缺陷时补一条能复现它的测试，并验证去掉修复后测试失败；
- 涉及页面的任务在浏览器或开发者工具中实际操作过。

**里程碑准出**：G2（QA-03）看内测设备的远程控制成功率与 P95 时延；G3（QA-05）看全部 P0 页面与后台模块，按第 8 节的手工清单逐项过；试点（QA-06）看 14 天在线率、续航、信号与流量。

**缺陷分级**：

| 级别 | 含义 | 例子 | 处理 |
| --- | --- | --- | --- |
| 严重 | 越权、误动作、数据丢失或泄露、主流程不可用 | 他人能控制设备；闸杆收到未预期的指令；恢复不了备份 | 立即修复，修复前不发布 |
| 高 | 功能错误，没有绕过办法 | 转让卡片打不开（QA-02 发现的 500） | 当前迭代修复 |
| 中 | 功能错误但有绕过办法，或体验明显受损 | 部署后设备状态 5 分钟才刷新（QA-02 发现） | 排进计划 |
| 低 | 文案、样式等 | | 视情况 |

缺陷记在 GitHub issue，修复 PR 引用它。

## 4. 指令状态机（C）

规则：[command.md](../iot/command.md)（PRD 5.3、8.4）、[remote-control.md](../biz/remote-control.md)。

### 提交

| 编号 | 场景 | 期望 | 自动化 |
| --- | --- | --- | --- |
| C-01 | 同一设备、同一幂等键重复提交 | 返回同一条指令，不重复下发 | `CommandStateMachineIntegrationTest.sameIdempotencyKeyReturnsSameCommand`、`RemoteControlApiIntegrationTest.sameIdempotencyKeyReturnsSameCommand`、端到端第 3 步 |
| C-02 | 他人复用用过的幂等键 | 10001，不带出他人的指令 | `RemoteControlApiIntegrationTest.reusedIdempotencyKeyOfAnotherUserDoesNotRevealTheirCommand` |
| C-03 | 设备已有未终结指令，再提交另一个动作 | 20005，按钮置灰；跨实例同样有效 | `CommandStateMachineIntegrationTest.secondCommandWhileInFlightIsRejected`、`RemoteControlApiIntegrationTest.secondCommandWhileExecutingIsRejected` |
| C-04 | 设备离线 / 休眠 | 20003 / 20004，不排队、不落库 | `CommandStateMachineIntegrationTest.offlineAndSleepingAreRejectedWithoutQueueing`、`RemoteControlApiIntegrationTest.offlineAndSleepingAreRejectedWithoutQueueing` |
| C-05 | 云端与 broker 未连接 | 20003 | `CommandStateMachineIntegrationTest.brokerLinkDownIsOffline` |
| C-06 | 缓存状态超过 30 秒未刷新 | 先同步查询一次，以查询结果判定 | `CommandStateMachineIntegrationTest.staleCacheIsVerifiedByQueryFirst` |
| C-07 | 已在目标状态 | 不下发，记一条成功（`ALREADY_IN_TARGET`） | `CommandStateMachineIntegrationTest.alreadyInTargetIsNotSent`、`RemoteControlApiIntegrationTest.alreadyInTargetSucceedsWithoutSending` |
| C-08 | 当前为电机故障 | 20006，故障期间不能再控制 | `RemoteControlApiIntegrationTest.motorFaultBlocksFurtherCommands` |
| C-09 | 落库后发布失败 | 指令记 `FAILED` / `OFFLINE`，本次返回 20003 | `CommandStateMachineIntegrationTest.publishFailureAfterInsertIsRecordedAsOffline`、`RemoteControlApiIntegrationTest.publishFailureReturnsOffline` |
| C-10 | 权限不足的人提交 | 判定在落库之前，不留下任何指令 | `RemoteControlApiIntegrationTest.permissionIsCheckedBeforeAnythingIsRecorded` |
| C-11 | 设备不存在、查别的设备的指令 | 10004 | `CommandStateMachineIntegrationTest.unknownDeviceAndForeignCommandAreNotFound`、`RemoteControlApiIntegrationTest.commandOfAnotherDeviceIsNotFound` |

### 执行与判定

| 编号 | 场景 | 期望 | 自动化 |
| --- | --- | --- | --- |
| C-20 | 抬杆：开闸中 → 开闸到位 | `EXECUTING` → `SUCCESS`；只有到位才算成功 | `CommandStateMachineIntegrationTest.openSucceedsOnlyWhenSettled`、`RemoteControlApiIntegrationTest.ownerOpensAndPollsUntilArrived` |
| C-21 | 状态帧与下发前完全相同（闸板还没动） | 忽略，继续等 | `CommandJudgeTest` |
| C-22 | 电机故障 `E3` | `FAILED` / `MOTOR_FAULT`，触发告警 | `CommandStateMachineIntegrationTest.motorFaultFails` |
| C-23 | 遇阻 `11`、红外 `12` | `FAILED` / `OBSTRUCTED`、`INFRARED`，返回可展示的原因 | `CommandStateMachineIntegrationTest.obstructedAndInfraredFail`、`RemoteControlApiIntegrationTest.obstructionFailsWithDisplayableMessage` |
| C-24 | 中间停止 `00` | `FAILED` / `INTERRUPTED`；下发前就是停止状态时不误判 | `CommandJudgeTest.stoppedBaselineIsNotMistakenForNewInterruption` |
| C-25 | 动作中卡住、15 秒未到位 | `TIMEOUT` | `CommandStateMachineIntegrationTest.stallTimesOut` |
| C-26 | 闸板完全不回包 | 15 秒后 `TIMEOUT` | `CommandStateMachineIntegrationTest.silentBoardTimesOutDespiteNoReplies` |
| C-27 | 连续 3 次超时 | 产生“连续超时”告警；蓝牙结果不打断计数 | `AlarmIntegrationTest`、`BleTicketIntegrationTest.bleResultsDoNotBreakTheRemoteTimeoutStreak` |
| C-28 | 指令执行中设备被禁用 | 仍可轮询结果 | `RemoteControlApiIntegrationTest.disabledDeviceStillAllowsPollingResult` |

### 对账与重启恢复

| 编号 | 场景 | 期望 | 自动化 |
| --- | --- | --- | --- |
| C-30 | 执行器丢了指令，运行态显示已到位 | 对账补记 `SUCCESS` | `CommandReconcilerIntegrationTest.lostCommandWhoseTargetWasReachedIsSuccess` |
| C-31 | 执行器丢了指令，没有进展 | 超时 + 5 秒宽限后记 `TIMEOUT` | `CommandReconcilerIntegrationTest.lostCommandWithoutProgressTimesOut` |
| C-32 | 下发后看到故障 | 补记 `FAILED` | `CommandReconcilerIntegrationTest.faultSeenAfterIssueFailsTheCommand` |
| C-33 | 运行态在下发之前刷新 | 不能用来判定这条指令 | `CommandReconcilerIntegrationTest.statusRefreshedBeforeIssueIsNotTrusted` |
| C-34 | 仍在超时窗口内 | 留给执行器，不抢 | `CommandReconcilerIntegrationTest.commandsWithinTimeoutWindowAreLeftToTheExecutor` |
| C-35 | 应用重启 | 窗口内的指令继续查询到原截止时刻；已过期的立即对账 | `CommandReconcilerIntegrationTest.recoverResumesTrackingOfRecentCommand`、`recoverFinishesExpiredAndSkipsTracked` |
| C-36 | 积压超过一页 | 分多轮清完 | `CommandReconcilerIntegrationTest.backlogLargerThanOnePageIsDrained` |
| C-37 | 设备离线时下发的指令过期 | 设备重连后不再执行（MQTT 消息过期） | `MqttAccessIntegrationTest.downlinkExpiresWhileDeviceIsOffline` |

### 在线判定（控制的前提）

| 编号 | 场景 | 期望 | 自动化 |
| --- | --- | --- | --- |
| C-40 | 从未上行 | 离线 | `OnlinePolicyTest.neverSeenIsOffline`、`OnlineStateIntegrationTest.judgeWithoutRuntimeIsOffline` |
| C-41 | 超过 24 小时无上行 | 离线，优先于其他判据 | `OnlinePolicyTest.offlineHasHighestPriority`、`OnlineStateIntegrationTest.offlineTakesPriorityOverOnlineSkippingSleep` |
| C-42 | 断开事件，或超过 10 分钟无上行 | 休眠 | `OnlinePolicyTest.disconnectOrSilenceIsSleep`、`OnlineStateIntegrationTest.connectionEventsDriveSleepAndOnline` |
| C-43 | 10 分钟、24 小时恰好到达 | 边界不含（到达即转入下一状态） | `OnlinePolicyTest.boundariesAreExclusive` |
| C-44 | 沉默的设备 | 每 60 秒扫描转入休眠 / 离线，只通知一次 | `OnlineStateIntegrationTest.sweepMovesSilentDeviceToSleepThenOffline`、`sweepIsIdempotentAndPublishesOnce` |
| C-45 | 控制前判定与已存状态不同 | 顺带落库 | `OnlineStateIntegrationTest.judgeBeforeControlPersistsStaleState` |
| C-46 | 业务服务刚启动、自己的 MQTT 还没连上时设备上线 | 上线查询重试，不等 5 分钟 | `StatusSyncIntegrationTest.connectionQueryIsRetriedWhileTheLinkIsNotUpYet`、`failedSendReleasesTheClaimSoTheNextTickRetries` |

## 5. 权限矩阵（P）

规则：PRD 3.2、[permission.md](../biz/permission.md)、[disable-ban.md](../biz/disable-ban.md)。

### 小程序（PRD 3.2）

| 操作 | 主人 | 被授权人（有效期内） | 自动化 |
| --- | --- | --- | --- |
| 查看设备状态与电量 | ✓ | ✓ | `DeviceViewsIntegrationTest.detailAndStatusFollowAccessRules` |
| 远程抬杆 / 落杆 | ✓ | ✓ | `RemoteControlApiIntegrationTest.ownerOpensAndPollsUntilArrived`、`memberCommandRecordsMemberRole` |
| 蓝牙近场控制 | ✓ | ✓ | `BleTicketIntegrationTest.ownerAndMemberGetOneMinuteTickets` |
| 查看操作记录 | 自成为主人起的全部记录 | 只看本人发起的 App 记录 | `OperationRecordsIntegrationTest.ownerSeesAppAndNonAppActionsSinceBecomingOwner`、`memberSeesOnlyOwnAppCommands`、`RemoteControlApiIntegrationTest.membersSeeOnlyTheirOwnCommandsOwnerSeesAll` |
| 修改设备名称、车位号 | ✓ | ✗ 30004 | `DeviceViewsIntegrationTest.onlyOwnerMayUpdateEvenWhenDisabled` |
| 邀请、设置有效期、撤销授权 | ✓ | ✗ 30004（不能再分享） | `InviteIntegrationTest.onlyTheOwnerOfAnEnabledDeviceCanInvite`、端到端第 4 步 |
| 转让、解绑 | ✓ | ✗ 30004 | `ContractAccessMatrixIntegrationTest.ownerOnlyEndpointsRejectMembersAndEndedMembersAreCutOff`、端到端第 4 步 |
| 主动退出授权 | ✗ 10001（应解绑） | ✓ | `MemberIntegrationTest.memberCanQuitButOwnerCannot` |

**契约驱动的全量检查**：`ContractAccessMatrixIntegrationTest` 读取接口契约，对路径含 `{deviceId}` 的每个接口检查未登录、无关的人、被授权人、授权已结束、主人五种身份，契约新增接口时自动纳入，见 [security.md](security.md)。

### 身份与状态

| 编号 | 场景 | 期望 | 自动化 |
| --- | --- | --- | --- |
| P-01 | 与设备无关的人 | 10004，与“设备不存在”的响应完全相同 | `DeviceAccessIntegrationTest.strangerAndMissingDeviceLookTheSame`、`ContractAccessMatrixIntegrationTest.everyDeviceEndpointRejectsAnonymousAndStrangersWithoutLeakingExistence` |
| P-02 | 解绑后的原主人 | 变成无关的人 | `DeviceAccessIntegrationTest.formerOwnerAfterUnbindIsStranger` |
| P-03 | 待激活设备的主人列残留 | 视为没有主人 | `DeviceAccessIntegrationTest.pendingDeviceHasNoOwnerEvenIfOwnerColumnIsStale` |
| P-04 | 被授权人能看、能控制，不能管理 | VIEW / CONTROL 通过，OWNER 级 30004 | `DeviceAccessIntegrationTest.activeMemberMayViewAndControlButNotManage` |
| P-05 | 授权已撤销 / 已过期 / 已退出 | 30005 | `DeviceAccessIntegrationTest.endedMembershipsAreRejected` |
| P-06 | 到期任务还没处理、但已过有效期 | 按有效期拒绝，30005 | `DeviceAccessIntegrationTest.expiredWindowIsRejectedEvenIfStatusStillActive` |
| P-07 | 自定义有效期尚未开始 | 30005 | `DeviceAccessIntegrationTest.notYetStartedMembershipSaysSo` |
| P-08 | 撤销后又重新邀请 | 按新的生效授权 | `DeviceAccessIntegrationTest.revokedThenReinvitedMemberUsesActiveRow` |
| P-09 | 别的设备的授权 | 不算 | `DeviceAccessIntegrationTest.membershipOfOtherDeviceDoesNotCount` |
| P-10 | 设备被禁用 | 控制、邀请、转让、改名拒绝（20002），查看与记录保留 | `DeviceAccessIntegrationTest.disabledDeviceBlocksControlAndOwnerWritesOnly`、`DisableBanIntegrationTest.disabledDeviceKeepsRelationsButRejectsControlInvitesAndTransfers` |
| P-11 | 用户被封禁 | 除退出登录外全部 10010；解封恢复 | `DisableBanIntegrationTest.banBlocksTheUserEverywhereAndUnbanRestoresEverything`、`AppAuthIntegrationTest.bannedUserIsBlockedEverywhereButLogout` |
| P-12 | 主人被封禁 | 被授权人照常使用；主人发出的邀请、转让暂停到解封 | `DisableBanIntegrationTest.bannedOwnerDoesNotStopMembersAndKeepsTheDevice`、`bannedOwnersInvitesAndTransfersArePausedUntilUnban` |
| P-13 | 路径含 `{deviceId}` 却没标权限注解 | 服务启动失败 | `DeviceAccessGuardTest` |
| P-14 | 前端绕过：拼接他人的子资源 ID、夹带字段、改写方法、伪造后台身份头 | 一律无效 | `BypassIntegrationTest` |

### 后台

| 编号 | 场景 | 期望 | 自动化 |
| --- | --- | --- | --- |
| P-20 | 每个后台接口按契约 `x-roles` 限定角色 | 角色外 10003，角色内不被拦 | `ContractAccessMatrixIntegrationTest.everyAdminEndpointEnforcesItsContractRoles` |
| P-21 | 后台接口没标 `@AdminRoles` | 服务启动失败 | `AdminAccessGuardTest` |
| P-22 | 仍在用临时密码 | 除查看本人、改密码、退出外 10003 | `AdminAuthIntegrationTest` |

## 6. 级联规则（K）

规则：PRD 5.5⑧、5.6⑦、5.7④、[transfer-unbind.md](../biz/transfer-unbind.md)、[admin-ops.md](../biz/admin-ops.md)。

| 编号 | 触发 | 待接受邀请 | 有效转让卡片 | 被授权人 | 设备 | 激活码 | 自动化 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| K-01 | 接受转让 | 作废 | 已接受 | 全部撤销；接收人原为被授权人时改为主人 | 换主人，名称保留 | 不变 | `TransferUnbindIntegrationTest.acceptTransfersOwnershipAndClearsDependents`、端到端第 5 步 |
| K-02 | 主人解绑 | 作废 | 作废 | 全部撤销 | 回到待激活，清空名称、车位号 | 不变，凭原码可再绑 | `TransferUnbindIntegrationTest.ownerUnbindReturnsDeviceToStock`、端到端第 6 步 |
| K-03 | 后台强制解绑 | 作废 | 作废 | 全部撤销 | 回到待激活 | 可选重置，旧码失效 | `AdminOpsIntegrationTest.forceUnbindCascadesInOneTransaction`、`forceUnbindCanResetTheActivateCode` |
| K-04 | 发起转让 | 不受影响 | 新卡片；已有有效卡片时 30023 | 不受影响 | 不变 | 不变 | `TransferUnbindIntegrationTest.ownerCreatesOneTransferAtATime` |
| K-05 | 撤销 / 退出 / 到期 | — | — | 该授权结束，立即释放名额 | — | — | `MemberIntegrationTest.revokeEndsAccessAndReleasesQuota`、`memberCanQuitButOwnerCannot`、`expiryJobEndsLapsedMembersOnce` |
| K-06 | 禁用设备 | 保留 | 保留 | 保留，但不能控制 | 已禁用；启用后恢复原状 | 不变 | `DisableBanIntegrationTest.disabledDeviceKeepsRelationsButRejectsControlInvitesAndTransfers` |
| K-07 | 封禁主人 | 暂停（预览显示已作废），解封恢复 | 暂停，解封恢复 | 照常使用 | 不变 | 不变 | `DisableBanIntegrationTest.bannedOwnersInvitesAndTransfersArePausedUntilUnban` |

共同要求：

| 编号 | 要求 | 自动化 |
| --- | --- | --- |
| K-10 | 级联在**同一事务**内完成，中途失败整体回滚 | `AdminOpsIntegrationTest.forceUnbindCascadesInOneTransaction` |
| K-11 | 并发：多人同时接受同一张转让卡片只有一人成功；接受转让与主人解绑同时发生只有一方成功（转让先完成时解绑 10004，解绑先完成时卡片作废 30022），只记一次归属变更 | `TransferUnbindIntegrationTest.concurrentAcceptsHaveOneWinner`、`concurrentAcceptAndUnbindHaveOneWinner` |
| K-12 | 原主人、原被授权人的下一个请求即失去权限 | 端到端第 5、6 步；`DeviceAccessIntegrationTest.formerOwnerAfterUnbindIsStranger` |
| K-13 | 原主人与被撤销的被授权人收到站内消息；解绑消息用清空前的设备名称 | `MessageIntegrationTest.transferNotifiesAllParties`、`unbindUsesTheNameBeforeItWasCleared`、端到端第 5 步 |
| K-14 | 新主人只看到接收之后的操作记录，历史保留 | `RemoteControlApiIntegrationTest.newOwnerDoesNotSeeCommandsBeforeOwnership`、`DeviceViewsIntegrationTest.ownerDoesNotSeeOperationsBeforeOwnershipAndInflightHasNoResult`、端到端第 5 步 |
| K-15 | 写 `ownership_log` | `TransferUnbindIntegrationTest`、`AdminOpsIntegrationTest` |

## 7. 有效期边界（V）

统一规则：**开始时刻起生效（含），结束时刻起失效（不含）**。授权按 `valid_from <= 当前 < valid_to` 判定，卡片按 `当前 < expire_at`；都按时间判定，不等定时任务改状态。

| 编号 | 场景 | 期望 | 自动化 |
| --- | --- | --- | --- |
| V-01 | 授权开始前 1 毫秒 / 开始时刻 | 30005 / 通过 | `ValidityBoundaryIntegrationTest.membershipStartsAtValidFromAndEndsAtValidTo` |
| V-02 | 授权结束前 1 毫秒 / 结束时刻 | 通过 / 30005 | 同上 |
| V-03 | 邀请卡片到期前 1 毫秒 / 到期时刻 | 预览 `VALID`、可接受 / 预览 `EXPIRED`、接受 30012 | `ValidityBoundaryIntegrationTest.inviteCardIsValidUntilTheMillisecondBeforeExpireAt` |
| V-04 | 自定义有效期先于卡片结束 | 有效期结束那一刻起，卡片同样按过期处理（30012） | `ValidityBoundaryIntegrationTest.customPeriodInviteCannotBeAcceptedOnceItsValidToHasPassed` |
| V-05 | 待接受邀请到期 | 到期那一刻起释放名额，不等定时任务 | `ValidityBoundaryIntegrationTest.pendingInviteStopsHoldingQuotaAtItsExpireAt`、`InviteIntegrationTest.quotaCountsPendingInvitesAndReleasesExpiredOnes` |
| V-06 | 转让卡片到期前 1 毫秒 / 到期时刻 | 可接受 / 30020 | `ValidityBoundaryIntegrationTest.transferCardIsValidUntilTheMillisecondBeforeExpireAt` |
| V-07 | 卡片有效期 24 小时（后台参数 `card.ttl_hours`） | 从发出时起算 | `InviteIntegrationTest.ownerCreatesOneTimeShareCard`、`ValidityBoundaryIntegrationTest` |
| V-08 | `RELATIVE` 只能 1 / 7 / 30 天，从**接受时**起算 | 其他值 30011；起止按接受时刻计算 | `InviteIntegrationTest.periodAndRemarkAreValidated`、`acceptingRelativeInviteCreatesMemberFromNow` |
| V-09 | `CUSTOM` 起止按分钟截断；止须晚于起，且晚于当前时间 | 不满足 30011；秒被截掉 | `InviteIntegrationTest.periodAndRemarkAreValidated` |
| V-10 | `CUSTOM` 起早于当前 / 在将来 | 接受后立即生效 / 到点才生效，期间 30005 | `InviteIntegrationTest.permanentAndFutureCustomInvites`、`DeviceAccessIntegrationTest.notYetStartedMembershipSaysSo` |
| V-11 | 修改有效期 | 立即生效；`RELATIVE` 从修改时起算，未开始的同时改为立即开始；`CUSTOM` 起在将来时立即失去访问 | `MemberIntegrationTest.updatePeriodTakesEffectImmediately` |
| V-12 | 到期任务 | 记**到期时刻**而不是处理时刻，多实例只处理一次、只通知一次 | `MemberIntegrationTest.expiryJobEndsLapsedMembersOnce`、`InviteIntegrationTest.expiryJobMarksLapsedInvites`、`TransferUnbindIntegrationTest.expiryJobMarksLapsedTransfers` |
| V-13 | 旧授权已过期、到期任务还没处理时再次邀请同一人 | 先把旧授权置为过期，不挡新邀请 | `InviteIntegrationTest.periodAndRemarkAreValidated` |
| V-14 | 蓝牙票据 60 秒、一次性；手机时间夹到票据窗口内 | 过期或重复使用被拒；迟到的上报在失去权限后仍接受 | `BleTicketIntegrationTest.ownerAndMemberGetOneMinuteTickets`、`phoneTimeIsClampedIntoTheTicketWindowAndOddDurationsDropped`、`lateReportsAreAcceptedAfterAccessIsGone` |
| V-15 | 激活码 5 次错误锁 30 分钟，锁定期间再试不延长 | | `BindIntegrationTest.fifthFailureLocksForFullThirtyMinutesAndLockIsNotExtended` |
| V-16 | 小程序会话 7 天、后台空闲 30 分钟 / 12 小时绝对超时 | 到期 10002 | `TokenAndReplayIntegrationTest.forgedExpiredAndLoggedOutSessionsAreRejected`、`AdminAuthIntegrationTest.sessionExpiresAfterAbsoluteLimit` |

## QA-01 补充的测试

对照上面的用例检查已有测试，补了两处缺口：

- **V-01 至 V-06 恰好的边界**：`ValidityBoundaryIntegrationTest`。之前的测试都用“隔一天”的时刻，没有验证恰好的边界。新测试用固定时钟构造服务，在开始时刻、结束时刻、结束前 1 毫秒分别判定。分别把授权和邀请的比较改成含结束时刻，对应测试都会失败。
- **K-11 接受转让与解绑并发**：`TransferUnbindIntegrationTest.concurrentAcceptAndUnbindHaveOneWinner`。之前只测了多人同时接受。

## 8. 手工与真机测试

以下内容没有自动化，或者依赖外部条件，按里程碑安排手工测试。

| 编号 | 内容 | 依赖 | 何时 |
| --- | --- | --- | --- |
| M-01 | 真机协议：查询、抬杆、落杆、版本；粘包 / 拆包；心跳是否上行；实测时延 | 样机（EXT-01）、[bench.md](../iot/bench.md) | IOT-11 |
| M-02 | 模组 TLS：能否连 8883、是否内置 ISRG Root X1 | EXT-06 | 样机到位后 |
| M-03 | 闸板是否主动上报非平台动作（遥控器、地感） | EXT-12 | IOT-13 |
| M-04 | 蓝牙控制全流程 | 固件票据校验（EXT-04）、GATT 定义（EXT-03） | MP-12 |
| M-05 | 微信真实登录、手机号授权、分享卡片打开 | 小程序主体认证（EXT-10） | 拿到 AppID 后 |
| M-06 | 订阅消息 | 模板审核（EXT-15） | BIZ-18 |
| M-07 | 扫机身二维码绑定 | 二维码方案（EXT-13） | MP-05 |
| M-08 | 小程序真机兼容：iOS / Android 主流机型、深色模式、字体放大、弱网 | 真机 | MP-13 |
| M-09 | 后台全部模块逐页操作（导入、导出、运维操作、用户管理、系统设置、仪表盘） | 测试环境 | QA-05 |
| M-10 | 远程控制成功率与 P95 时延统计 | 内测设备 | QA-03 |
| M-11 | 14 天在线率、续航、信号、流量 | 试点设备 | QA-06 |
| M-12 | 性能：5,000 台在线、峰值 50 条 / 秒，接口 P95 ≤ 300 ms、控制 P95 ≤ 5 秒 | 压测环境 | INF-09 |

QA-05 前按 M-09 和 PRD 6.1 的页面清单，整理一份逐页检查表。
