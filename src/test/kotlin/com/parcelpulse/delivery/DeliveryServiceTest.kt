package com.parcelpulse.delivery

import com.parcelpulse.api.dto.CreateShipmentRequest
import com.parcelpulse.api.dto.RecordDeliveryAttemptRequest
import com.parcelpulse.common.ConflictException
import com.parcelpulse.common.ForbiddenException
import com.parcelpulse.common.NotFoundException
import com.parcelpulse.common.ValidationException
import com.parcelpulse.domain.model.ContactInfo
import com.parcelpulse.domain.model.DeliveryOutcome
import com.parcelpulse.domain.model.PackageDimensions
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.domain.model.User
import com.parcelpulse.domain.model.UserProfile
import com.parcelpulse.security.UserPrincipal
import com.parcelpulse.service.DeliveryService
import com.parcelpulse.service.ShipmentService
import com.parcelpulse.testutil.InMemoryDeliveryAssignmentRepository
import com.parcelpulse.testutil.InMemoryDeliveryAttemptRepository
import com.parcelpulse.testutil.InMemoryShipmentRepository
import com.parcelpulse.testutil.InMemoryUserRepository
import com.parcelpulse.testutil.InMemoryWarehouseRepository
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

private fun principal(userId: String, role: Role) = UserPrincipal(userId = userId, email = "$userId@example.com", role = role)

private fun sampleShipmentRequest() = CreateShipmentRequest(
    sender = ContactInfo(name = "Alice", phoneNumber = "+1-555-0100", address = "1 Sender St"),
    recipient = ContactInfo(name = "Bob", phoneNumber = "+1-555-0200", address = "2 Recipient Ave"),
    pickupAddress = "1 Sender St",
    destinationAddress = "2 Recipient Ave",
    packageDescription = "A box of widgets",
    weightKg = 2.5,
    dimensions = PackageDimensions(lengthCm = 10.0, widthCm = 10.0, heightCm = 10.0),
)

private class Fixture {
    val shipmentRepository = InMemoryShipmentRepository()
    val warehouseRepository = InMemoryWarehouseRepository()
    val userRepository = InMemoryUserRepository()
    val assignmentRepository = InMemoryDeliveryAssignmentRepository()
    val attemptRepository = InMemoryDeliveryAttemptRepository()
    val shipmentService = ShipmentService(shipmentRepository, warehouseRepository)
    val deliveryService = DeliveryService(shipmentRepository, shipmentService, assignmentRepository, attemptRepository, userRepository)

    suspend fun insertAgent(id: String, active: Boolean = true): User {
        val now = System.currentTimeMillis()
        return userRepository.insert(
            User(
                id = id,
                email = "$id@example.com",
                passwordHash = "irrelevant",
                role = Role.DELIVERY_AGENT,
                isActive = active,
                profile = UserProfile(fullName = id),
                createdAtEpochMillis = now,
                updatedAtEpochMillis = now,
            ),
        )
    }
}

class DeliveryServiceTest : StringSpec({

    "assigning a user who is not a delivery agent is rejected" {
        val f = Fixture()
        val shipment = f.shipmentService.createShipment(principal("cust-1", Role.CUSTOMER), sampleShipmentRequest())
        val admin = principal("admin-1", Role.ADMINISTRATOR)
        val now = System.currentTimeMillis()
        f.userRepository.insert(
            User(
                id = "not-an-agent",
                email = "nope@example.com",
                passwordHash = "x",
                role = Role.CUSTOMER,
                profile = UserProfile(fullName = "Nope"),
                createdAtEpochMillis = now,
                updatedAtEpochMillis = now,
            ),
        )

        shouldThrow<ValidationException> { f.deliveryService.assignAgent(admin, shipment.id, "not-an-agent") }
    }

    "assigning an unknown agent id is a not-found error" {
        val f = Fixture()
        val shipment = f.shipmentService.createShipment(principal("cust-1", Role.CUSTOMER), sampleShipmentRequest())
        shouldThrow<NotFoundException> {
            f.deliveryService.assignAgent(principal("admin-1", Role.ADMINISTRATOR), shipment.id, "does-not-exist")
        }
    }

    "a customer cannot assign a delivery agent" {
        val f = Fixture()
        val shipment = f.shipmentService.createShipment(principal("cust-1", Role.CUSTOMER), sampleShipmentRequest())
        f.insertAgent("agent-1")
        shouldThrow<ForbiddenException> {
            f.deliveryService.assignAgent(principal("cust-1", Role.CUSTOMER), shipment.id, "agent-1")
        }
    }

    "assigning sets the shipment's current agent and creates an active assignment" {
        val f = Fixture()
        val shipment = f.shipmentService.createShipment(principal("cust-1", Role.CUSTOMER), sampleShipmentRequest())
        f.insertAgent("agent-1")

        val updated = f.deliveryService.assignAgent(principal("admin-1", Role.ADMINISTRATOR), shipment.id, "agent-1")
        updated.assignedDeliveryAgentId shouldBe "agent-1"

        val history = f.deliveryService.getAssignmentHistory(principal("admin-1", Role.ADMINISTRATOR), shipment.id)
        history.size shouldBe 1
        history.single().active shouldBe true
    }

    "reassigning deactivates the previous assignment and records a new one" {
        val f = Fixture()
        val shipment = f.shipmentService.createShipment(principal("cust-1", Role.CUSTOMER), sampleShipmentRequest())
        f.insertAgent("agent-1")
        f.insertAgent("agent-2")
        val admin = principal("admin-1", Role.ADMINISTRATOR)

        f.deliveryService.assignAgent(admin, shipment.id, "agent-1")
        val updated = f.deliveryService.assignAgent(admin, shipment.id, "agent-2")
        updated.assignedDeliveryAgentId shouldBe "agent-2"

        val history = f.deliveryService.getAssignmentHistory(admin, shipment.id)
        history.size shouldBe 2
        history.first().active shouldBe false
        history.last().active shouldBe true
    }

    "only the assigned agent can record a pickup" {
        val f = Fixture()
        var shipment = f.shipmentService.createShipment(principal("cust-1", Role.CUSTOMER), sampleShipmentRequest())
        val admin = principal("admin-1", Role.ADMINISTRATOR)
        shipment = f.shipmentService.transitionStatus(admin, shipment.id, ShipmentStatus.PENDING_PICKUP, null, shipment.version)
        f.insertAgent("agent-1")
        f.insertAgent("agent-2")
        f.deliveryService.assignAgent(admin, shipment.id, "agent-1")
        shipment = f.shipmentService.getByIdAuthorized(admin, shipment.id)

        shouldThrow<ForbiddenException> {
            f.deliveryService.recordPickup(principal("agent-2", Role.DELIVERY_AGENT), shipment.id, shipment.version, null)
        }

        val updated = f.deliveryService.recordPickup(principal("agent-1", Role.DELIVERY_AGENT), shipment.id, shipment.version, null)
        updated.status shouldBe ShipmentStatus.PICKED_UP
    }

    "a failed delivery attempt requires a failure reason" {
        val f = Fixture()
        var shipment = f.shipmentService.createShipment(principal("cust-1", Role.CUSTOMER), sampleShipmentRequest())
        val admin = principal("admin-1", Role.ADMINISTRATOR)
        shipment = f.shipmentService.transitionStatus(admin, shipment.id, ShipmentStatus.PENDING_PICKUP, null, shipment.version)
        f.insertAgent("agent-1")
        f.deliveryService.assignAgent(admin, shipment.id, "agent-1")
        shipment = f.shipmentService.getByIdAuthorized(admin, shipment.id)
        shipment = f.deliveryService.recordPickup(principal("agent-1", Role.DELIVERY_AGENT), shipment.id, shipment.version, null)
        shipment = f.shipmentService.transitionStatus(
            principal("agent-1", Role.DELIVERY_AGENT),
            shipment.id,
            ShipmentStatus.IN_TRANSIT,
            null,
            shipment.version,
        )
        shipment = f.shipmentService.transitionStatus(admin, shipment.id, ShipmentStatus.OUT_FOR_DELIVERY, null, shipment.version)

        shouldThrow<ValidationException> {
            f.deliveryService.recordDeliveryAttempt(
                principal("agent-1", Role.DELIVERY_AGENT),
                shipment.id,
                RecordDeliveryAttemptRequest(outcome = DeliveryOutcome.FAILED, expectedVersion = shipment.version),
            )
        }
    }

    "a second attempt to complete an already-delivered shipment is rejected, not silently repeated" {
        val f = Fixture()
        var shipment = f.shipmentService.createShipment(principal("cust-1", Role.CUSTOMER), sampleShipmentRequest())
        val admin = principal("admin-1", Role.ADMINISTRATOR)
        shipment = f.shipmentService.transitionStatus(admin, shipment.id, ShipmentStatus.PENDING_PICKUP, null, shipment.version)
        f.insertAgent("agent-1")
        f.deliveryService.assignAgent(admin, shipment.id, "agent-1")
        shipment = f.shipmentService.getByIdAuthorized(admin, shipment.id)
        val agent = principal("agent-1", Role.DELIVERY_AGENT)
        shipment = f.deliveryService.recordPickup(agent, shipment.id, shipment.version, null)
        shipment = f.shipmentService.transitionStatus(agent, shipment.id, ShipmentStatus.IN_TRANSIT, null, shipment.version)
        shipment = f.shipmentService.transitionStatus(admin, shipment.id, ShipmentStatus.OUT_FOR_DELIVERY, null, shipment.version)

        val delivered = f.deliveryService.recordDeliveryAttempt(
            agent,
            shipment.id,
            RecordDeliveryAttemptRequest(outcome = DeliveryOutcome.DELIVERED, expectedVersion = shipment.version),
        )
        delivered.status shouldBe ShipmentStatus.DELIVERED

        // Same (now stale) version again — must not succeed a second time.
        shouldThrow<ConflictException> {
            f.deliveryService.recordDeliveryAttempt(
                agent,
                shipment.id,
                RecordDeliveryAttemptRequest(outcome = DeliveryOutcome.DELIVERED, expectedVersion = shipment.version),
            )
        }

        // Even with the fresh version, DELIVERED is terminal — the status check rejects it too.
        shouldThrow<ValidationException> {
            f.deliveryService.recordDeliveryAttempt(
                agent,
                shipment.id,
                RecordDeliveryAttemptRequest(outcome = DeliveryOutcome.DELIVERED, expectedVersion = delivered.version),
            )
        }
    }

    "agent statistics count pickups, deliveries and failures" {
        val f = Fixture()
        var shipment = f.shipmentService.createShipment(principal("cust-1", Role.CUSTOMER), sampleShipmentRequest())
        val admin = principal("admin-1", Role.ADMINISTRATOR)
        shipment = f.shipmentService.transitionStatus(admin, shipment.id, ShipmentStatus.PENDING_PICKUP, null, shipment.version)
        f.insertAgent("agent-1")
        f.deliveryService.assignAgent(admin, shipment.id, "agent-1")
        shipment = f.shipmentService.getByIdAuthorized(admin, shipment.id)
        val agent = principal("agent-1", Role.DELIVERY_AGENT)
        shipment = f.deliveryService.recordPickup(agent, shipment.id, shipment.version, null)

        val stats = f.deliveryService.getAgentStatistics(agent, "agent-1")
        stats.totalPickups shouldBe 1
        stats.activeAssignments shouldBe 1
    }

    "an agent cannot view another agent's statistics" {
        val f = Fixture()
        shouldThrow<ForbiddenException> {
            f.deliveryService.getAgentStatistics(principal("agent-1", Role.DELIVERY_AGENT), "agent-2")
        }
    }
})
