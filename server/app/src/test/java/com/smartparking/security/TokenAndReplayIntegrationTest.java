package com.smartparking.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartparking.TestcontainersConfiguration;
import com.smartparking.common.error.ErrorCode;
import com.smartparking.user.session.SessionStore;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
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
 * 安全测试（QA-04）：token 猜测与重放。
 *
 * <ul>
 *   <li>伪造、随机、过期、已退出的登录 token 一律 10002；小程序 token 不能用于后台。
 *   <li>邀请 / 转让卡片 token 是 256 位随机数、库里只存哈希：随机猜测全部 10004，格式异常的也不报 500。
 *   <li>卡片一次性：被接受后，同一人再用 30015 / 30016，其他人再用 30013 / 30021。
 * </ul>
 *
 * 激活码爆破（按 SN 计数、5 次锁定 30 分钟、并发不超额）与后台登录爆破（连续 5 次锁定）分别在 BindIntegrationTest、
 * AdminAuthIntegrationTest 覆盖；蓝牙票据一次性与他人票据在 BleTicketIntegrationTest 覆盖。
 */
@SpringBootTest(
        properties = {
            "smartparking.mqtt.enabled=false",
            "smartparking.device-event.partitions.enabled=false",
            "smartparking.settings.cache-ttl=0s",
            "smartparking.wechat.mode=mock"
        })
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class TokenAndReplayIntegrationTest {

    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private SessionStore sessions;

    private long owner;
    private long device;

    @BeforeEach
    void setUp() {
        jdbc.sql("UPDATE system_config SET config_value = '5' WHERE config_key = 'member.max_per_device'")
                .update();
        owner = user();
        String imei = "86" + String.format("%013d", ThreadLocalRandom.current().nextLong(1_000_000_000_000L));
        jdbc.sql(
                        "INSERT INTO device (sn, imei, model, batch_no, activate_code_hash, bind_status, owner_user_id, owner_since,"
                                + " name) VALUES (?, ?, 'SPG-100', 'QA', 'x', 'BOUND', ?, NOW(3) - INTERVAL 1 DAY, '家里车位')")
                .params("SN" + imei, imei, owner)
                .update();
        device = jdbc.sql("SELECT id FROM device WHERE imei = ?")
                .param(imei)
                .query(Long.class)
                .single();
    }

    private long user() {
        String openid = "qa-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO app_user (openid) VALUES (?)").param(openid).update();
        return jdbc.sql("SELECT id FROM app_user WHERE openid = ?")
                .param(openid)
                .query(Long.class)
                .single();
    }

    private String token(long userId) {
        return sessions.create(userId, Duration.ofMinutes(10), Instant.now()).token();
    }

    private MockHttpServletResponse as(String token, MockHttpServletRequestBuilder req) throws Exception {
        if (token != null) {
            req.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mvc.perform(req).andReturn().getResponse();
    }

    private String result(MockHttpServletResponse res) throws Exception {
        JsonNode body = json.readTree(res.getContentAsString(StandardCharsets.UTF_8));
        return res.getStatus() + "/" + body.get("code").asInt();
    }

    private static String expect(ErrorCode code) {
        return code.status().value() + "/" + code.code();
    }

    private JsonNode data(MockHttpServletResponse res) throws Exception {
        assertThat(res.getStatus())
                .as(res.getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo(200);
        return json.readTree(res.getContentAsString(StandardCharsets.UTF_8)).get("data");
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    // ------------------------------------------------------------ 登录 token

    @Test
    void forgedExpiredAndLoggedOutSessionsAreRejected() throws Exception {
        String unauthorized = expect(ErrorCode.UNAUTHORIZED);
        List<String> forged = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            forged.add(randomToken());
        }
        forged.add("");
        forged.add("null");
        forged.add("eyJhbGciOiJub25lIn0.eyJzdWIiOiIxIn0.");
        forged.add("x".repeat(5000));
        for (String t : forged) {
            assertThat(result(as(t, get("/api/app/devices")))).as(t).isEqualTo(unauthorized);
            assertThat(result(as(t, get("/api/admin/dashboard")))).as(t).isEqualTo(unauthorized);
        }
        // 小程序 token 不能用于后台（两套会话互不相通）
        String app = token(owner);
        assertThat(result(as(app, get("/api/app/devices")))).isEqualTo("200/0");
        assertThat(result(as(app, get("/api/admin/dashboard")))).isEqualTo(unauthorized);
        // 过期：会话的有效期由 Redis 的过期时间决定，到点即失效
        String expiring =
                sessions.create(owner, Duration.ofMillis(300), Instant.now()).token();
        assertThat(result(as(expiring, get("/api/app/devices")))).isEqualTo("200/0");
        Thread.sleep(600);
        assertThat(result(as(expiring, get("/api/app/devices")))).isEqualTo(unauthorized);
        // 退出后重放
        assertThat(result(as(app, post("/api/app/auth/logout")))).isEqualTo("200/0");
        assertThat(result(as(app, get("/api/app/devices")))).isEqualTo(unauthorized);
    }

    // ------------------------------------------------------------ 卡片 token

    @Test
    void guessedCardTokensFindNothing() throws Exception {
        String stranger = token(user());
        String notFound = expect(ErrorCode.NOT_FOUND);
        // 先发出一张真实的邀请与转让，确认猜测不会撞上
        data(as(
                token(owner),
                post("/api/app/devices/{id}/invites", device)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"period\":{\"type\":\"PERMANENT\"}}")));
        data(as(token(owner), post("/api/app/devices/{id}/transfer", device)));
        for (int i = 0; i < 100; i++) {
            String t = randomToken();
            assertThat(result(as(stranger, get("/api/app/invites/{t}", t)))).isEqualTo(notFound);
            assertThat(result(as(stranger, post("/api/app/invites/{t}/accept", t))))
                    .isEqualTo(notFound);
            assertThat(result(as(stranger, get("/api/app/transfers/{t}", t)))).isEqualTo(notFound);
            assertThat(result(as(stranger, post("/api/app/transfers/{t}/accept", t))))
                    .isEqualTo(notFound);
        }
        // 格式异常：过短、过长、非法字符、SQL 片段，都按不存在处理，不报 500
        for (String t : List.of("a", "x".repeat(300), "' OR '1'='1", "%00", "..%2F..%2Fetc")) {
            for (String path : List.of("/api/app/invites/{t}", "/api/app/transfers/{t}")) {
                MockHttpServletResponse res = as(stranger, get(path, t));
                assertThat(res.getStatus()).as(path + " " + t).isLessThan(500);
            }
        }
        assertThat(jdbc.sql("SELECT COUNT(*) FROM device_member WHERE device_id = ?")
                        .param(device)
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    void cardTokensAreHashedAtRest() throws Exception {
        String t = data(as(
                        token(owner),
                        post("/api/app/devices/{id}/invites", device)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"period\":{\"type\":\"PERMANENT\"}}")))
                .get("token")
                .asText();
        // ≥ 128 位随机（43 个 URL 安全 Base64 字符 = 256 位），库里查不到明文
        assertThat(t).matches("[A-Za-z0-9_-]{43}");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM share_invite WHERE token_hash = ?")
                        .param(t)
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    void acceptedInviteCannotBeReplayed() throws Exception {
        long member = user();
        long other = user();
        String t = data(as(
                        token(owner),
                        post("/api/app/devices/{id}/invites", device)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"period\":{\"type\":\"PERMANENT\"}}")))
                .get("token")
                .asText();
        data(as(token(member), post("/api/app/invites/{t}/accept", t)));
        assertThat(result(as(token(member), post("/api/app/invites/{t}/accept", t))))
                .isEqualTo(expect(ErrorCode.ALREADY_MEMBER));
        assertThat(result(as(token(other), post("/api/app/invites/{t}/accept", t))))
                .isEqualTo(expect(ErrorCode.INVITE_USED));
        assertThat(result(as(token(owner), post("/api/app/invites/{t}/accept", t))))
                .isEqualTo(expect(ErrorCode.CANNOT_ACCEPT_OWN));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM device_member WHERE device_id = ?")
                        .param(device)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    void acceptedTransferCannotBeReplayed() throws Exception {
        long receiver = user();
        long other = user();
        String t = data(as(token(owner), post("/api/app/devices/{id}/transfer", device)))
                .get("token")
                .asText();
        data(as(token(receiver), post("/api/app/transfers/{t}/accept", t)));
        assertThat(result(as(token(other), post("/api/app/transfers/{t}/accept", t))))
                .isEqualTo(expect(ErrorCode.TRANSFER_USED));
        // 原主人想用旧卡片“收回”设备：自己发起的，拒绝
        assertThat(result(as(token(owner), post("/api/app/transfers/{t}/accept", t))))
                .isEqualTo(expect(ErrorCode.CANNOT_ACCEPT_OWN));
        assertThat(result(as(token(receiver), post("/api/app/transfers/{t}/accept", t))))
                .isEqualTo(expect(ErrorCode.CANNOT_ACCEPT_OWN));
        assertThat(jdbc.sql("SELECT owner_user_id FROM device WHERE id = ?")
                        .param(device)
                        .query(Long.class)
                        .single())
                .isEqualTo(receiver);
        // 原主人立即失去权限
        assertThat(result(as(token(owner), get("/api/app/devices/{id}", device))))
                .isEqualTo(expect(ErrorCode.NOT_FOUND));
    }
}
