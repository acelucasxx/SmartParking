package com.smartparking.qa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.smartparking.TestcontainersConfiguration;
import com.smartparking.common.config.SystemSettings;
import com.smartparking.common.error.BizException;
import com.smartparking.common.error.ErrorCode;
import com.smartparking.control.access.AccessLevel;
import com.smartparking.control.access.DeviceAccessService;
import com.smartparking.control.access.DeviceGrant;
import com.smartparking.control.devices.DeviceViews;
import com.smartparking.iot.DbTime;
import com.smartparking.member.invite.InviteService;
import com.smartparking.member.invite.Period;
import com.smartparking.ownership.transfer.TransferService;
import com.smartparking.ownership.unbind.OwnershipRelease;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 有效期边界（QA-01 测试计划 V 组）：在恰好的时刻判定，而不是隔几天。服务用固定时钟构造，库里的时刻精确到毫秒（DATETIME(3)）。
 *
 * <p>统一规则：开始时刻起生效（含），结束时刻起失效（不含）——授权 {@code valid_from <= now < valid_to}，卡片 {@code now < expire_at}。
 */
@SpringBootTest(
        properties = {
            "smartparking.mqtt.enabled=false",
            "smartparking.device-event.partitions.enabled=false",
            "smartparking.settings.cache-ttl=0s",
            "smartparking.transfer.expire-interval=1h",
            "smartparking.invite.expire-interval=1h",
            "smartparking.member.expire-interval=1h",
            "smartparking.wechat.mode=mock"
        })
@Import(TestcontainersConfiguration.class)
class ValidityBoundaryIntegrationTest {

    private static final Duration MS = Duration.ofMillis(1);

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate tx;

    @Autowired
    private SystemSettings settings;

    @Autowired
    private DeviceViews views;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private OwnershipRelease release;

    /** 毫秒对齐，与库里存的值完全一致 */
    private Instant t0;

    private long owner;
    private long device;

    @BeforeEach
    void setUp() {
        t0 = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        jdbc.sql("UPDATE system_config SET config_value = '5' WHERE config_key = 'member.max_per_device'")
                .update();
        owner = user();
        String imei = "86" + String.format("%013d", ThreadLocalRandom.current().nextLong(1_000_000_000_000L));
        jdbc.sql(
                        "INSERT INTO device (sn, imei, model, batch_no, activate_code_hash, bind_status, owner_user_id, owner_since)"
                                + " VALUES (?, ?, 'SPG-100', 'IT', 'x', 'BOUND', ?, ?)")
                .params("SN" + imei, imei, owner, DbTime.toDb(t0.minus(Duration.ofDays(30))))
                .update();
        device = jdbc.sql("SELECT id FROM device WHERE imei = ?")
                .param(imei)
                .query(Long.class)
                .single();
    }

    private long user() {
        String openid = "qa-" + UUID.randomUUID();
        jdbc.sql("INSERT INTO app_user (openid, nickname) VALUES (?, '张先生')")
                .param(openid)
                .update();
        return jdbc.sql("SELECT id FROM app_user WHERE openid = ?")
                .param(openid)
                .query(Long.class)
                .single();
    }

    private static Clock at(Instant instant) {
        return Clock.fixed(instant, DbTime.ZONE);
    }

    private DeviceAccessService access(Instant now) {
        return new DeviceAccessService(jdbc, at(now));
    }

    private InviteService invites(Instant now) {
        return new InviteService(jdbc, tx, settings, views, events, at(now));
    }

    private TransferService transfers(Instant now) {
        return new TransferService(jdbc, tx, settings, release, views, events, at(now));
    }

    private DeviceGrant ownerGrant(Instant now) {
        return access(now).check(owner, device, AccessLevel.OWNER_ENABLED);
    }

    private static void fails(ErrorCode code, ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode())
                .isEqualTo(code);
    }

    // ------------------------------------------------------------------ 授权有效期

    @Test
    void membershipStartsAtValidFromAndEndsAtValidTo() {
        long member = user();
        Instant from = t0.plus(Duration.ofHours(1));
        Instant to = from.plus(Duration.ofDays(1));
        jdbc.sql(
                        "INSERT INTO device_member (device_id, user_id, valid_from, valid_to, status, granted_by) VALUES (?, ?, ?, ?, 'ACTIVE', ?)")
                .params(device, member, DbTime.toDb(from), DbTime.toDb(to), owner)
                .update();

        fails(ErrorCode.ACCESS_EXPIRED, () -> access(from.minus(MS)).check(member, device, AccessLevel.CONTROL));
        assertThat(access(from).check(member, device, AccessLevel.CONTROL).role())
                .as("开始时刻起生效")
                .isEqualTo(DeviceGrant.Role.MEMBER);
        assertThat(access(to.minus(MS))
                        .check(member, device, AccessLevel.CONTROL)
                        .validTo())
                .isEqualTo(to);
        fails(ErrorCode.ACCESS_EXPIRED, () -> access(to).check(member, device, AccessLevel.VIEW));
    }

    // ------------------------------------------------------------------ 邀请卡片

    @Test
    void inviteCardIsValidUntilTheMillisecondBeforeExpireAt() {
        Period permanent = Period.of("PERMANENT", null, null, null, t0);
        InviteService.ShareCard card = invites(t0).create(ownerGrant(t0), permanent, null);
        Instant expire = card.expireAt();
        assertThat(expire).isEqualTo(t0.plus(Duration.ofHours(24)));

        long member = user();
        assertThat(invites(expire.minus(MS)).preview(member, card.token()).state())
                .isEqualTo(InviteService.State.VALID);
        assertThat(invites(expire).preview(member, card.token()).state()).isEqualTo(InviteService.State.EXPIRED);
        fails(ErrorCode.INVITE_EXPIRED, () -> invites(expire).accept(member, card.token()));

        assertThat(invites(expire.minus(MS)).accept(member, card.token()).role())
                .as("到期前最后一毫秒仍可接受")
                .isEqualTo(DeviceGrant.Role.MEMBER);
    }

    @Test
    void customPeriodInviteCannotBeAcceptedOnceItsValidToHasPassed() {
        // 自定义有效期先于卡片到期：有效期结束那一刻起，卡片同样按过期处理
        Instant to = t0.plus(Duration.ofHours(2)).truncatedTo(ChronoUnit.MINUTES);
        Period custom = Period.of(
                "CUSTOM",
                null,
                t0.minus(Duration.ofHours(1)).atZone(DbTime.ZONE).toOffsetDateTime(),
                to.atZone(DbTime.ZONE).toOffsetDateTime(),
                t0);
        InviteService.ShareCard card = invites(t0).create(ownerGrant(t0), custom, null);
        assertThat(card.expireAt()).isAfter(to);

        long member = user();
        assertThat(invites(to.minus(MS)).preview(member, card.token()).state()).isEqualTo(InviteService.State.VALID);
        assertThat(invites(to).preview(member, card.token()).state()).isEqualTo(InviteService.State.EXPIRED);
        fails(ErrorCode.INVITE_EXPIRED, () -> invites(to).accept(member, card.token()));
    }

    @Test
    void pendingInviteStopsHoldingQuotaAtItsExpireAt() {
        Period permanent = Period.of("PERMANENT", null, null, null, t0);
        for (int i = 0; i < 5; i++) {
            invites(t0).create(ownerGrant(t0), permanent, null);
        }
        Instant expire = t0.plus(Duration.ofHours(24));
        fails(ErrorCode.MEMBER_LIMIT_REACHED, () -> invites(expire.minus(MS))
                .create(ownerGrant(expire.minus(MS)), permanent, null));
        assertThat(invites(expire).create(ownerGrant(expire), permanent, null).token())
                .as("卡片到期即释放名额，不等定时任务")
                .isNotBlank();
    }

    // ------------------------------------------------------------------ 转让卡片

    @Test
    void transferCardIsValidUntilTheMillisecondBeforeExpireAt() {
        TransferService.ShareCard card = transfers(t0).create(ownerGrant(t0));
        Instant expire = card.expireAt();
        assertThat(expire).isEqualTo(t0.plus(Duration.ofHours(24)));

        long buyer = user();
        assertThat(transfers(expire.minus(MS)).preview(buyer, card.token()).state())
                .isEqualTo(TransferService.State.VALID);
        assertThat(transfers(expire).preview(buyer, card.token()).state()).isEqualTo(TransferService.State.EXPIRED);
        fails(ErrorCode.TRANSFER_EXPIRED, () -> transfers(expire).accept(buyer, card.token()));

        assertThat(transfers(expire.minus(MS)).accept(buyer, card.token()).role())
                .isEqualTo(DeviceGrant.Role.OWNER);
    }
}
