package com.smartparking.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.smartparking.TestcontainersConfiguration;
import com.smartparking.iot.DbTime;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 业务监控指标（INF-08）：口径与后台仪表盘一致，经 /actuator/prometheus 输出。库里有其他用例留下的数据，所以按增量断言。
 */
@SpringBootTest(
        properties = {
            "smartparking.mqtt.enabled=false",
            "smartparking.device-event.partitions.enabled=false",
            "smartparking.wechat.mode=mock",
            // 只由测试手动汇总，避免定时汇总与断言交错
            "smartparking.monitoring.refresh=1h"
        })
@AutoConfigureMockMvc
// 测试默认关闭指标导出，这里要检查 /actuator/prometheus 的输出
@AutoConfigureObservability(tracing = false)
@Import(TestcontainersConfiguration.class)
class BusinessMetricsIntegrationTest {

    @Autowired
    private BusinessMetrics metrics;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private MockMvc mvc;

    private long device(boolean bound) {
        String imei = "86" + String.format("%013d", ThreadLocalRandom.current().nextLong(1_000_000_000_000L));
        Long owner = null;
        if (bound) {
            String openid = "it-" + imei;
            jdbc.sql("INSERT INTO app_user (openid) VALUES (?)").param(openid).update();
            owner = jdbc.sql("SELECT id FROM app_user WHERE openid = ?")
                    .param(openid)
                    .query(Long.class)
                    .single();
        }
        jdbc.sql(
                        "INSERT INTO device (sn, imei, model, batch_no, activate_code_hash, bind_status, owner_user_id) VALUES (?, ?, 'SP-G1', 'IT', 'x', ?, ?)")
                .params("SN" + imei, imei, bound ? "BOUND" : "PENDING", owner)
                .update();
        return jdbc.sql("SELECT id FROM device WHERE imei = ?")
                .param(imei)
                .query(Long.class)
                .single();
    }

    private void runtime(long deviceId, String online, String gate) {
        jdbc.sql("INSERT INTO device_runtime (device_id, online_state, gate_status) VALUES (?, ?, ?)")
                .params(deviceId, online, gate)
                .update();
    }

    /** 发起人取设备主人（表约束要求发起人或后台账号至少一个） */
    private void command(long deviceId, String action, String status, Duration ago) {
        jdbc.sql(
                        """
                        INSERT INTO control_command (device_id, user_id, role, channel, action, status, issued_at)
                        SELECT id, owner_user_id, 'OWNER', 'REMOTE', ?, ?, ? FROM device WHERE id = ?""")
                .params(action, status, DbTime.toDb(Instant.now().minus(ago)), deviceId)
                .update();
    }

    private void alarm(long deviceId, String type, String status, Duration ago) {
        var at = DbTime.toDb(Instant.now().minus(ago));
        jdbc.sql(
                        "INSERT INTO alarm (device_id, type, level, first_at, last_at, status) VALUES (?, ?, 'WARNING', ?, ?, ?)")
                .params(deviceId, type, at, at, status)
                .update();
    }

    private static long diff(Map<String, Long> after, Map<String, Long> before, String key) {
        return after.get(key) - before.get(key);
    }

    @Test
    void metricsFollowTheDashboardDefinitions() throws Exception {
        metrics.refresh();
        BusinessMetrics.Snapshot before = metrics.current();

        long online = device(true);
        runtime(online, "ONLINE", "CLOSED");
        long sleeping = device(true);
        runtime(sleeping, "SLEEP", "FAULT");
        device(true); // 没有运行态：离线
        long stock = device(false);
        runtime(stock, "ONLINE", "CLOSED"); // 库存设备不计入在线状态

        command(online, "OPEN", "SUCCESS", Duration.ofMinutes(5));
        command(online, "CLOSE", "SUCCESS", Duration.ofMinutes(10));
        command(online, "OPEN", "TIMEOUT", Duration.ofMinutes(20));
        command(online, "CLOSE", "FAILED", Duration.ofMinutes(30));
        command(online, "OPEN", "SUCCESS", Duration.ofMinutes(90)); // 窗口外
        command(online, "OPEN", "EXECUTING", Duration.ofMinutes(1)); // 未终结
        command(online, "QUERY_STATUS", "SUCCESS", Duration.ofMinutes(1)); // 后台自检

        alarm(online, "CMD_TIMEOUT", "OPEN", Duration.ofMinutes(3));
        alarm(sleeping, "MOTOR_FAULT", "OPEN", Duration.ofHours(2));
        alarm(sleeping, "OBSTRUCTED", "HANDLED", Duration.ofMinutes(1));

        metrics.refresh();
        BusinessMetrics.Snapshot after = metrics.current();

        assertThat(diff(after.devices(), before.devices(), "total")).isEqualTo(4);
        assertThat(diff(after.devices(), before.devices(), "bound")).isEqualTo(3);
        assertThat(diff(after.devices(), before.devices(), "online")).isEqualTo(1);
        assertThat(diff(after.devices(), before.devices(), "sleep")).isEqualTo(1);
        assertThat(diff(after.devices(), before.devices(), "offline")).isEqualTo(1);
        assertThat(diff(after.devices(), before.devices(), "fault")).isEqualTo(1);

        assertThat(diff(after.commands(), before.commands(), "success")).isEqualTo(2);
        assertThat(diff(after.commands(), before.commands(), "timeout")).isEqualTo(1);
        assertThat(diff(after.commands(), before.commands(), "failed")).isEqualTo(1);

        assertThat(diff(after.openAlarms(), before.openAlarms(), "CMD_TIMEOUT")).isEqualTo(1);
        assertThat(diff(after.openAlarms(), before.openAlarms(), "MOTOR_FAULT")).isEqualTo(1);
        assertThat(diff(after.openAlarms(), before.openAlarms(), "OBSTRUCTED")).isZero();
        assertThat(after.recentAlarms() - before.recentAlarms()).isEqualTo(1);

        mvc.perform(get("/actuator/health")).andExpect(status().isOk()); // 让 HTTP 时延指标有数据
        String body = mvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(body)
                .contains("smartparking_devices{state=\"online\"} "
                        + (double) after.devices().get("online"))
                .contains("smartparking_commands_last_hour{result=\"timeout\"} "
                        + (double) after.commands().get("timeout"))
                .contains("smartparking_alarms_open{type=\"CMD_TIMEOUT\"} "
                        + (double) after.openAlarms().get("CMD_TIMEOUT"))
                .contains("smartparking_alarms_recent ")
                .contains("smartparking_mqtt_connected 0.0")
                .contains("smartparking_metrics_refreshed_seconds ")
                // 平台自带指标：HTTP 时延、JVM
                .contains("http_server_requests_seconds")
                .contains("jvm_memory_used_bytes");
    }
}
