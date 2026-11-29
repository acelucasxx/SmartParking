plugins {
    id("smartparking.spring-app")
}

dependencies {
    implementation(project(":common"))
    implementation(project(":iot"))
    implementation(project(":user"))
    implementation(project(":device"))
    implementation(project(":ownership"))
    implementation(project(":member"))
    implementation(project(":control"))
    implementation(project(":notify"))
    implementation(project(":admin"))

    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    // 监控（INF-08）：/actuator/prometheus 由 Prometheus 在容器内网采集，Nginx 不转发 /actuator/
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")

    // 数据库：连接池 + Flyway 迁移（脚本在 src/main/resources/db/migration）
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.flywaydb:flyway-core")
    implementation("org.flywaydb:flyway-mysql")
    runtimeOnly("com.mysql:mysql-connector-j")

    // 运行态热数据（IOT-06）；health 汇总包含 Redis 检查
    implementation("org.springframework.boot:spring-boot-starter-data-redis")

    // 集成测试用 Testcontainers 拉起 MySQL 8.4，本机与 CI 都只需要 Docker
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:junit-jupiter")
    testImplementation("org.testcontainers:mysql")
    // MQTT 接入集成测试：用模拟器冒充设备，EMQX 加载 deploy/local/emqx 下的真实配置
    testImplementation(project(":dtu-sim"))
    testImplementation("org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5")
    // 设备入库集成测试：读回下载的 xlsx
    testImplementation("org.dhatim:fastexcel-reader:0.18.4")
}

val deployDir = rootDir.resolve("../deploy/local").normalize()
// 安全测试（QA-04）按接口契约逐个接口检查越权
val apiDir = rootDir.resolve("../docs/api").normalize()

tasks.test {
    inputs.dir(deployDir.resolve("emqx")).withPropertyName("emqxConfig")
    systemProperty("smartparking.deployDir", deployDir.absolutePath)
    inputs.dir(apiDir).withPropertyName("apiContract")
    systemProperty("smartparking.apiDir", apiDir.absolutePath)
}

tasks.bootJar {
    archiveFileName.set("smartparking-server.jar")
}
