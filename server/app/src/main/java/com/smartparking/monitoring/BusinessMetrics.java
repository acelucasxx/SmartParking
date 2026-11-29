package com.smartparking.monitoring;

import com.smartparking.iot.DbTime;
import com.smartparking.iot.mqtt.DownlinkSender;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.MultiGauge;
import io.micrometer.core.instrument.Tags;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 业务监控指标（INF-08），经 {@code /actuator/prometheus} 由 Prometheus 采集，监控看板与告警规则见 deploy/test/monitoring。
 *
 * <p>口径与后台仪表盘（{@code DashboardQueries}，docs/biz/admin-queries.md）一致：在线状态只统计已绑定设备，没有运行态的计为离线；
 * 指令只算 App 抬杆 / 落杆中已终结的，成功含“已在目标状态”。区别是指令按最近 1 小时滚动统计，而不是“今天”，便于告警。
 *
 * <p>每 30 秒从库里汇总一次，采集时读快照，不随采集频率查库。指标来自数据库而不是进程内计数，所以服务重启不清零，
 * 多实例部署时各实例报出的值相同（看板与告警取 {@code max}）。
 *
 * <table>
 *   <caption>指标</caption>
 *   <tr><th>名称</th><th>标签</th><th>含义</th></tr>
 *   <tr><td>{@code smartparking_devices}</td><td>{@code state}：total / bound / online / sleep / offline / fault</td><td>设备数</td></tr>
 *   <tr><td>{@code smartparking_commands_last_hour}</td><td>{@code result}：success / failed / timeout</td><td>最近 1 小时已终结的指令数</td></tr>
 *   <tr><td>{@code smartparking_alarms_open}</td><td>{@code type}</td><td>未处理告警数</td></tr>
 *   <tr><td>{@code smartparking_alarms_recent}</td><td>—</td><td>最近 15 分钟内发生或合并计数过的未处理告警数</td></tr>
 *   <tr><td>{@code smartparking_mqtt_connected}</td><td>—</td><td>业务服务与 broker 的连接，1 / 0</td></tr>
 *   <tr><td>{@code smartparking_metrics_refreshed_seconds}</td><td>—</td><td>最近一次汇总成功的时刻（Unix 秒）</td></tr>
 * </table>
 */
@Component
public class BusinessMetrics {

    private static final Logger log = LoggerFactory.getLogger(BusinessMetrics.class);
    static final Duration COMMAND_WINDOW = Duration.ofHours(1);
    static final Duration RECENT_ALARM_WINDOW = Duration.ofMinutes(15);
    static final List<String> DEVICE_STATES = List.of("total", "bound", "online", "sleep", "offline", "fault");
    static final List<String> COMMAND_RESULTS = List.of("success", "failed", "timeout");
    static final List<String> ALARM_TYPES =
            List.of("MOTOR_FAULT", "OBSTRUCTED", "INFRARED", "CMD_TIMEOUT", "OFFLINE_24H");

    record Snapshot(
            Map<String, Long> devices, Map<String, Long> commands, Map<String, Long> openAlarms, long recentAlarms) {}

    private final JdbcClient jdbc;
    private final Clock clock;
    private final AtomicReference<Snapshot> snapshot = new AtomicReference<>();
    private final MultiGauge devices;
    private final MultiGauge commands;
    private final MultiGauge openAlarms;
    private volatile double refreshedAt;

    @Autowired
    public BusinessMetrics(JdbcClient jdbc, MeterRegistry registry, ObjectProvider<DownlinkSender> sender) {
        this(jdbc, registry, sender, Clock.systemUTC());
    }

    BusinessMetrics(JdbcClient jdbc, MeterRegistry registry, ObjectProvider<DownlinkSender> sender, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.devices = MultiGauge.builder("smartparking_devices")
                .description("设备数：在线状态只统计已绑定设备")
                .register(registry);
        this.commands = MultiGauge.builder("smartparking_commands_last_hour")
                .description("最近 1 小时已终结的 App 抬杆 / 落杆")
                .register(registry);
        this.openAlarms = MultiGauge.builder("smartparking_alarms_open")
                .description("未处理告警数")
                .register(registry);
        Gauge.builder(
                        "smartparking_alarms_recent",
                        this,
                        m -> m.current() == null ? Double.NaN : m.current().recentAlarms())
                .description("最近 15 分钟内发生的未处理告警数")
                .strongReference(true)
                .register(registry);
        Gauge.builder("smartparking_mqtt_connected", sender, s -> {
                    DownlinkSender link = s.getIfAvailable();
                    return link != null && link.isConnected() ? 1 : 0;
                })
                .description("业务服务与 broker 的连接")
                // Micrometer 默认弱引用状态对象，ObjectProvider 没有别处持有，会被回收而读出 NaN
                .strongReference(true)
                .register(registry);
        Gauge.builder("smartparking_metrics_refreshed_seconds", this, m -> m.refreshedAt)
                .description("业务指标最近一次汇总成功的时刻")
                .strongReference(true)
                .register(registry);
    }

    Snapshot current() {
        return snapshot.get();
    }

    @Scheduled(initialDelay = 5_000, fixedDelayString = "${smartparking.monitoring.refresh:30s}")
    public void scheduledRefresh() {
        try {
            refresh();
        } catch (RuntimeException e) {
            // 汇总失败时保留上一次的值；smartparking_metrics_refreshed_seconds 不再前进，由告警规则发现
            log.warn("业务指标汇总失败：{}", e.getMessage());
        }
    }

    void refresh() {
        Snapshot s = load();
        snapshot.set(s);
        devices.register(rows("state", s.devices()), true);
        commands.register(rows("result", s.commands()), true);
        openAlarms.register(rows("type", s.openAlarms()), true);
        refreshedAt = clock.millis() / 1000.0;
    }

    private Snapshot load() {
        Map<String, Object> d = jdbc.sql(
                        """
                        SELECT COUNT(*) AS total,
                               COALESCE(SUM(d.bind_status = 'BOUND'), 0) AS bound,
                               COALESCE(SUM(d.bind_status = 'BOUND' AND r.online_state = 'ONLINE'), 0) AS online,
                               COALESCE(SUM(d.bind_status = 'BOUND' AND r.online_state = 'SLEEP'), 0) AS sleep,
                               COALESCE(SUM(d.bind_status = 'BOUND' AND COALESCE(r.online_state, 'OFFLINE') = 'OFFLINE'), 0)
                                   AS offline,
                               COALESCE(SUM(d.bind_status = 'BOUND' AND r.gate_status = 'FAULT'), 0) AS fault
                        FROM device d LEFT JOIN device_runtime r ON r.device_id = d.id""")
                .query()
                .singleRow();
        var since = DbTime.toDb(clock.instant().minus(COMMAND_WINDOW));
        Map<String, Object> c = jdbc.sql(
                        """
                        SELECT COALESCE(SUM(status = 'SUCCESS'), 0) AS success,
                               COALESCE(SUM(status = 'FAILED'), 0) AS failed,
                               COALESCE(SUM(status = 'TIMEOUT'), 0) AS timeout
                        FROM control_command
                        WHERE issued_at >= ? AND action IN ('OPEN', 'CLOSE') AND status IN ('SUCCESS', 'FAILED', 'TIMEOUT')""")
                .param(since)
                .query()
                .singleRow();
        Map<String, Long> alarms = new LinkedHashMap<>();
        ALARM_TYPES.forEach(t -> alarms.put(t, 0L));
        jdbc.sql("SELECT type, COUNT(*) AS n FROM alarm WHERE status = 'OPEN' GROUP BY type")
                .query((rs, i) -> Map.entry(rs.getString("type"), rs.getLong("n")))
                .list()
                .forEach(e -> alarms.put(e.getKey(), e.getValue()));
        long recent = jdbc.sql("SELECT COUNT(*) FROM alarm WHERE status = 'OPEN' AND last_at >= ?")
                .param(DbTime.toDb(clock.instant().minus(RECENT_ALARM_WINDOW)))
                .query(Long.class)
                .single();
        return new Snapshot(pick(d, DEVICE_STATES), pick(c, COMMAND_RESULTS), Map.copyOf(alarms), recent);
    }

    private static Map<String, Long> pick(Map<String, Object> row, List<String> keys) {
        Map<String, Long> out = new LinkedHashMap<>();
        for (String k : keys) {
            Object v = row.get(k);
            out.put(k, v == null ? 0L : ((Number) v).longValue());
        }
        return out;
    }

    private static List<MultiGauge.Row<?>> rows(String tag, Map<String, Long> values) {
        List<MultiGauge.Row<?>> rows = new ArrayList<>();
        values.forEach((k, v) -> rows.add(MultiGauge.Row.of(Tags.of(tag, k), v)));
        return rows;
    }
}
