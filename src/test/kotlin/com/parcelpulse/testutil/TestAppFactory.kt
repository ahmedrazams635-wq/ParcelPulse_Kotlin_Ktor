package com.parcelpulse.testutil

import com.parcelpulse.config.AppConfig
import com.parcelpulse.config.JwtSettings
import com.parcelpulse.config.MongoSettings
import com.parcelpulse.config.RateLimitSettings
import com.parcelpulse.config.ServerSettings
import com.parcelpulse.configureApp
import com.parcelpulse.database.MongoDatabaseFactory
import com.parcelpulse.notification.EmailNotificationProvider
import com.parcelpulse.ratelimit.RateLimiter
import com.parcelpulse.security.JwtService
import com.parcelpulse.service.AnalyticsService
import com.parcelpulse.service.AuthService
import com.parcelpulse.service.DeliveryService
import com.parcelpulse.service.NotificationService
import com.parcelpulse.service.ShipmentService
import com.parcelpulse.service.TrackingService
import com.parcelpulse.service.UserService
import com.parcelpulse.service.WarehouseService
import io.ktor.server.application.Application

/**
 * Captures every email a test's [NotificationService] "sends" instead of actually sending
 * anything — mirrors [com.parcelpulse.notification.ConsoleEmailProvider]'s "never needs real
 * credentials" contract but keeps the sends in memory so a test can assert on them.
 */
class RecordingEmailProvider : EmailNotificationProvider {
    data class SentEmail(val toUserId: String, val subject: String, val body: String)

    val sent = mutableListOf<SentEmail>()

    override suspend fun send(toUserId: String, subject: String, body: String) {
        sent.add(SentEmail(toUserId, subject, body))
    }
}

/**
 * Wires one full, in-memory-backed dependency graph — the Phase 4-6 analogue of the
 * four repositories + two services [com.parcelpulse.auth.AuthRoutesTest] wires by hand.
 * Exposed as a class (not just a function) so a test can reach into e.g. [userRepository]
 * to seed a privileged account that can't be created through the public API alone.
 *
 * Phase 7/8 additions ([locationUpdateRepository] onward) follow the exact same no-Kafka/no-Redis
 * pattern as production: [rateLimiter] stays `null` (fails open — nothing is actually rate
 * limited in a test unless a test constructs its own [RateLimiter] against a real Redis), and
 * events go straight to the in-memory outbox with no Kafka broker involved — any test that cares
 * about outbox contents reads [outboxEventRepository] directly.
 */
class TestAppDependencies(
    val userRepository: InMemoryUserRepository = InMemoryUserRepository(),
    val refreshTokenRepository: InMemoryRefreshTokenRepository = InMemoryRefreshTokenRepository(),
    val passwordResetTokenRepository: InMemoryPasswordResetTokenRepository = InMemoryPasswordResetTokenRepository(),
    val shipmentRepository: InMemoryShipmentRepository = InMemoryShipmentRepository(),
    val warehouseRepository: InMemoryWarehouseRepository = InMemoryWarehouseRepository(),
    val warehouseShipmentRecordRepository: InMemoryWarehouseShipmentRecordRepository = InMemoryWarehouseShipmentRecordRepository(),
    val deliveryAssignmentRepository: InMemoryDeliveryAssignmentRepository = InMemoryDeliveryAssignmentRepository(),
    val deliveryAttemptRepository: InMemoryDeliveryAttemptRepository = InMemoryDeliveryAttemptRepository(),
    val locationUpdateRepository: InMemoryLocationUpdateRepository = InMemoryLocationUpdateRepository(),
    val outboxEventRepository: InMemoryOutboxEventRepository = InMemoryOutboxEventRepository(),
    val processedKafkaEventRepository: InMemoryProcessedKafkaEventRepository = InMemoryProcessedKafkaEventRepository(),
    val notificationRepository: InMemoryNotificationRepository = InMemoryNotificationRepository(),
    val emailProvider: RecordingEmailProvider = RecordingEmailProvider(),
    val rateLimiter: RateLimiter? = null,
    val rateLimitSettings: RateLimitSettings = RateLimitSettings(),
) {
    val jwtSettings: JwtSettings = testJwtSettings()
    private val jwtService = JwtService(jwtSettings)

    /** Writes to [outboxEventRepository] only — never touches a real Kafka broker. */
    val eventPublisher = com.parcelpulse.kafka.OutboxEventPublisher(outboxEventRepository)

    val authService = AuthService(userRepository, refreshTokenRepository, passwordResetTokenRepository, jwtService)
    val userService = UserService(userRepository, refreshTokenRepository)
    val shipmentService = ShipmentService(shipmentRepository, warehouseRepository, eventPublisher, cache = null)
    val warehouseService =
        WarehouseService(warehouseRepository, shipmentRepository, warehouseShipmentRecordRepository, shipmentService, eventPublisher)
    val deliveryService = DeliveryService(
        shipmentRepository,
        shipmentService,
        deliveryAssignmentRepository,
        deliveryAttemptRepository,
        userRepository,
        eventPublisher,
    )
    val trackingService = TrackingService(shipmentService, locationUpdateRepository)
    val notificationService = NotificationService(notificationRepository, emailProvider)
    val analyticsService: AnalyticsService? = null // requires a real MongoDatabase for aggregation; see AnalyticsServiceTest
}

fun Application.testApp(deps: TestAppDependencies, isDevelopment: Boolean = true) {
    val appConfig = AppConfig(
        mongo = MongoSettings("mongodb://localhost:27017", "parcelpulse-test"),
        jwt = deps.jwtSettings,
        server = ServerSettings(isDevelopment = isDevelopment),
        rateLimit = deps.rateLimitSettings,
    )
    // Constructed but never exercised — routing needs an instance for /health/ready — exactly the
    // same reasoning as AuthRoutesTest.testApp.
    val mongoDatabaseFactory = MongoDatabaseFactory(appConfig.mongo)

    configureApp(
        appConfig,
        mongoDatabaseFactory,
        deps.authService,
        deps.userService,
        deps.shipmentService,
        deps.warehouseService,
        deps.deliveryService,
        deps.trackingService,
        deps.notificationService,
        deps.analyticsService,
        deps.rateLimiter,
        deps.rateLimitSettings,
    )
}
