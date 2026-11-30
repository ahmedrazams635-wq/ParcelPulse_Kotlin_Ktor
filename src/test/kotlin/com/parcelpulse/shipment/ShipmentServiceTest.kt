package com.parcelpulse.shipment

import com.parcelpulse.api.dto.CreateShipmentRequest
import com.parcelpulse.common.ConflictException
import com.parcelpulse.common.ForbiddenException
import com.parcelpulse.common.ValidationException
import com.parcelpulse.domain.model.ContactInfo
import com.parcelpulse.domain.model.PackageDimensions
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.security.UserPrincipal
import com.parcelpulse.service.ShipmentService
import com.parcelpulse.testutil.InMemoryShipmentRepository
import com.parcelpulse.testutil.InMemoryWarehouseRepository
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe

private fun principal(userId: String = "user-1", role: Role = Role.CUSTOMER) =
    UserPrincipal(userId = userId, email = "$userId@example.com", role = role)

private fun sampleRequest(customerId: String? = null) = CreateShipmentRequest(
    customerId = customerId,
    sender = ContactInfo(name = "Alice", phoneNumber = "+1-555-0100", address = "1 Sender St"),
    recipient = ContactInfo(name = "Bob", phoneNumber = "+1-555-0200", address = "2 Recipient Ave"),
    pickupAddress = "1 Sender St",
    destinationAddress = "2 Recipient Ave",
    packageDescription = "A box of widgets",
    weightKg = 2.5,
    dimensions = PackageDimensions(lengthCm = 10.0, widthCm = 10.0, heightCm = 10.0),
)

class ShipmentServiceTest : StringSpec({

    "creating a shipment generates a unique tracking number and starts in CREATED" {
        val service = ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository())
        val customer = principal("cust-1")

        val shipment = service.createShipment(customer, sampleRequest())

        shipment.trackingNumber.startsWith("PP-").shouldBeTrue()
        shipment.status shouldBe ShipmentStatus.CREATED
        shipment.statusHistory.size shouldBe 1
        shipment.customerId shouldBe "cust-1"
    }

    "an administrator can create a shipment on a customer's behalf, but must supply customerId" {
        val service = ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository())
        val admin = principal("admin-1", Role.ADMINISTRATOR)

        val shipment = service.createShipment(admin, sampleRequest(customerId = "cust-2"))
        shipment.customerId shouldBe "cust-2"

        shouldThrow<ValidationException> { service.createShipment(admin, sampleRequest(customerId = null)) }
    }

    "a delivery agent cannot create a shipment" {
        val service = ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository())
        shouldThrow<ForbiddenException> { service.createShipment(principal(role = Role.DELIVERY_AGENT), sampleRequest()) }
    }

    "a negative or zero weight is rejected" {
        val service = ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository())
        val request = sampleRequest().copy(weightKg = 0.0)
        shouldThrow<ValidationException> { service.createShipment(principal(), request) }
    }

    "a customer cannot view another customer's shipment" {
        val service = ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository())
        val shipment = service.createShipment(principal("cust-a"), sampleRequest())

        shouldThrow<ForbiddenException> { service.getByIdAuthorized(principal("cust-b"), shipment.id) }
        service.getByIdAuthorized(principal("cust-a"), shipment.id).id shouldBe shipment.id
    }

    "an administrator can view any shipment" {
        val service = ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository())
        val shipment = service.createShipment(principal("cust-a"), sampleRequest())
        service.getByIdAuthorized(principal("admin-x", Role.ADMINISTRATOR), shipment.id).id shouldBe shipment.id
    }

    "a valid transition succeeds and appends to the status history" {
        val service = ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository())
        val admin = principal("admin-1", Role.ADMINISTRATOR)
        val shipment = service.createShipment(principal("cust-1"), sampleRequest())

        val updated = service.transitionStatus(admin, shipment.id, ShipmentStatus.PENDING_PICKUP, "ready", shipment.version)

        updated.status shouldBe ShipmentStatus.PENDING_PICKUP
        updated.statusHistory.size shouldBe 2
        updated.version shouldBe shipment.version + 1
    }

    "an invalid transition is rejected" {
        val service = ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository())
        val admin = principal("admin-1", Role.ADMINISTRATOR)
        val shipment = service.createShipment(principal("cust-1"), sampleRequest())

        shouldThrow<ValidationException> {
            service.transitionStatus(admin, shipment.id, ShipmentStatus.DELIVERED, null, shipment.version)
        }
    }

    "a customer cannot transition a shipment's status" {
        val service = ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository())
        val customer = principal("cust-1")
        val shipment = service.createShipment(customer, sampleRequest())

        shouldThrow<ForbiddenException> {
            service.transitionStatus(customer, shipment.id, ShipmentStatus.PENDING_PICKUP, null, shipment.version)
        }
    }

    "a stale expectedVersion is reported as a conflict rather than silently overwritten" {
        val service = ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository())
        val admin = principal("admin-1", Role.ADMINISTRATOR)
        val shipment = service.createShipment(principal("cust-1"), sampleRequest())

        service.transitionStatus(admin, shipment.id, ShipmentStatus.PENDING_PICKUP, null, shipment.version)

        // Retrying with the now-stale version simulates a second, concurrent caller.
        shouldThrow<ConflictException> {
            service.transitionStatus(admin, shipment.id, ShipmentStatus.PICKED_UP, null, shipment.version)
        }
    }

    "a customer can cancel their own shipment while it has not yet been picked up" {
        val service = ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository())
        val customer = principal("cust-1")
        val shipment = service.createShipment(customer, sampleRequest())

        val cancelled = service.cancelShipment(customer, shipment.id, "changed my mind", shipment.version)
        cancelled.status shouldBe ShipmentStatus.CANCELLED
    }

    "a customer cannot cancel a shipment that has already been picked up" {
        val service = ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository())
        val admin = principal("admin-1", Role.ADMINISTRATOR)
        val customer = principal("cust-1")
        var shipment = service.createShipment(customer, sampleRequest())
        shipment = service.transitionStatus(admin, shipment.id, ShipmentStatus.PENDING_PICKUP, null, shipment.version)

        shouldThrow<ForbiddenException> { service.cancelShipment(customer, shipment.id, "too late", shipment.version) }
    }

    "search for a customer only returns their own shipments" {
        val service = ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository())
        service.createShipment(principal("cust-1"), sampleRequest())
        service.createShipment(principal("cust-2"), sampleRequest())

        val result = service.listForPrincipal(principal("cust-1"), null, null, null, 1, 10)
        result.totalCount shouldBe 1
        result.shipments.single().customerId shouldBe "cust-1"
    }

    "a warehouse manager is directed to the per-warehouse inventory endpoint instead" {
        val service = ShipmentService(InMemoryShipmentRepository(), InMemoryWarehouseRepository())
        shouldThrow<ForbiddenException> {
            service.listForPrincipal(principal(role = Role.WAREHOUSE_MANAGER), null, null, null, 1, 10)
        }
    }
})
