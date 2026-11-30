package com.parcelpulse.admin

import com.parcelpulse.config.MongoSettings
import com.parcelpulse.database.MongoDatabaseFactory
import com.parcelpulse.domain.model.ContactInfo
import com.parcelpulse.domain.model.DeliveryAttempt
import com.parcelpulse.domain.model.DeliveryOutcome
import com.parcelpulse.domain.model.PackageDimensions
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.Shipment
import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.domain.model.User
import com.parcelpulse.domain.model.UserProfile
import com.parcelpulse.service.AdminService
import com.parcelpulse.service.AnalyticsService
import com.parcelpulse.service.DeliveryService
import com.parcelpulse.service.ShipmentService
import com.parcelpulse.service.UserService
import com.parcelpulse.service.WarehouseService
import com.parcelpulse.testutil.InMemoryAuditLogRepository
import com.parcelpulse.testutil.InMemoryDeliveryAssignmentRepository
import com.parcelpulse.testutil.InMemoryDeliveryAttemptRepository
import com.parcelpulse.testutil.InMemoryNotificationRepository
import com.parcelpulse.testutil.InMemoryRefreshTokenRepository
import com.parcelpulse.testutil.InMemoryShipmentRepository
import com.parcelpulse.testutil.InMemoryUserRepository
import com.parcelpulse.testutil.InMemoryWarehouseRepository
import com.parcelpulse.testutil.InMemoryWarehouseShipmentRecordRepository
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe

/**
 * Covers everything in [AdminService] that only needs the in-memory fakes already used
 * throughout this project (see testutil/) — i.e. everything except [AdminService.getDashboard],
 * which calls [AnalyticsService.platformOverview] and therefore needs a real [com.mongodb.kotlin.coroutine.client.MongoDatabase]
 * for its aggregation pipelines (same constraint [AnalyticsServiceTest] documents). Per
 * PROJECT_STATUS.md, this sandbox has no network access to Maven Central and no reachable Docker
 * daemon, so — like every other test file in this project — these cases are written to the
 * project's Kotest conventions and believed correct, but **have not actually been executed**.
 *
 * The [AnalyticsService] instance below is constructed against an address nothing is listening
 * on and is never invoked by any test in this file (the same "construct but don't call" trick
 * [AnalyticsServiceTest] already uses for its own non-aggregation cases) — [AdminService]'s
 * constructor requires a non-null [AnalyticsService], but these tests exercise only the methods
 * that don't reach it.
 */
class AdminServiceTest : StringSpec({

    fun newShipment(customerId: String = "cust-1", status: ShipmentStatus = ShipmentStatus.CREATED, warehouseId: String? = null, agentId: String? = null) = Shipment(
        trackingNumber = "PP-" + java.util.UUID.randomUUID().toString().take(8).uppercase(),
        customerId = customerId,
        sender = ContactInfo(fullName = "Sender", phoneNumber = "+10000000000"),
        recipient = ContactInfo(fullName = "Recipient", phoneNumber = "+10000000001"),
        pickupAddress = "123 Pickup St",
        destinationAddress = "456 Destination Ave",
        packageDescription = "Books",
        weightKg = 2.0,
        dimensions = PackageDimensions(lengthCm = 10.0, widthCm = 10.0, heightCm = 10.0),
        status = status,
        currentWarehouseId = warehouseId,
        assignedDeliveryAgentId = agentId,
        createdAtEpochMillis = System.currentTimeMillis(),
        updatedAtEpochMillis = System.currentTimeMillis(),
    )

    "admin shipment search is unscoped and supports filtering by warehouse and status" {
        val shipmentRepository = InMemoryShipmentRepository()
        val warehouseRepository = InMemoryWarehouseRepository()
        val deliveryAttemptRepository = InMemoryDeliveryAttemptRepository()
        val notificationRepository = InMemoryNotificationRepository()
        val auditLogRepository = InMemoryAuditLogRepository()
        val userRepository = InMemoryUserRepository()
        val shipmentService = ShipmentService(shipmentRepository, warehouseRepository)
        val userService = UserService(userRepository, InMemoryRefreshTokenRepository())
        val warehouseService = WarehouseService(warehouseRepository, shipmentRepository, InMemoryWarehouseShipmentRecordRepository(), shipmentService)
        val deliveryService = DeliveryService(shipmentRepository, shipmentService, InMemoryDeliveryAssignmentRepository(), deliveryAttemptRepository, userRepository)
        val analyticsService = AnalyticsService(MongoDatabaseFactory(MongoSettings("mongodb://127.0.0.1:1", "unused")).database, warehouseRepository, deliveryService)
        val adminService = AdminService(
            userRepository, warehouseRepository, shipmentRepository, deliveryAttemptRepository,
            notificationRepository, auditLogRepository, userService, warehouseService, shipmentService,
            deliveryService, analyticsService,
        )

        shipmentRepository.insert(newShipment(customerId = "cust-a", status = ShipmentStatus.CREATED, warehouseId = "wh-1"))
        shipmentRepository.insert(newShipment(customerId = "cust-b", status = ShipmentStatus.DELIVERED, warehouseId = "wh-2"))
        shipmentRepository.insert(newShipment(customerId = "cust-c", status = ShipmentStatus.CREATED, warehouseId = "wh-2"))

        val atWh2 = adminService.searchShipments(
            status = null, priority = null, warehouseId = "wh-2", deliveryAgentId = null,
            query = null, createdFromEpochMillis = null, createdToEpochMillis = null, page = 1, pageSize = 20,
        )
        atWh2.shipments shouldHaveSize 2

        val createdOnly = adminService.searchShipments(
            status = ShipmentStatus.CREATED, priority = null, warehouseId = null, deliveryAgentId = null,
            query = null, createdFromEpochMillis = null, createdToEpochMillis = null, page = 1, pageSize = 20,
        )
        createdOnly.shipments shouldHaveSize 2
    }

    "getFailedDeliveries returns only FAILED attempts, platform-wide" {
        val deliveryAttemptRepository = InMemoryDeliveryAttemptRepository()
        val shipmentRepository = InMemoryShipmentRepository()
        val warehouseRepository = InMemoryWarehouseRepository()
        val notificationRepository = InMemoryNotificationRepository()
        val auditLogRepository = InMemoryAuditLogRepository()
        val userRepository = InMemoryUserRepository()
        val shipmentService = ShipmentService(shipmentRepository, warehouseRepository)
        val userService = UserService(userRepository, InMemoryRefreshTokenRepository())
        val warehouseService = WarehouseService(warehouseRepository, shipmentRepository, InMemoryWarehouseShipmentRecordRepository(), shipmentService)
        val deliveryService = DeliveryService(shipmentRepository, shipmentService, InMemoryDeliveryAssignmentRepository(), deliveryAttemptRepository, userRepository)
        val analyticsService = AnalyticsService(MongoDatabaseFactory(MongoSettings("mongodb://127.0.0.1:1", "unused")).database, warehouseRepository, deliveryService)
        val adminService = AdminService(
            userRepository, warehouseRepository, shipmentRepository, deliveryAttemptRepository,
            notificationRepository, auditLogRepository, userService, warehouseService, shipmentService,
            deliveryService, analyticsService,
        )

        deliveryAttemptRepository.insert(DeliveryAttempt(shipmentId = "s1", deliveryAgentId = "a1", outcome = DeliveryOutcome.PICKUP, attemptedAtEpochMillis = 1))
        deliveryAttemptRepository.insert(DeliveryAttempt(shipmentId = "s1", deliveryAgentId = "a1", outcome = DeliveryOutcome.FAILED, failureReason = "No answer", attemptedAtEpochMillis = 2))
        deliveryAttemptRepository.insert(DeliveryAttempt(shipmentId = "s2", deliveryAgentId = "a2", outcome = DeliveryOutcome.FAILED, failureReason = "Wrong address", attemptedAtEpochMillis = 3))

        val (failed, total) = adminService.getFailedDeliveries(page = 1, pageSize = 20)
        total shouldBe 2
        failed shouldHaveSize 2
        failed.all { it.outcome == DeliveryOutcome.FAILED } shouldBe true
    }

    "audit logs can be filtered by action and target" {
        val auditLogRepository = InMemoryAuditLogRepository()
        val shipmentRepository = InMemoryShipmentRepository()
        val warehouseRepository = InMemoryWarehouseRepository()
        val deliveryAttemptRepository = InMemoryDeliveryAttemptRepository()
        val notificationRepository = InMemoryNotificationRepository()
        val userRepository = InMemoryUserRepository()
        val shipmentService = ShipmentService(shipmentRepository, warehouseRepository)
        val userService = UserService(userRepository, InMemoryRefreshTokenRepository(), auditLogRepository)
        val warehouseService = WarehouseService(warehouseRepository, shipmentRepository, InMemoryWarehouseShipmentRecordRepository(), shipmentService)
        val deliveryService = DeliveryService(shipmentRepository, shipmentService, InMemoryDeliveryAssignmentRepository(), deliveryAttemptRepository, userRepository)
        val analyticsService = AnalyticsService(MongoDatabaseFactory(MongoSettings("mongodb://127.0.0.1:1", "unused")).database, warehouseRepository, deliveryService)
        val adminService = AdminService(
            userRepository, warehouseRepository, shipmentRepository, deliveryAttemptRepository,
            notificationRepository, auditLogRepository, userService, warehouseService, shipmentService,
            deliveryService, analyticsService,
        )

        val admin = userRepository.insert(
            User(
                email = "admin@example.com", passwordHash = "x", role = Role.ADMINISTRATOR,
                profile = UserProfile(fullName = "Admin"),
                createdAtEpochMillis = System.currentTimeMillis(), updatedAtEpochMillis = System.currentTimeMillis(),
            ),
        )
        val created = userService.createPrivilegedUser(
            com.parcelpulse.api.dto.CreatePrivilegedUserRequest(
                email = "wm@example.com", password = "StrongPass1", fullName = "WM", role = Role.WAREHOUSE_MANAGER,
            ),
            admin,
        )

        val byAction = adminService.getAuditLogs(actorUserId = null, targetType = null, targetId = null, action = "USER_CREATED", page = 1, pageSize = 10)
        byAction.totalCount shouldBe 1
        byAction.logs[0].targetId shouldBe created.id
    }
})
