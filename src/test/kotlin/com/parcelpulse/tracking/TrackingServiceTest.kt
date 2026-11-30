package com.parcelpulse.tracking

import com.parcelpulse.api.dto.CreateShipmentRequest
import com.parcelpulse.common.ForbiddenException
import com.parcelpulse.common.NotFoundException
import com.parcelpulse.common.ValidationException
import com.parcelpulse.domain.model.ContactInfo
import com.parcelpulse.domain.model.PackageDimensions
import com.parcelpulse.domain.model.Role
import com.parcelpulse.security.UserPrincipal
import com.parcelpulse.service.ShipmentService
import com.parcelpulse.service.TrackingService
import com.parcelpulse.testutil.InMemoryLocationUpdateRepository
import com.parcelpulse.testutil.InMemoryShipmentRepository
import com.parcelpulse.testutil.InMemoryWarehouseRepository
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

private fun principal(userId: String = "user-1", role: Role = Role.CUSTOMER) =
    UserPrincipal(userId = userId, email = "$userId@example.com", role = role)

private fun sampleRequest() = CreateShipmentRequest(
    customerId = null,
    sender = ContactInfo(name = "Alice", phoneNumber = "+1-555-0100", address = "1 Sender St"),
    recipient = ContactInfo(name = "Bob", phoneNumber = "+1-555-0200", address = "2 Recipient Ave"),
    pickupAddress = "1 Sender St",
    destinationAddress = "2 Recipient Ave",
    packageDescription = "A box of widgets",
    weightKg = 2.5,
    dimensions = PackageDimensions(lengthCm = 10.0, widthCm = 10.0, heightCm = 10.0),
)

class TrackingServiceTest : StringSpec({

    "public lookup finds a shipment by tracking number with no latest location yet" {
        val shipmentRepo = InMemoryShipmentRepository()
        val shipmentService = ShipmentService(shipmentRepo, InMemoryWarehouseRepository())
        val tracking = TrackingService(shipmentService, InMemoryLocationUpdateRepository())
        val customer = principal("cust-1")
        val shipment = shipmentService.createShipment(customer, sampleRequest())

        val (found, latestLocation) = tracking.publicLookup(shipment.trackingNumber)

        found.id shouldBe shipment.id
        latestLocation.shouldBeNull()
    }

    "public lookup throws NotFoundException for an unknown tracking number" {
        val shipmentService = ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository())
        val tracking = TrackingService(shipmentService, InMemoryLocationUpdateRepository())

        shouldThrow<NotFoundException> { tracking.publicLookup("PP-DOES-NOT-EXIST") }
    }

    "only the currently assigned delivery agent may record a location update" {
        val shipmentRepo = InMemoryShipmentRepository()
        val shipmentService = ShipmentService(shipmentRepo, InMemoryWarehouseRepository())
        val tracking = TrackingService(shipmentService, InMemoryLocationUpdateRepository())
        val customer = principal("cust-1")
        val shipment = shipmentService.createShipment(customer, sampleRequest())

        // Simulate an assignment directly on the stored shipment (DeliveryService's job in
        // production) so this test can stay focused on TrackingService's own authorization check.
        shipmentRepo.insert(shipment.copy(assignedDeliveryAgentId = "agent-1"))

        val wrongAgent = principal("agent-2", Role.DELIVERY_AGENT)
        shouldThrow<ForbiddenException> { tracking.recordLocationUpdate(wrongAgent, shipment.id, 1.0, 1.0, null) }

        val rightAgent = principal("agent-1", Role.DELIVERY_AGENT)
        val update = tracking.recordLocationUpdate(rightAgent, shipment.id, 40.7128, -74.0060, "At the curb")
        update.shipmentId shouldBe shipment.id
        update.latitude shouldBe 40.7128
    }

    "latitude and longitude are validated before being persisted" {
        val shipmentRepo = InMemoryShipmentRepository()
        val shipmentService = ShipmentService(shipmentRepo, InMemoryWarehouseRepository())
        val tracking = TrackingService(shipmentService, InMemoryLocationUpdateRepository())
        val customer = principal("cust-1")
        val shipment = shipmentService.createShipment(customer, sampleRequest())
        shipmentRepo.insert(shipment.copy(assignedDeliveryAgentId = "agent-1"))
        val agent = principal("agent-1", Role.DELIVERY_AGENT)

        shouldThrow<ValidationException> { tracking.recordLocationUpdate(agent, shipment.id, 95.0, 0.0, null) }
        shouldThrow<ValidationException> { tracking.recordLocationUpdate(agent, shipment.id, 0.0, -200.0, null) }
    }

    "authenticated history returns the shipment plus every recorded location, oldest first" {
        val shipmentRepo = InMemoryShipmentRepository()
        val shipmentService = ShipmentService(shipmentRepo, InMemoryWarehouseRepository())
        val locationRepo = InMemoryLocationUpdateRepository()
        val tracking = TrackingService(shipmentService, locationRepo)
        val customer = principal("cust-1")
        val shipment = shipmentService.createShipment(customer, sampleRequest())
        shipmentRepo.insert(shipment.copy(assignedDeliveryAgentId = "agent-1"))
        val agent = principal("agent-1", Role.DELIVERY_AGENT)

        tracking.recordLocationUpdate(agent, shipment.id, 1.0, 1.0, null)
        tracking.recordLocationUpdate(agent, shipment.id, 2.0, 2.0, null)

        val (found, history) = tracking.authenticatedHistory(customer, shipment.id)
        found.id shouldBe shipment.id
        history shouldHaveSize 2
        history.first().latitude shouldBe 1.0
    }

    "authenticated history is denied to a customer who does not own the shipment" {
        val shipmentRepo = InMemoryShipmentRepository()
        val shipmentService = ShipmentService(shipmentRepo, InMemoryWarehouseRepository())
        val tracking = TrackingService(shipmentService, InMemoryLocationUpdateRepository())
        val owner = principal("cust-1")
        val shipment = shipmentService.createShipment(owner, sampleRequest())

        val stranger = principal("cust-2")
        shouldThrow<ForbiddenException> { tracking.authenticatedHistory(stranger, shipment.id) }
    }

    "location history returns the latest point via findLatestForShipment after multiple updates" {
        val shipmentRepo = InMemoryShipmentRepository()
        val shipmentService = ShipmentService(shipmentRepo, InMemoryWarehouseRepository())
        val locationRepo = InMemoryLocationUpdateRepository()
        val tracking = TrackingService(shipmentService, locationRepo)
        val customer = principal("cust-1")
        val shipment = shipmentService.createShipment(customer, sampleRequest())
        shipmentRepo.insert(shipment.copy(assignedDeliveryAgentId = "agent-1"))
        val agent = principal("agent-1", Role.DELIVERY_AGENT)

        tracking.recordLocationUpdate(agent, shipment.id, 1.0, 1.0, null)
        Thread.sleep(2) // ensure a strictly later recordedAtEpochMillis
        tracking.recordLocationUpdate(agent, shipment.id, 9.0, 9.0, "latest")

        val (_, latest) = tracking.publicLookup(shipment.trackingNumber)
        latest.shouldNotBeNull()
        latest.latitude shouldBe 9.0
    }
})
