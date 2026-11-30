package com.parcelpulse.analytics

import com.parcelpulse.config.MongoSettings
import com.parcelpulse.database.MongoDatabaseFactory
import com.parcelpulse.domain.model.Role
import com.parcelpulse.security.UserPrincipal
import com.parcelpulse.service.AnalyticsService
import com.parcelpulse.service.DeliveryService
import com.parcelpulse.testutil.InMemoryDeliveryAssignmentRepository
import com.parcelpulse.testutil.InMemoryDeliveryAttemptRepository
import com.parcelpulse.testutil.InMemoryShipmentRepository
import com.parcelpulse.testutil.InMemoryUserRepository
import com.parcelpulse.testutil.InMemoryWarehouseRepository
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.bson.Document
import org.testcontainers.containers.MongoDBContainer
import org.testcontainers.utility.DockerClientFactory
import com.parcelpulse.common.ForbiddenException

private fun principal(userId: String, role: Role) = UserPrincipal(userId = userId, email = "$userId@example.com", role = role)

/**
 * [AnalyticsService] builds its [org.bson.Document]-typed Mongo collection handles eagerly in
 * its constructor but only actually talks to MongoDB inside [AnalyticsService.platformOverview]
 * and [AnalyticsService.warehouseAnalytics] — [AnalyticsService.agentAnalytics] delegates
 * entirely to [DeliveryService]. That split is exactly what lets the authorization tests below
 * run with zero MongoDB (same "constructed but never exercised" trick already used for
 * [MongoDatabaseFactory] in [com.parcelpulse.auth.AuthRoutesTest]), while the aggregation-pipeline
 * test further down genuinely needs a real MongoDB and is gated accordingly.
 */
class AnalyticsServiceTest : StringSpec({

    "agentAnalytics is administrator- or self-only, authorization checked before any Mongo access" {
        val shipmentRepo = InMemoryShipmentRepository()
        val userRepo = InMemoryUserRepository()
        val deliveryService = DeliveryService(
            shipmentRepo,
            com.parcelpulse.service.ShipmentService(shipmentRepo, InMemoryWarehouseRepository()),
            InMemoryDeliveryAssignmentRepository(),
            InMemoryDeliveryAttemptRepository(),
            userRepo,
        )
        val unreachableMongo = MongoDatabaseFactory(MongoSettings("mongodb://localhost:1/", "unused"))
        val analytics = AnalyticsService(unreachableMongo.database, InMemoryWarehouseRepository(), deliveryService)

        shouldThrow<ForbiddenException> { analytics.agentAnalytics(principal("agent-2", Role.DELIVERY_AGENT), "agent-1") }
        shouldThrow<ForbiddenException> { analytics.agentAnalytics(principal("cust-1", Role.CUSTOMER), "agent-1") }

        // Self and administrator are both allowed through to DeliveryService, which is itself
        // backed by in-memory fakes here — still zero real Mongo calls.
        val self = analytics.agentAnalytics(principal("agent-1", Role.DELIVERY_AGENT), "agent-1")
        self.agentId shouldBe "agent-1"
        val asAdmin = analytics.agentAnalytics(principal("admin-1", Role.ADMINISTRATOR), "agent-1")
        asAdmin.agentId shouldBe "agent-1"
    }

    "platformOverview is administrator-only" {
        val unreachableMongo = MongoDatabaseFactory(MongoSettings("mongodb://localhost:1/", "unused"))
        val deliveryService = DeliveryService(
            InMemoryShipmentRepository(),
            com.parcelpulse.service.ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository()),
            InMemoryDeliveryAssignmentRepository(),
            InMemoryDeliveryAttemptRepository(),
            InMemoryUserRepository(),
        )
        val analytics = AnalyticsService(unreachableMongo.database, InMemoryWarehouseRepository(), deliveryService)

        // Forbidden is thrown before any aggregation pipeline runs, so this needs no real Mongo.
        shouldThrow<ForbiddenException> { analytics.platformOverview(principal("cust-1", Role.CUSTOMER), 30) }
        shouldThrow<ForbiddenException> { analytics.platformOverview(principal("agent-1", Role.DELIVERY_AGENT), 30) }
        shouldThrow<ForbiddenException> { analytics.platformOverview(principal("mgr-1", Role.WAREHOUSE_MANAGER), 30) }
    }

    "platformOverview aggregates real shipment documents by status and total count".config(
        enabled = DockerClientFactory.instance().isDockerAvailable,
    ) {
        val mongo = MongoDBContainer("mongo:7")
        mongo.start()
        try {
            val factory = MongoDatabaseFactory(MongoSettings(mongo.connectionString, "analytics-test"))
            try {
                val shipments = factory.database.getCollection<Document>("shipments")
                val now = System.currentTimeMillis()
                shipments.insertOne(
                    Document("status", "DELIVERED")
                        .append("createdAtEpochMillis", now)
                        .append("statusHistory", listOf(Document("status", "DELIVERED").append("atEpochMillis", now + 1000))),
                )
                shipments.insertOne(Document("status", "IN_TRANSIT").append("createdAtEpochMillis", now))
                shipments.insertOne(Document("status", "DELIVERY_FAILED").append("createdAtEpochMillis", now))

                val deliveryService = DeliveryService(
                    InMemoryShipmentRepository(),
                    com.parcelpulse.service.ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository()),
                    InMemoryDeliveryAssignmentRepository(),
                    InMemoryDeliveryAttemptRepository(),
                    InMemoryUserRepository(),
                )
                val analytics = AnalyticsService(factory.database, InMemoryWarehouseRepository(), deliveryService)

                val overview = analytics.platformOverview(principal("admin-1", Role.ADMINISTRATOR), 30)
                overview.totalShipments shouldBe 3L
                overview.delivered shouldBe 1L
                overview.failedDeliveries shouldBe 1L
                overview.byStatus.size shouldBe 3
            } finally {
                factory.close()
            }
        } finally {
            mongo.stop()
        }
    }
})
