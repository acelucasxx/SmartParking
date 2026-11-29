package com.smartparking.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartparking.dtusim.DtuSimulator;
import com.smartparking.dtusim.Imeis;
import com.smartparking.dtusim.SimulatorConfig;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * 一台设备的完整生命周期（QA-02）：后台录入 → 主人绑定 → 联网 → 远程控制 → 授权被授权人 → 转让 → 解绑 → 重新绑定。
 *
 * <p>黑盒：只通过契约里的 HTTP 接口与 MQTT 访问目标环境，设备由 DTU 模拟器在本进程内冒充，经 EMQX 一机一密认证接入。
 * 每次运行都用新的 SN / IMEI 与新的小程序用户（mock 登录 {@code test:<名字>}），互不影响，也不依赖库里已有数据。
 * 目标环境须以 {@code smartparking.wechat.mode=mock} 运行。步骤按顺序执行，前一步失败时后面的步骤跳过意义不大，直接看第一处失败。
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("端到端：绑定 → 控制 → 授权 → 转让 → 解绑")
class JourneyE2eTest {

    private static final Duration ONLINE_TIMEOUT = Duration.ofSeconds(75);
    private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(20);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final E2eConfig config = E2eConfig.fromEnv(System.getenv());
    private final String run = Long.toString(System.currentTimeMillis(), 36).toUpperCase();

    private DtuSimulator simulator;
    private String sn;
    private String activateCode;
    private long deviceId;

    private Api owner;
    private Api member;
    private Api heir;

    @BeforeAll
    void createDeviceAndConnectSimulator() throws Exception {
        System.out.println("目标环境 " + config + "，本次运行 " + run);
        Api admin = adminSession();

        sn = "E2E" + run + randomDigits(4);
        String imei = Imeis.sequence("86" + randomDigits(12), 1).get(0);
        JsonNode created = admin.post(
                        "/devices", Map.of("sn", sn, "imei", imei, "model", "SP-G1", "batchNo", "E2E-" + run))
                .ok();
        activateCode = created.path("activateCode").asText();
        assertThat(activateCode).hasSize(8);
        System.out.println("已录入设备 " + sn + " / " + imei);

        // 设备须先登记才能通过 EMQX 认证；动作耗时缩短到 500 ms，其余与真机默认一致（不主动上报，靠云端查询）
        SimulatorConfig sim = new SimulatorConfig(
                config.broker(), List.of(imei), 500, true, false, false, 30, 2000, config.deviceSecretKey());
        simulator = new DtuSimulator(sim);
        simulator.start();
        await(
                "模拟器连上 " + config.broker(),
                Duration.ofSeconds(20),
                () -> simulator.devices().get(0).isConnected());
    }

    @AfterAll
    void stopSimulator() {
        if (simulator != null) {
            simulator.close();
        }
    }

    @Test
    @Order(1)
    @DisplayName("主人：登录、授权手机号、扫码预览、激活码错误被拒、绑定成功")
    void ownerBindsTheDevice() {
        owner = appUser("owner");

        assertThat(owner.get("/bind/" + sn).ok().path("state").asText()).isEqualTo("BINDABLE");
        owner.post("/bind", Map.of("sn", sn, "activateCode", wrongCode(activateCode)))
                .fails(30001);

        JsonNode card = owner.post("/bind", Map.of("sn", sn, "activateCode", activateCode))
                .ok();
        deviceId = card.path("id").asLong();
        assertThat(card.path("role").asText()).isEqualTo("OWNER");
        assertThat(card.path("sn").asText()).isEqualTo(sn);

        JsonNode preview = owner.get("/bind/" + sn).ok();
        assertThat(preview.path("state").asText()).isEqualTo("BOUND_BY_ME");
        assertThat(preview.path("deviceId").asLong()).isEqualTo(deviceId);
        assertThat(owner.get("/devices").ok().findValuesAsText("sn")).contains(sn);
    }

    @Test
    @Order(2)
    @DisplayName("联网：云端查询到设备状态，在线、落杆")
    void deviceComesOnline() {
        JsonNode status = awaitStatus(
                owner,
                s -> "ONLINE".equals(s.path("onlineState").asText())
                        && !s.path("statusRefreshedAt").isNull()
                        && !s.path("statusRefreshedAt").isMissingNode());
        assertThat(status.path("gateStatus").asText()).isEqualTo("CLOSED");
        assertThat(status.path("enabled").asBoolean()).isTrue();
    }

    @Test
    @Order(3)
    @DisplayName("远程控制：抬杆、重试复用同一幂等键不重复下发、落杆")
    void ownerControlsTheGate() {
        String key = UUID.randomUUID().toString();
        JsonNode open = owner.post(commands(), Map.of("action", "OPEN", "idempotencyKey", key))
                .ok();
        assertThat(awaitCommand(owner, open.path("id").asLong()).path("status").asText())
                .isEqualTo("SUCCESS");
        assertThat(owner.get(status()).ok().path("gateStatus").asText()).isEqualTo("OPENED");

        JsonNode retry = owner.post(commands(), Map.of("action", "OPEN", "idempotencyKey", key))
                .ok();
        assertThat(retry.path("id").asLong())
                .as("同一幂等键返回同一条指令")
                .isEqualTo(open.path("id").asLong());

        JsonNode close = owner.post(
                        commands(),
                        Map.of(
                                "action",
                                "CLOSE",
                                "idempotencyKey",
                                UUID.randomUUID().toString()))
                .ok();
        assertThat(awaitCommand(owner, close.path("id").asLong()).path("status").asText())
                .isEqualTo("SUCCESS");
        assertThat(owner.get(status()).ok().path("gateStatus").asText()).isEqualTo("CLOSED");

        JsonNode records = owner.get("/devices/" + deviceId + "/records").ok();
        assertThat(records.path("total").asInt()).as("操作记录").isGreaterThanOrEqualTo(2);
    }

    @Test
    @Order(4)
    @DisplayName("授权：主人发邀请，被授权人预览、接受、远程控制；不能做主人级操作；不能重复接受")
    void ownerInvitesAMember() {
        JsonNode card = owner.post(
                        "/devices/" + deviceId + "/invites",
                        Map.of("period", Map.of("type", "PERMANENT"), "remark", "E2E"))
                .ok();
        String token = card.path("token").asText();

        member = appUser("member");
        assertThat(member.get("/invites/" + token).ok().path("state").asText()).isEqualTo("VALID");
        owner.post("/invites/" + token + "/accept", null).fails(30016);

        JsonNode accepted = member.post("/invites/" + token + "/accept", null).ok();
        assertThat(accepted.path("id").asLong()).isEqualTo(deviceId);
        assertThat(accepted.path("role").asText()).isEqualTo("MEMBER");
        member.post("/invites/" + token + "/accept", null).fails(30015);

        JsonNode open = member.post(
                        commands(),
                        Map.of(
                                "action",
                                "OPEN",
                                "idempotencyKey",
                                UUID.randomUUID().toString()))
                .ok();
        assertThat(awaitCommand(member, open.path("id").asLong()).path("status").asText())
                .isEqualTo("SUCCESS");
        JsonNode close = member.post(
                        commands(),
                        Map.of(
                                "action",
                                "CLOSE",
                                "idempotencyKey",
                                UUID.randomUUID().toString()))
                .ok();
        assertThat(awaitCommand(member, close.path("id").asLong())
                        .path("status")
                        .asText())
                .isEqualTo("SUCCESS");

        member.post("/devices/" + deviceId + "/invites", Map.of("period", Map.of("type", "PERMANENT")))
                .fails(30004);
        member.post("/devices/" + deviceId + "/transfer", null).fails(30004);
        member.post("/devices/" + deviceId + "/unbind", null).fails(30004);

        JsonNode overview = owner.get("/devices/" + deviceId + "/members").ok();
        assertThat(overview.path("members").size()).as("生效的被授权人").isEqualTo(1);
        assertThat(overview.path("invites").size()).as("邀请已被接受，不再待接受").isZero();
        assertThat(overview.path("used").asInt()).isEqualTo(1);
    }

    @Test
    @Order(5)
    @DisplayName("转让：新主人接受后，原主人失去设备，被授权人被撤销并收到通知，卡片不能重放")
    void ownerTransfersTheDevice() {
        String token = owner.post("/devices/" + deviceId + "/transfer", null)
                .ok()
                .path("token")
                .asText();
        owner.post("/devices/" + deviceId + "/transfer", null).fails(30023);

        heir = appUser("heir");
        assertThat(heir.get("/transfers/" + token).ok().path("state").asText()).isEqualTo("VALID");
        JsonNode card = heir.post("/transfers/" + token + "/accept", null).ok();
        assertThat(card.path("role").asText()).isEqualTo("OWNER");

        heir.post("/transfers/" + token + "/accept", null).fails(30016);
        member.post("/transfers/" + token + "/accept", null).fails(30021);

        owner.get(status()).fails(10004);
        owner.post(
                        commands(),
                        Map.of(
                                "action",
                                "OPEN",
                                "idempotencyKey",
                                UUID.randomUUID().toString()))
                .fails(10004);
        member.get(status()).fails(30005);
        assertThat(member.get("/messages/unread-count").ok().path("count").asInt())
                .as("被撤销的被授权人收到站内消息")
                .isPositive();
        assertThat(owner.get("/messages/unread-count").ok().path("count").asInt())
                .as("原主人收到站内消息")
                .isPositive();

        JsonNode open = heir.post(
                        commands(),
                        Map.of(
                                "action",
                                "OPEN",
                                "idempotencyKey",
                                UUID.randomUUID().toString()))
                .ok();
        assertThat(awaitCommand(heir, open.path("id").asLong()).path("status").asText())
                .isEqualTo("SUCCESS");
        JsonNode close = heir.post(
                        commands(),
                        Map.of(
                                "action",
                                "CLOSE",
                                "idempotencyKey",
                                UUID.randomUUID().toString()))
                .ok();
        assertThat(awaitCommand(heir, close.path("id").asLong()).path("status").asText())
                .isEqualTo("SUCCESS");
        assertThat(heir.get("/devices/" + deviceId + "/records")
                        .ok()
                        .path("total")
                        .asInt())
                .as("新主人只看到接收之后的操作记录")
                .isEqualTo(2);
    }

    @Test
    @Order(6)
    @DisplayName("解绑：新主人解绑后设备回到待激活，凭原激活码可以重新绑定")
    void heirUnbindsAndTheDeviceCanBeBoundAgain() {
        heir.post("/devices/" + deviceId + "/unbind", null).ok();
        heir.get(status()).fails(10004);
        assertThat(heir.get("/devices").ok().findValuesAsText("sn")).doesNotContain(sn);
        assertThat(owner.get("/bind/" + sn).ok().path("state").asText()).isEqualTo("BINDABLE");

        JsonNode card = owner.post("/bind", Map.of("sn", sn, "activateCode", activateCode))
                .ok();
        assertThat(card.path("role").asText()).isEqualTo("OWNER");
        assertThat(card.path("name").isNull() || card.path("name").isMissingNode())
                .as("解绑清空了名称")
                .isTrue();
        assertThat(heir.get("/bind/" + sn).ok().path("state").asText()).isEqualTo("BOUND_BY_OTHER");

        // 收尾：解绑，留下一台待激活的测试设备（批次 E2E-<运行编号>）
        owner.post("/devices/" + deviceId + "/unbind", null).ok();
    }

    // ------------------------------------------------------------------ helpers

    private Api adminSession() {
        Api anonymous = Api.admin(config);
        JsonNode login = anonymous
                .post("/auth/login", Map.of("username", config.adminUsername(), "password", config.adminPassword()))
                .ok();
        Api admin = anonymous.as(login.path("token").asText());
        if (login.path("admin").path("mustChangePassword").asBoolean()) {
            if (config.adminNewPassword() == null) {
                fail("后台账号 " + config.adminUsername() + " 仍在用临时密码：先登录后台修改密码，"
                        + "或在一次性环境中设置 E2E_ADMIN_NEW_PASSWORD 由测试修改");
            }
            admin.put(
                            "/auth/password",
                            Map.of("oldPassword", config.adminPassword(), "newPassword", config.adminNewPassword()))
                    .ok();
        }
        return admin;
    }

    /** 新的小程序用户：mock 登录 {@code test:<名字>}，授权一个随机手机号（mock 下 code 为 11 位手机号时返回该号码） */
    private Api appUser(String role) {
        Api anonymous = Api.app(config);
        String token = anonymous
                .post("/auth/login", Map.of("code", "test:e2e-" + role + "-" + run))
                .ok()
                .path("token")
                .asText();
        Api user = anonymous.as(token);
        JsonNode profile = user.post("/auth/phone", Map.of("code", "139" + randomDigits(8)))
                .ok();
        assertThat(profile.path("phoneBound").asBoolean()).isTrue();
        return user;
    }

    private String commands() {
        return "/devices/" + deviceId + "/commands";
    }

    private String status() {
        return "/devices/" + deviceId + "/status";
    }

    private JsonNode awaitStatus(Api api, Predicate<JsonNode> ready) {
        JsonNode[] last = new JsonNode[1];
        await(() -> "设备联网，最后一次状态 " + last[0], ONLINE_TIMEOUT, () -> {
            last[0] = api.get(status()).ok();
            return ready.test(last[0]);
        });
        return last[0];
    }

    private JsonNode awaitCommand(Api api, long commandId) {
        JsonNode[] last = new JsonNode[1];
        await(() -> "指令 " + commandId + " 终结，最后一次 " + last[0], COMMAND_TIMEOUT, () -> {
            last[0] = api.get(commands() + "/" + commandId).ok();
            return List.of("SUCCESS", "FAILED", "TIMEOUT")
                    .contains(last[0].path("status").asText());
        });
        return last[0];
    }

    private static void await(String what, Duration timeout, java.util.function.BooleanSupplier condition) {
        await(() -> what, timeout, condition);
    }

    private static void await(
            java.util.function.Supplier<String> what, Duration timeout, java.util.function.BooleanSupplier condition) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        fail("等待超时（" + timeout.toSeconds() + " 秒）：" + what.get());
    }

    private static String randomDigits(int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            sb.append(RANDOM.nextInt(10));
        }
        return sb.toString();
    }

    /** 与正确激活码同长度、同字符集，但一定不同 */
    private static String wrongCode(String code) {
        char first = code.charAt(0) == 'Z' ? 'Y' : 'Z';
        return first + code.substring(1);
    }
}
