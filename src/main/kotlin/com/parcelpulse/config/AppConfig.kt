package com.parcelpulse.config

import io.ktor.server.application.Application
import io.ktor.server.config.ApplicationConfig

/**
 * Typed view over `application.conf`. Reading config into one place at startup
 * means a missing/malformed value fails fast with a clear message instead of
 * surfacing later as a null-pointer deep in a request handler.
 */
data class AppConfig(
    val mongo: MongoSettings,
    val jwt: JwtSettings,
    val server: ServerSettings,
    val kafka: KafkaSettings = KafkaSettings(),
    val redis: RedisSettings = RedisSettings(),
    val rateLimit: RateLimitSettings = RateLimitSettings(),
)

data class MongoSettings(
    val connectionString: String,
    val databaseName: String,
)

data class JwtSettings(
    val secret: String,
    val issuer: String,
    val audience: String,
    val realm: String,
    val accessTokenExpiryMinutes: Long,
    val refreshTokenExpiryDays: Long,
)

data class ServerSettings(
    val isDevelopment: Boolean,
)

/**
 * [enabled] is a deliberate escape hatch (see PROJECT_STATUS.md "Kafka/Redis availability"):
 * this project must still boot and serve every Phase 1-7 route on a machine with no Kafka
 * broker running. When `false`, the app never attempts to connect — events still accumulate in
 * `outbox_events` (cheap, Mongo-only) for whenever a worker is later able to drain them.
 */
data class KafkaSettings(
    val enabled: Boolean = false,
    val bootstrapServers: String = "localhost:9092",
    val topic: String = "parcelpulse.shipment-events",
    val consumerGroupId: String = "parcelpulse-notifications",
    val outboxPollIntervalMillis: Long = 2_000,
    val outboxBatchSize: Int = 50,
)

/** Same escape hatch as [KafkaSettings.enabled]: with Redis down/disabled, caching is skipped (read goes to Mongo) and rate limiting fails open — see RateLimiter. */
data class RedisSettings(
    val enabled: Boolean = false,
    val url: String = "redis://localhost:6379",
    val shipmentCacheTtlSeconds: Long = 60,
)

/**
 * [failClosed] decides what happens to this bucket when Redis is unreachable.
 * false (fail open): the request is allowed through, as if unlimited — availability wins.
 * true (fail closed): the request is rejected — safety wins, at the cost of availability.
 * See docs/security.md §5 for the rationale behind each bucket's default.
 */
data class RateLimitBucketSettings(
    val limit: Int,
    val windowSeconds: Long,
    val failClosed: Boolean = false,
)

data class RateLimitSettings(
    val login: RateLimitBucketSettings = RateLimitBucketSettings(limit = 10, windowSeconds = 300, failClosed = true),
    val passwordResetRequest: RateLimitBucketSettings =
        RateLimitBucketSettings(limit = 5, windowSeconds = 900, failClosed = true),
    val publicTracking: RateLimitBucketSettings =
        RateLimitBucketSettings(limit = 30, windowSeconds = 60, failClosed = false),
    val shipmentCreate: RateLimitBucketSettings =
        RateLimitBucketSettings(limit = 20, windowSeconds = 60, failClosed = false),
    val sensitive: RateLimitBucketSettings = RateLimitBucketSettings(limit = 20, windowSeconds = 60, failClosed = false),
)

fun ApplicationConfig.toAppConfig(isDevelopment: Boolean): AppConfig {
    val mongoConfig = config("parcelpulse.mongo")
    val jwtConfig = config("parcelpulse.jwt")
    val kafkaConfig = config("parcelpulse.kafka")
    val redisConfig = config("parcelpulse.redis")
    val rateLimitConfig = config("parcelpulse.rateLimit")

    fun ApplicationConfig.bucket(
        path: String,
        defaultLimit: Int,
        defaultWindowSeconds: Long,
        defaultFailClosed: Boolean,
    ): RateLimitBucketSettings {
        val section = config(path)
        return RateLimitBucketSettings(
            limit = section.propertyOrNull("limit")?.getString()?.toInt() ?: defaultLimit,
            windowSeconds = section.propertyOrNull("windowSeconds")?.getString()?.toLong() ?: defaultWindowSeconds,
            failClosed = section.propertyOrNull("failClosed")?.getString()?.toBoolean() ?: defaultFailClosed,
        )
    }

    return AppConfig(
        mongo = MongoSettings(
            connectionString = mongoConfig.property("connectionString").getString(),
            databaseName = mongoConfig.property("databaseName").getString(),
        ),
        jwt = JwtSettings(
            secret = jwtConfig.property("secret").getString(),
            issuer = jwtConfig.property("issuer").getString(),
            audience = jwtConfig.property("audience").getString(),
            realm = jwtConfig.property("realm").getString(),
            accessTokenExpiryMinutes = jwtConfig.property("accessTokenExpiryMinutes").getString().toLong(),
            refreshTokenExpiryDays = jwtConfig.property("refreshTokenExpiryDays").getString().toLong(),
        ),
        server = ServerSettings(isDevelopment = isDevelopment),
        kafka = KafkaSettings(
            enabled = kafkaConfig.property("enabled").getString().toBoolean(),
            bootstrapServers = kafkaConfig.property("bootstrapServers").getString(),
            topic = kafkaConfig.property("topic").getString(),
            consumerGroupId = kafkaConfig.property("consumerGroupId").getString(),
            outboxPollIntervalMillis = kafkaConfig.property("outboxPollIntervalMillis").getString().toLong(),
            outboxBatchSize = kafkaConfig.property("outboxBatchSize").getString().toInt(),
        ),
        redis = RedisSettings(
            enabled = redisConfig.property("enabled").getString().toBoolean(),
            url = redisConfig.property("url").getString(),
            shipmentCacheTtlSeconds = redisConfig.property("shipmentCacheTtlSeconds").getString().toLong(),
        ),
        rateLimit = RateLimitSettings(
            login = rateLimitConfig.bucket("login", 10, 300, defaultFailClosed = true),
            passwordResetRequest = rateLimitConfig.bucket("passwordResetRequest", 5, 900, defaultFailClosed = true),
            publicTracking = rateLimitConfig.bucket("publicTracking", 30, 60, defaultFailClosed = false),
            shipmentCreate = rateLimitConfig.bucket("shipmentCreate", 20, 60, defaultFailClosed = false),
            sensitive = rateLimitConfig.bucket("sensitive", 20, 60, defaultFailClosed = false),
        ),
    )
}

fun Application.loadAppConfig(): AppConfig =
    environment.config.toAppConfig(isDevelopment = developmentMode)
