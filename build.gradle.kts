import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

val kotlinVersion: String by project
val ktorVersion: String by project
val logbackVersion: String by project
val kotestVersion: String by project
val mongoDriverVersion: String by project
val coroutinesVersion: String by project
val serializationVersion: String by project
val javaJwtVersion: String by project
val jbcryptVersion: String by project
val testcontainersVersion: String by project
val kafkaClientsVersion: String by project
val lettuceVersion: String by project

plugins {
    kotlin("jvm") version "2.0.21"
    kotlin("plugin.serialization") version "2.0.21"
    id("io.ktor.plugin") version "3.0.3"
    application
}

group = "com.parcelpulse"
version = "0.1.0"

application {
    mainClass.set("com.parcelpulse.ApplicationKt")

    val isDevelopment: Boolean = project.ext.has("development")
    applicationDefaultJvmArgs = listOf("-Dio.ktor.development=$isDevelopment")
}

repositories {
    mavenCentral()
}

dependencies {
    // Ktor server
    implementation("io.ktor:ktor-server-core")
    implementation("io.ktor:ktor-server-netty")
    implementation("io.ktor:ktor-server-content-negotiation")
    implementation("io.ktor:ktor-serialization-kotlinx-json")
    implementation("io.ktor:ktor-server-status-pages")
    implementation("io.ktor:ktor-server-call-logging")
    implementation("io.ktor:ktor-server-call-id")
    implementation("io.ktor:ktor-server-request-validation")
    implementation("io.ktor:ktor-server-auth")
    implementation("io.ktor:ktor-server-auth-jwt")
    implementation("io.ktor:ktor-server-cors")
    implementation("io.ktor:ktor-server-default-headers")

    // HOCON (application.conf) parsing/env-substitution support.
    implementation("com.typesafe:config:1.4.3")

    // Coroutines / serialization
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:$coroutinesVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:$serializationVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.6.1")

    // MongoDB (official Kotlin coroutine driver)
    implementation("org.mongodb:mongodb-driver-kotlin-coroutine:$mongoDriverVersion")
    implementation("org.mongodb:bson-kotlinx:$mongoDriverVersion")

    // Auth
    implementation("com.auth0:java-jwt:$javaJwtVersion")
    implementation("org.mindrot:jbcrypt:$jbcryptVersion")

    // Logging
    implementation("ch.qos.logback:logback-classic:$logbackVersion")

    // Phase 8A: Kafka event streaming. Only the plain Java client — no Kafka Streams/Connect,
    // which this project has no use for (see IMPLEMENTATION_PLAN.md "avoid unnecessary infra").
    implementation("org.apache.kafka:kafka-clients:$kafkaClientsVersion")

    // Phase 8B/8C: Redis (shipment cache + rate limiting). Lettuce over Jedis because it's
    // coroutine/async-friendly and this project is coroutine-first throughout.
    implementation("io.lettuce:lettuce-core:$lettuceVersion")

    // Testing
    testImplementation("io.ktor:ktor-server-test-host")
    testImplementation("io.kotest:kotest-runner-junit5:$kotestVersion")
    testImplementation("io.kotest:kotest-assertions-core:$kotestVersion")
    testImplementation("org.testcontainers:testcontainers:$testcontainersVersion")
    testImplementation("org.testcontainers:mongodb:$testcontainersVersion")
    testImplementation("org.testcontainers:junit-jupiter:$testcontainersVersion")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:$coroutinesVersion")
}

tasks.withType<KotlinCompile> {
    compilerOptions {
        freeCompilerArgs.add("-Xjsr305=strict")
    }
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
    }
}

kotlin {
    jvmToolchain(21)
}
