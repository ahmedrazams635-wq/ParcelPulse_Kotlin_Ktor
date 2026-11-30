package com.parcelpulse

import com.parcelpulse.cache.ShipmentCache
import com.parcelpulse.config.AppConfig
import com.parcelpulse.config.RateLimitSettings
import com.parcelpulse.config.loadAppConfig
import com.parcelpulse.database.MongoDatabaseFactory
import com.parcelpulse.database.ensureIndexes
import com.parcelpulse.kafka.EventPublisher
import com.parcelpulse.kafka.KafkaProducerService
import com.parcelpulse.kafka.OutboxEventPublisher
import com.parcelpulse.kafka.OutboxPublisherWorker
import com.parcelpulse.kafka.ShipmentEventConsumer
import com.parcelpulse.notification.ConsoleEmailProvider
import com.parcelpulse.plugins.configureLogging
import com.parcelpulse.plugins.configureRequestValidation
import com.parcelpulse.plugins.configureRouting
import com.parcelpulse.plugins.configureSecurity
import com.parcelpulse.plugins.configureSerialization
import com.parcelpulse.plugins.configureStatusPages
import com.parcelpulse.ratelimit.RateLimiter
import com.parcelpulse.repository.AuditLogRepository
import com.parcelpulse.repository.MongoAuditLogRepository
import com.parcelpulse.repository.MongoDeliveryAssignmentRepository
import com.parcelpulse.repository.MongoDeliveryAttemptRepository
import com.parcelpulse.repository.MongoLocationUpdateRepository
import com.parcelpulse.repository.MongoNotificationRepository
import com.parcelpulse.repository.MongoOutboxEventRepository
import com.parcelpulse.repository.MongoPasswordResetTokenRepository
import com.parcelpulse.repository.MongoProcessedKafkaEventRepository
import com.parcelpulse.repository.MongoRefreshTokenRepository
import com.parcelpulse.repository.MongoShipmentRepository
import com.parcelpulse.repository.MongoUserRepository
import com.parcelpulse.repository.MongoWarehouseRepository
import com.parcelpulse.repository.MongoWarehouseShipmentRecordRepository
import com.parcelpulse.repository.OutboxEventRepository
import com.parcelpulse.security.JwtService
import com.parcelpulse.security.validateJwtSecret
import com.parcelpulse.service.AdminService
import com.parcelpulse.service.AnalyticsService
import com.parcelpulse.service.AuthService
import com.parcelpulse.service.DeliveryService
import com.parcelpulse.service.NotificationService
import com.parcelpulse.service.ShipmentService
import com.parcelpulse.service.TrackingService
import com.parcelpulse.service.UserService
import com.parcelpulse.service.WarehouseService
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger("com.parcelpulse.Application")

fun main(args: Array<String>) {
    io.ktor.server.netty.EngineMain.main(args)
}

/**
 * Ktor's `EngineMain` finds this via the `ktor.application.modules` entry in
 * application.conf and calls it once, at startup. It builds the real,
 * MongoDB-backed dependencies and hands them to [configureApp] — the part
 * that's actually worth unit/integration-testing, and which tests call
 * directly with fakes or a Testcontainers Mongo instead.
 */
fun Application.module() {
    val appConfig = loadAppConfig()

    // Fail fast, before anything else is constructed. See JwtSecretValidation.kt — never logs
    // the secret itself, in either the pass or the fail case.
    validateJwtSecret(appConfig.jwt, appConfig.server.isDevelopment)

    val mongoDatabaseFactory = MongoDatabaseFactory(appConfig.mongo)
    runBlocking { mongoDatabaseFactory.ensureIndexes() }

    val userRepository = MongoUserRepository(mongoDatabaseFactory.database)
    val refreshTokenRepository = MongoRefreshTokenRepository(mongoDatabaseFactory.database)
    val passwordResetTokenRepository = MongoPasswordResetTokenRepository(mongoDatabaseFactory.database)
    val shipmentRepository = MongoShipmentRepository(mongoDatabaseFactory.database)
    val warehouseRepository = MongoWarehouseRepository(mongoDatabaseFactory.database)
    val warehouseShipmentRecordRepository = MongoWarehouseShipmentRecordRepository(mongoDatabaseFactory.database)
    val deliveryAssignmentRepository = MongoDeliveryAssignmentRepository(mongoDatabaseFactory.database)
    val deliveryAttemptRepository = MongoDeliveryAttemptRepository(mongoDatabaseFactory.database)
    val locationUpdateRepository = MongoLocationUpdateRepository(mongoDatabaseFactory.database)
    val outboxEventRepository: OutboxEventRepository = MongoOutboxEventRepository(mongoDatabaseFactory.database)
    val processedKafkaEventRepository = MongoProcessedKafkaEventRepository(mongoDatabaseFactory.database)
    val notificationRepository = MongoNotificationRepository(mongoDatabaseFactory.database)
    val auditLogRepository: AuditLogRepository = MongoAuditLogRepository(mongoDatabaseFactory.database)
    val jwtService = JwtService(appConfig.jwt)

    // --- Phase 8B: Redis shipment cache (optional — see RedisSettings.enabled doc) ---
    // ShipmentCache's constructor calls RedisClient.connect(), which blocks and throws if Redis
    // is unreachable. runCatching here is what turns "Redis is down" into "boot without a cache"
    // instead of "the whole app fails to start" — consistent with the documented
    // fail-open-to-Mongo policy, just applied at construction time rather than per-call.
    val shipmentCache: ShipmentCache? = if (appConfig.redis.enabled) {
        runCatching { ShipmentCache(appConfig.redis) }
            .onFailure { logger.warn("Could not initialize Redis shipment cache — continuing without it: {}", it.message) }
            .getOrNull()
    } else {
        null
    }

    // --- Phase 8C: Redis rate limiter (optional — same availability story as the cache) ---
    val rateLimiter: RateLimiter? = if (appConfig.redis.enabled) {
        runCatching { RateLimiter(appConfig.redis) }
            .onFailure { logger.warn("Could not initialize Redis rate limiter — continuing without it: {}", it.message) }
            .getOrNull()
    } else {
        null
    }

    // --- Phase 8A: event publishing (always writes the outbox; Kafka itself is optional) ---
    // The outbox write (OutboxEventPublisher) is cheap, Mongo-only, and always safe to do
    // regardless of whether a Kafka broker is configured — see KafkaSettings.enabled doc. When
    // Kafka is disabled, events simply accumulate in outbox_events for a future worker to drain;
    // nothing is lost, just not yet published.
    val eventPublisher: EventPublisher = OutboxEventPublisher(outboxEventRepository)

    val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    var kafkaProducerService: KafkaProducerService? = null
    var outboxPublisherWorker: OutboxPublisherWorker? = null
    var shipmentEventConsumer: ShipmentEventConsumer? = null

    val authService = AuthService(userRepository, refreshTokenRepository, passwordResetTokenRepository, jwtService)
    val userService = UserService(userRepository, refreshTokenRepository, auditLogRepository)
    val shipmentService = ShipmentService(shipmentRepository, warehouseRepository, eventPublisher, shipmentCache)
    val warehouseService = WarehouseService(
        warehouseRepository,
        shipmentRepository,
        warehouseShipmentRecordRepository,
        shipmentService,
        eventPublisher,
        auditLogRepository,
    )
    val deliveryService = DeliveryService(
        shipmentRepository,
        shipmentService,
        deliveryAssignmentRepository,
        deliveryAttemptRepository,
        userRepository,
        eventPublisher,
    )
    val trackingService = TrackingService(shipmentService, locationUpdateRepository)
    val emailProvider = ConsoleEmailProvider()
    val notificationService = NotificationService(notificationRepository, emailProvider)
    val analyticsService = AnalyticsService(mongoDatabaseFactory.database, warehouseRepository, deliveryService)
    val adminService = AdminService(
        userRepository,
        warehouseRepository,
        shipmentRepository,
        deliveryAttemptRepository,
        notificationRepository,
        auditLogRepository,
        userService,
        warehouseService,
        shipmentService,
        deliveryService,
        analyticsService,
    )

    if (appConfig.kafka.enabled) {
        runCatching {
            val producer = KafkaProducerService(appConfig.kafka)
            kafkaProducerService = producer
            outboxPublisherWorker = OutboxPublisherWorker(outboxEventRepository, producer, appConfig.kafka).also {
                it.start(backgroundScope)
            }
            shipmentEventConsumer = ShipmentEventConsumer(appConfig.kafka, processedKafkaEventRepository, notificationService).also {
                it.start(backgroundScope)
            }
        }.onFailure {
            logger.warn("Could not start Kafka producer/consumer — events will accumulate in the outbox only: {}", it.message)
        }
    }

    configureApp(
        appConfig,
        mongoDatabaseFactory,
        authService,
        userService,
        shipmentService,
        warehouseService,
        deliveryService,
        trackingService,
        notificationService,
        analyticsService,
        rateLimiter,
        appConfig.rateLimit,
        adminService,
    )

    monitor.subscribe(ApplicationStopped) {
        logger.info("Shutting down — closing MongoDB client and any Kafka/Redis connections.")
        outboxPublisherWorker?.stop()
        shipmentEventConsumer?.stop()
        kafkaProducerService?.close()
        shipmentCache?.close()
        rateLimiter?.close()
        mongoDatabaseFactory.close()
    }

    logger.info("ParcelPulse started (development=${appConfig.server.isDevelopment}).")
}

/**
 * Installs every plugin and wires routing. Pure function of its arguments — no global state.
 *
 * [trackingService], [notificationService], [analyticsService], [rateLimiter] are all trailing
 * and optional (`null` default) specifically so [AuthRoutesTest]'s and [TestAppFactory]'s
 * existing fixed 7-positional-argument calls keep compiling untouched; when any is `null`,
 * [configureRouting] simply skips registering that feature's routes rather than registering a
 * broken/NPE-prone handler. Only `Application.module()` passes every argument.
 */
fun Application.configureApp(
    appConfig: AppConfig,
    mongoDatabaseFactory: MongoDatabaseFactory,
    authService: AuthService,
    userService: UserService,
    shipmentService: ShipmentService,
    warehouseService: WarehouseService,
    deliveryService: DeliveryService,
    trackingService: TrackingService? = null,
    notificationService: NotificationService? = null,
    analyticsService: AnalyticsService? = null,
    rateLimiter: RateLimiter? = null,
    rateLimitSettings: RateLimitSettings = RateLimitSettings(),
    adminService: AdminService? = null,
) {
    configureSerialization()
    configureStatusPages()
    configureLogging()
    configureRequestValidation()
    configureSecurity(appConfig.jwt)
    configureRouting(
        appConfig,
        mongoDatabaseFactory,
        authService,
        userService,
        shipmentService,
        warehouseService,
        deliveryService,
        trackingService,
        notificationService,
        analyticsService,
        rateLimiter,
        rateLimitSettings,
        adminService,
    )
}
