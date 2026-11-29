// 黑盒端到端测试（QA-02）：只通过 HTTP 接口与 MQTT 访问一个运行中的环境（本机、CI 或测试环境），
// 用 DTU 模拟器冒充设备，走完“绑定 → 控制 → 授权 → 转让 → 解绑”。
// 需要运行中的环境，默认构建不执行；运行方式见 README.md：./gradlew :e2e:test -Pe2e
plugins {
    id("smartparking.java-module")
}

dependencies {
    testImplementation(project(":dtu-sim"))
    testImplementation("org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5")
    testImplementation("com.fasterxml.jackson.core:jackson-databind")
    testRuntimeOnly("ch.qos.logback:logback-classic")
}

tasks.test {
    onlyIf("端到端测试需要运行中的环境，用 -Pe2e 显式开启") { project.hasProperty("e2e") }
    // 每次都对真实环境重新跑，不复用上次结果
    outputs.upToDateWhen { false }
    testLogging {
        events("passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStandardStreams = true
    }
}
