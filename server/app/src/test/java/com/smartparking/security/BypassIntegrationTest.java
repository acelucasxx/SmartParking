package com.smartparking.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartparking.TestcontainersConfiguration;
import com.smartparking.admin.TestAdminIdentity;
import com.smartparking.common.error.ErrorCode;
import com.smartparking.common.web.AdminRole;
import com.smartparking.iot.DbTime;
import com.smartparking.user.session.SessionStore;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 安全测试（QA-04）：绕过前端直接调接口。前端只是隐藏按钮，服务端必须自己挡住：
 *
 * <ul>
 *   <li>横向越权（IDOR）：用自己的设备 ID 拼上别人设备的成员 / 邀请 / 指令 ID。
 *   <li>多传字段（mass assignment）：改名请求里夹带主人、启用状态、绑定状态。
 *   <li>标记别人的消息已读；用方法改写头（X-HTTP-Method-Override）绕过角色。
 *   <li>伪造后台身份头访问小程序接口。
 * </ul>
 *
 * 各级别的越权（无关的人、被授权人调主人级接口、授权已结束）由 ContractAccessMatrixIntegrationTest 按契约逐个接口检查。
 */
@SpringBootTest(
        properties = {
            "smartparking.mqtt.enabled=false",
            "smartparking.device-event.partitions.enabled=false",
            "smartparking.wechat.mode=mock"
        })
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestAdminIdentity.class})
class BypassIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private SessionStore sessions;

    private long alice;
    private long bob;
    private long aliceDevice;
    private long bobDevice;
    private long bobMember;
    private long bobInvite;
    private long bobCommand;

    @BeforeEach
    void setUp() {
        alice = user();
        bob = user();
        aliceDevice = device(alice);
        bobDevice = device(bob);
        long helper = user();
        jdbc.sql("INSERT INTO device_member (device_id, user_id, remark, valid_from, status, granted_by)"
                        + " VALUES (?, ?, '爸爸', ?, 'ACTIVE', ?)")
                .params(bobDevice, helper, DbTime.toDb(Instant.now().minus(Duration.ofDays(1))), bob)
                .update();
        bobMember = lastId("device_member");
        jdbc.sql("INSERT INTO share_invite (token_hash, device_id, inviter_id, period_type, expire_at)"
                        + " VALUES (?, ?, ?, 'PERMANENT', ?)")
                .params(
                        UUID.randomUUID().toString().replace("-", "") + "0".repeat(32),
                        bobDevice,
                        bob,
                        DbTime.toDb(Instant.now().plus(Duration.ofHours(20))))
                .update();
        bobInvite = lastId("share_invite");
        jdbc.sql("INSERT INTO control_command (device_id, user_id, role, channel, action, status, issued_at)"
                        + " VALUES (?, ?, 'OWNER', 'REMOTE', 'OPEN', 'SUCCESS', NOW(3))")
                .params(bobDevice, bob)
                .update();
        bobCommand = lastId("control_command");
    }

    private long user() {
        String openid = "qa-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO app_user (openid) VALUES (?)").param(openid).update();
        return jdbc.sql("SELECT id FROM app_user WHERE openid = ?")
                .param(openid)
                .query(Long.class)
                .single();
    }

    private long device(long owner) {
        String imei = "86" + String.format("%013d", ThreadLocalRandom.current().nextLong(1_000_000_000_000L));
        jdbc.sql(
                        "INSERT INTO device (sn, imei, model, batch_no, activate_code_hash, bind_status, owner_user_id, owner_since,"
                                + " name) VALUES (?, ?, 'SPG-100', 'QA', 'x', 'BOUND', ?, NOW(3) - INTERVAL 1 DAY, '原名')")
                .params("SN" + imei, imei, owner)
                .update();
        return jdbc.sql("SELECT id FROM device WHERE imei = ?")
                .param(imei)
                .query(Long.class)
                .single();
    }

    private long lastId(String table) {
        return jdbc.sql("SELECT MAX(id) FROM " + table).query(Long.class).single();
    }

    private MockHttpServletResponse as(long userId, MockHttpServletRequestBuilder req) throws Exception {
        String token =
                sessions.create(userId, Duration.ofMinutes(10), Instant.now()).token();
        return mvc.perform(req.header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andReturn()
                .getResponse();
    }

    private String result(MockHttpServletResponse res) throws Exception {
        JsonNode body = json.readTree(res.getContentAsString(StandardCharsets.UTF_8));
        return res.getStatus() + "/" + body.get("code").asInt();
    }

    private static String expect(ErrorCode code) {
        return code.status().value() + "/" + code.code();
    }

    private static MockHttpServletRequestBuilder withJson(MockHttpServletRequestBuilder req, String body) {
        return req.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    // ------------------------------------------------------------ 横向越权

    @Test
    void ownIdsCannotBeCombinedWithOtherDevicesChildIds() throws Exception {
        String notFound = expect(ErrorCode.NOT_FOUND);
        assertThat(result(as(
                        alice,
                        withJson(
                                patch("/api/app/devices/{d}/members/{m}", aliceDevice, bobMember),
                                "{\"remark\":\"改掉\"}"))))
                .isEqualTo(notFound);
        assertThat(result(as(alice, delete("/api/app/devices/{d}/members/{m}", aliceDevice, bobMember))))
                .isEqualTo(notFound);
        assertThat(result(as(alice, delete("/api/app/devices/{d}/invites/{i}", aliceDevice, bobInvite))))
                .isEqualTo(notFound);
        assertThat(result(as(alice, get("/api/app/devices/{d}/commands/{c}", aliceDevice, bobCommand))))
                .isEqualTo(notFound);
        // 都没被改动
        Map<String, Object> m = jdbc.sql("SELECT remark, status FROM device_member WHERE id = ?")
                .param(bobMember)
                .query()
                .singleRow();
        assertThat(m).containsEntry("remark", "爸爸").containsEntry("status", "ACTIVE");
        assertThat(jdbc.sql("SELECT status FROM share_invite WHERE id = ?")
                        .param(bobInvite)
                        .query(String.class)
                        .single())
                .isEqualTo("PENDING");
    }

    // ------------------------------------------------------------ 多传字段

    @Test
    void extraFieldsCannotChangeOwnershipOrState() throws Exception {
        MockHttpServletResponse res = as(
                alice,
                withJson(
                        patch("/api/app/devices/{d}", aliceDevice),
                        "{\"name\":\"新名字\",\"ownerUserId\":" + bob
                                + ",\"enabled\":false,\"bindStatus\":\"PENDING\",\"role\":\"OWNER\"}"));
        // 不论接受还是拒绝，主人、启用与绑定状态都不能被改
        assertThat(res.getStatus()).isIn(200, 400);
        Map<String, Object> d = jdbc.sql("SELECT owner_user_id, enabled, bind_status FROM device WHERE id = ?")
                .param(aliceDevice)
                .query()
                .singleRow();
        assertThat(((Number) d.get("owner_user_id")).longValue()).isEqualTo(alice);
        assertThat(d.get("enabled")).isIn(true, 1, (byte) 1);
        assertThat(d.get("bind_status")).isEqualTo("BOUND");
        // 邀请时自己定有效期之外的字段（如直接指定被授权人）也无效：只能生成卡片
        MockHttpServletResponse invite = as(
                alice,
                withJson(
                        post("/api/app/devices/{d}/invites", aliceDevice),
                        "{\"period\":{\"type\":\"PERMANENT\"},\"userId\":" + bob + ",\"status\":\"ACCEPTED\"}"));
        assertThat(invite.getStatus()).isIn(200, 400);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM device_member WHERE device_id = ?")
                        .param(aliceDevice)
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    // ------------------------------------------------------------ 消息、改写头、伪造身份

    @Test
    void cannotReadOrMarkOthersMessages() throws Exception {
        jdbc.sql(
                        "INSERT INTO app_message (user_id, type, device_id, title, content) VALUES (?, 'SYSTEM', ?, 'Bob', 'x')")
                .params(bob, bobDevice)
                .update();
        long bobMessage = lastId("app_message");
        assertThat(result(as(alice, withJson(post("/api/app/messages/read"), "{\"ids\":[" + bobMessage + "]}"))))
                .isEqualTo("200/0");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM app_message WHERE id = ? AND read_at IS NULL")
                        .param(bobMessage)
                        .query(Integer.class)
                        .single())
                .as("别人的消息仍是未读")
                .isEqualTo(1);
        String list = as(alice, get("/api/app/messages")).getContentAsString(StandardCharsets.UTF_8);
        assertThat(list).doesNotContain("\"id\":" + bobMessage + ",");
    }

    @Test
    void methodOverrideDoesNotSkipPermissionChecks() throws Exception {
        long member = user();
        jdbc.sql(
                        "INSERT INTO device_member (device_id, user_id, valid_from, status, granted_by) VALUES (?, ?, ?, 'ACTIVE', ?)")
                .params(aliceDevice, member, DbTime.toDb(Instant.now().minus(Duration.ofDays(1))), alice)
                .update();
        // 被授权人用 POST + X-HTTP-Method-Override: PATCH 改名：仍按 PATCH 判定为主人级接口
        assertThat(result(as(
                        member,
                        withJson(post("/api/app/devices/{d}", aliceDevice), "{\"name\":\"x\"}")
                                .header("X-HTTP-Method-Override", "PATCH"))))
                .isEqualTo(expect(ErrorCode.NOT_OWNER));
        // 改写成 DELETE 不被接受（只支持 POST → PATCH）
        MockHttpServletResponse del = as(
                alice,
                post("/api/app/devices/{d}/members/{m}", aliceDevice, 1).header("X-HTTP-Method-Override", "DELETE"));
        assertThat(del.getStatus()).isNotEqualTo(200);
        assertThat(jdbc.sql("SELECT name FROM device WHERE id = ?")
                        .param(aliceDevice)
                        .query(String.class)
                        .single())
                .isEqualTo("原名");
    }

    @Test
    void adminIdentityHeaderMeansNothingOnAppApis() throws Exception {
        // 后台身份只在 /api/admin/** 上由会话拦截器写入；小程序接口只认小程序会话
        MockHttpServletResponse res = mvc.perform(get("/api/app/devices/{d}", aliceDevice)
                        .header(TestAdminIdentity.HEADER, TestAdminIdentity.header(1, AdminRole.SUPER_ADMIN, "伪造")))
                .andReturn()
                .getResponse();
        assertThat(result(res)).isEqualTo(expect(ErrorCode.UNAUTHORIZED));
    }
}
