package com.smartparking.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartparking.TestcontainersConfiguration;
import com.smartparking.admin.TestAdminIdentity;
import com.smartparking.common.error.ErrorCode;
import com.smartparking.common.web.AdminRole;
import com.smartparking.iot.DbTime;
import com.smartparking.user.session.SessionStore;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.yaml.snakeyaml.Yaml;

/**
 * 安全测试（QA-04）：按接口契约逐个接口检查越权，契约新增接口时自动纳入。
 *
 * <ul>
 *   <li>小程序：路径含 {@code {deviceId}} 的每个接口，未登录 401 / 10002；与设备无关的人 10004，且与“设备不存在”的响应完全相同，
 *       不透露设备是否存在、是否被禁用；被授权人调用主人级接口（契约 x-error-codes 含 30004）30004；授权已结束的被授权人 30004 /
 *       30005（PRD 9、docs/biz/permission.md）。
 *   <li>后台：每个声明了 x-roles 的接口，未登录 401 / 10002；不在 x-roles 内的角色 403 / 10003；在 x-roles 内的角色不被角色拦截（防止
 *       {@code @AdminRoles} 比契约更严或更松）。
 * </ul>
 *
 * 其余路径参数一律用不存在的 ID，允许的调用也只会落到 10001 / 10004 等错误上，不产生副作用。
 */
@SpringBootTest(
        properties = {
            "smartparking.mqtt.enabled=false",
            "smartparking.device-event.partitions.enabled=false",
            "smartparking.wechat.mode=mock"
        })
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestAdminIdentity.class})
class ContractAccessMatrixIntegrationTest {

    private static final Set<String> METHODS = Set.of("get", "post", "put", "patch", "delete");
    /** 其余路径参数（指令、成员、邀请等）用一个不存在的 ID */
    private static final String MISSING_ID = "987654321";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private SessionStore sessions;

    private long device;
    private String ownerToken;
    private String memberToken;
    private String endedMemberToken;
    private String strangerToken;

    record Operation(String method, String path, List<String> roles, List<Integer> errorCodes) {

        String label() {
            return method.toUpperCase() + " " + path;
        }
    }

    // ------------------------------------------------------------ 契约

    @SuppressWarnings("unchecked")
    private static List<Operation> operations(String file) throws IOException {
        Path dir = Path.of(System.getProperty("smartparking.apiDir"));
        Map<String, Object> doc;
        try (InputStream in = Files.newInputStream(dir.resolve(file))) {
            doc = new Yaml().load(in);
        }
        Map<String, Map<String, Object>> paths = (Map<String, Map<String, Object>>) doc.get("paths");
        List<Operation> ops = new ArrayList<>();
        paths.forEach((path, item) -> item.forEach((method, raw) -> {
            if (!METHODS.contains(method)) {
                return;
            }
            Map<String, Object> op = (Map<String, Object>) raw;
            List<String> roles = op.containsKey("x-roles") ? (List<String>) op.get("x-roles") : null;
            List<Integer> codes = op.containsKey("x-error-codes") ? (List<Integer>) op.get("x-error-codes") : List.of();
            ops.add(new Operation(method, path, roles, codes));
        }));
        return ops;
    }

    // ------------------------------------------------------------ 造数据

    @BeforeEach
    void setUp() {
        long owner = user();
        long member = user();
        long ended = user();
        long stranger = user();
        String imei = "86" + String.format("%013d", ThreadLocalRandom.current().nextLong(1_000_000_000_000L));
        jdbc.sql(
                        "INSERT INTO device (sn, imei, model, batch_no, activate_code_hash, bind_status, owner_user_id, owner_since)"
                                + " VALUES (?, ?, 'SPG-100', 'QA', 'x', 'BOUND', ?, NOW(3) - INTERVAL 1 DAY)")
                .params("SN" + imei, imei, owner)
                .update();
        device = jdbc.sql("SELECT id FROM device WHERE imei = ?")
                .param(imei)
                .query(Long.class)
                .single();
        grant(member, "ACTIVE", null);
        grant(ended, "REVOKED", Instant.now().minus(Duration.ofDays(1)));
        ownerToken = token(owner);
        memberToken = token(member);
        endedMemberToken = token(ended);
        strangerToken = token(stranger);
    }

    private long user() {
        String openid = "qa-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO app_user (openid) VALUES (?)").param(openid).update();
        return jdbc.sql("SELECT id FROM app_user WHERE openid = ?")
                .param(openid)
                .query(Long.class)
                .single();
    }

    private void grant(long userId, String status, Instant endedAt) {
        jdbc.sql("INSERT INTO device_member (device_id, user_id, valid_from, status, granted_by, ended_at)"
                        + " SELECT ?, ?, ?, ?, owner_user_id, ? FROM device WHERE id = ?")
                .params(
                        device,
                        userId,
                        DbTime.toDb(Instant.now().minus(Duration.ofDays(10))),
                        status,
                        endedAt == null ? null : DbTime.toDb(endedAt),
                        device)
                .update();
    }

    private String token(long userId) {
        return sessions.create(userId, Duration.ofMinutes(10), Instant.now()).token();
    }

    // ------------------------------------------------------------ 请求

    private MockHttpServletRequestBuilder build(String base, Operation op, String deviceId) {
        String path = base + op.path().replace("{deviceId}", deviceId).replaceAll("\\{[A-Za-z]+}", MISSING_ID);
        MockHttpServletRequestBuilder req =
                request(HttpMethod.valueOf(op.method().toUpperCase()), path);
        if (path.endsWith("/device-imports") && op.method().equals("post")) {
            // 上传接口：用 multipart 才能走到登录与角色拦截器（不带文件，允许的角色落到 10001）
            req.contentType(MediaType.MULTIPART_FORM_DATA);
        } else if (!op.method().equals("get") && !op.method().equals("delete")) {
            req.contentType(MediaType.APPLICATION_JSON).content("{}");
        }
        return req;
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req).andReturn().getResponse();
    }

    private Integer code(MockHttpServletResponse res) throws Exception {
        String body = res.getContentAsString(StandardCharsets.UTF_8);
        if (body.isEmpty() || !body.startsWith("{")) {
            return null;
        }
        JsonNode node = json.readTree(body).get("code");
        return node == null ? null : node.asInt();
    }

    private static String expect(ErrorCode code) {
        return code.status().value() + "/" + code.code();
    }

    private String actual(MockHttpServletResponse res) throws Exception {
        return res.getStatus() + "/" + code(res);
    }

    // ------------------------------------------------------------ 小程序

    private List<Operation> deviceOps() throws IOException {
        List<Operation> ops = operations("openapi-app.yaml").stream()
                .filter(op -> op.path().contains("{deviceId}"))
                .toList();
        // 契约里设备相关的接口不止十几个；数量骤降说明解析出了问题
        assertThat(ops).hasSizeGreaterThan(15);
        return ops;
    }

    @Test
    void everyDeviceEndpointRejectsAnonymousAndStrangersWithoutLeakingExistence() throws Exception {
        long missing = device + 1_000_000;
        jdbc.sql("UPDATE device SET enabled = 0 WHERE id = ?").param(device).update();
        List<String> failures = new ArrayList<>();
        for (Operation op : deviceOps()) {
            String anonymous = actual(perform(build("/api/app", op, String.valueOf(device))));
            if (!anonymous.equals(expect(ErrorCode.UNAUTHORIZED))) {
                failures.add(op.label() + " 未登录 → " + anonymous);
            }
            MockHttpServletResponse stranger = perform(build("/api/app", op, String.valueOf(device))
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + strangerToken));
            MockHttpServletResponse none = perform(build("/api/app", op, String.valueOf(missing))
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + strangerToken));
            if (!actual(stranger).equals(expect(ErrorCode.NOT_FOUND))) {
                failures.add(op.label() + " 无关的人 → " + actual(stranger));
            }
            // 已禁用的设备与不存在的设备，对无关的人给出完全相同的响应
            String a = stranger.getContentAsString(StandardCharsets.UTF_8);
            String b = none.getContentAsString(StandardCharsets.UTF_8);
            if (stranger.getStatus() != none.getStatus() || !a.equals(b)) {
                failures.add(op.label() + " 透露了设备是否存在：" + a + " vs " + b);
            }
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void ownerOnlyEndpointsRejectMembersAndEndedMembersAreCutOff() throws Exception {
        List<String> failures = new ArrayList<>();
        int ownerOnly = 0;
        for (Operation op : deviceOps()) {
            boolean ownerLevel = op.errorCodes().contains(ErrorCode.NOT_OWNER.code());
            if (ownerLevel) {
                ownerOnly++;
                String member = actual(perform(build("/api/app", op, String.valueOf(device))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)));
                if (!member.equals(expect(ErrorCode.NOT_OWNER))) {
                    failures.add(op.label() + " 被授权人调用主人级接口 → " + member);
                }
            }
            // 授权已撤销：主人级 30004，其余 30005（docs/biz/permission.md 判定顺序 3）
            String ended = actual(perform(build("/api/app", op, String.valueOf(device))
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + endedMemberToken)));
            String want = expect(ownerLevel ? ErrorCode.NOT_OWNER : ErrorCode.ACCESS_EXPIRED);
            if (!ended.equals(want)) {
                failures.add(op.label() + " 授权已撤销 → " + ended + "，应为 " + want);
            }
        }
        assertThat(ownerOnly).as("契约里的主人级接口").isGreaterThanOrEqualTo(8);
        assertThat(failures).isEmpty();
    }

    @Test
    void ownerIsNotBlockedByPermissionCheck() throws Exception {
        // 反向检查：主人调用每个设备接口，都不应被权限判定拦下（参数不全时落到 10001 / 10004 等业务错误）
        Set<Integer> permissionCodes =
                Set.of(ErrorCode.UNAUTHORIZED.code(), ErrorCode.NOT_OWNER.code(), ErrorCode.ACCESS_EXPIRED.code());
        List<String> failures = new ArrayList<>();
        for (Operation op : deviceOps()) {
            if (op.method().equals("delete") && op.path().endsWith("/membership")) {
                continue; // 主人调用“退出授权”按约定返回 10001
            }
            if (op.method().equals("post") && op.path().endsWith("/unbind")) {
                continue; // 会真的解绑，主人路径另有测试（TransferUnbindIntegrationTest）
            }
            MockHttpServletResponse res = perform(build("/api/app", op, String.valueOf(device))
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken));
            Integer c = code(res);
            if (c != null && permissionCodes.contains(c)) {
                failures.add(op.label() + " 主人被拦 → " + actual(res));
            }
        }
        assertThat(failures).isEmpty();
    }

    // ------------------------------------------------------------ 后台

    @Test
    void everyAdminEndpointEnforcesItsContractRoles() throws Exception {
        List<Operation> ops = operations("openapi-admin.yaml").stream()
                .filter(op -> op.roles() != null && !op.roles().isEmpty())
                // 查看自己、改自己的密码要用真实会话（测试身份头没有 token），由 AdminAuthIntegrationTest 覆盖
                .filter(op -> !op.path().equals("/auth/me") && !op.path().equals("/auth/password"))
                .toList();
        assertThat(ops).hasSizeGreaterThan(30);
        List<String> failures = new ArrayList<>();
        for (Operation op : ops) {
            String anonymous = actual(perform(build("/api/admin", op, MISSING_ID)));
            if (!anonymous.equals(expect(ErrorCode.UNAUTHORIZED))) {
                failures.add(op.label() + " 未登录 → " + anonymous);
            }
            Set<AdminRole> allowed = op.roles().stream()
                    .map(AdminRole::valueOf)
                    .collect(Collectors.toCollection(() -> EnumSet.noneOf(AdminRole.class)));
            for (AdminRole role : AdminRole.values()) {
                MockHttpServletResponse res = perform(build("/api/admin", op, MISSING_ID)
                        .header(TestAdminIdentity.HEADER, TestAdminIdentity.header(900 + role.ordinal(), role, "QA")));
                Integer c = code(res);
                boolean blocked = res.getStatus() == 403
                        && Integer.valueOf(ErrorCode.FORBIDDEN.code()).equals(c);
                if (allowed.contains(role) && (blocked || res.getStatus() == 401)) {
                    failures.add(op.label() + " " + role + " 在 x-roles 内却被拦 → " + actual(res));
                }
                if (!allowed.contains(role) && !blocked) {
                    failures.add(op.label() + " " + role + " 不在 x-roles 内却未被拦 → " + actual(res));
                }
            }
        }
        assertThat(failures).isEmpty();
    }

    // ------------------------------------------------------------ 路由失败

    @Test
    void wrongMethodOrContentTypeIsAContractErrorNotA500() throws Exception {
        // 用 JSON 调上传接口、对只读接口发 PUT：路由阶段就失败，不执行接口逻辑，也不该是 500
        String json415 = actual(perform(request(HttpMethod.POST, "/api/admin/device-imports")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")));
        String put405 = actual(perform(request(HttpMethod.PUT, "/api/app/devices/" + device)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")));
        String adminPut = actual(perform(request(HttpMethod.PUT, "/api/admin/dashboard")));
        assertThat(List.of(json415, put405, adminPut)).containsOnly(expect(ErrorCode.BAD_REQUEST));
    }
}
