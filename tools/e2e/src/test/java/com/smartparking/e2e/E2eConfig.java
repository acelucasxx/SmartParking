package com.smartparking.e2e;

import java.util.Map;

/**
 * 端到端测试的目标环境，全部来自环境变量；默认值对应本机开发环境（deploy/local + 本机启动的业务服务）。
 *
 * @param baseUrl 业务服务地址（不含 /api），{@code E2E_BASE_URL}，如 {@code https://spadm.hsait.net}
 * @param broker 设备接入地址，{@code E2E_BROKER}，测试环境为 {@code ssl://spadm.hsait.net:8883}
 * @param deviceSecretKey 一机一密平台密钥，与目标环境的 {@code DEVICE_SECRET_KEY} 一致
 * @param adminUsername 后台账号，需要能录入设备（超级管理员或运维），{@code E2E_ADMIN_USERNAME}
 * @param adminPassword {@code E2E_ADMIN_PASSWORD}
 * @param adminNewPassword 账号仍在用临时密码时改成这个，{@code E2E_ADMIN_NEW_PASSWORD}；只用于一次性环境（CI、临时库）
 */
record E2eConfig(
        String baseUrl,
        String broker,
        String deviceSecretKey,
        String adminUsername,
        String adminPassword,
        String adminNewPassword) {

    /** 与 server 的 application-local.yml 一致，只用于本机开发与 CI */
    static final String LOCAL_SECRET_KEY = "device_secret_key_dev_only_0123456789";

    static final String LOCAL_ADMIN_PASSWORD = "admin_dev_only1";

    static E2eConfig fromEnv(Map<String, String> env) {
        String base = env.getOrDefault("E2E_BASE_URL", "http://localhost:8080");
        return new E2eConfig(
                base.endsWith("/") ? base.substring(0, base.length() - 1) : base,
                env.getOrDefault("E2E_BROKER", "tcp://127.0.0.1:1883"),
                firstNonBlank(env.get("E2E_DEVICE_SECRET_KEY"), env.get("DEVICE_SECRET_KEY"), LOCAL_SECRET_KEY),
                env.getOrDefault("E2E_ADMIN_USERNAME", "admin"),
                env.getOrDefault("E2E_ADMIN_PASSWORD", LOCAL_ADMIN_PASSWORD),
                env.get("E2E_ADMIN_NEW_PASSWORD"));
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }

    /** 不打印密码与密钥 */
    @Override
    public String toString() {
        return "E2eConfig[baseUrl=" + baseUrl + ", broker=" + broker + ", admin=" + adminUsername + "]";
    }
}
