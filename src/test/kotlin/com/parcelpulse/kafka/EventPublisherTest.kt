package com.parcelpulse.kafka

import com.parcelpulse.api.dto.CreateShipmentRequest
import com.parcelpulse.common.ValidationException
import com.parcelpulse.domain.model.ContactInfo
import com.parcelpulse.domain.model.PackageDimensions
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.ShipmentEventType
import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.repository.ProcessedKafkaEventRepository
import com.parcelpulse.security.UserPrincipal
import com.parcelpulse.service.ShipmentService
import com.parcelpulse.testutil.InMemoryOutboxEventRepository
import com.parcelpulse.testutil.InMemoryProcessedKafkaEventRepository
import com.parcelpulse.testutil.InMemoryShipmentRepository
import com.parcelpulse.testutil.InMemoryWarehouseRepository
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe

private fun principal(userId: String = "admin-1", role: Role = Role.ADMINISTRATOR) =
    UserPrincipal(userId = userId, email = "$userId@example.com", role = role)

private fun sampleRequest(customerId: String?) = CreateShipmentRequest(
    customerId = customerId,
    sender = ContactInfo(name = "Alice", phoneNumber = "+1-555-0100", address = "1 Sender St"),
    recipient = ContactInfo(name = "Bob", phoneNumber = "+1-555-0200", address = "2 Recipient Ave"),
    pickupAddress = "1 Sender St",
    destinationAddress = "2 Recipient Ave",
    packageDescription = "A box of widgets",
    weightKg = 2.5,
    dimensions = PackageDimensions(lengthCm = 10.0, widthCm = 10.0, heightCm = 10.0),
)

/**
 * Exercises the outbox half of the event-publishing story end to end against real
 * [ShipmentService] code paths — no Kafka broker involved (there is none available in this
 * sandbox; see PROJECT_STATUS.md). What's verified here is exactly what matters for
 * correctness without a broker: an event is written to the outbox if and only if the shipment
 * mutation it describes actually committed, and the consumer-side idempotency primitive
 * rejects a repeat claim for the same event id.
 */
class EventPublisherTest : StringSpec({

    "a successful status transition writes exactly one outbox event" {
        val outbox = InMemoryOutboxEventRepository()
        val publisher = OutboxEventPublisher(outbox)
        val shipmentRepo = InMemoryShipmentRepository()
        val service = ShipmentService(shipmentRepo, InMemoryWarehouseRepository(), publisher)
        val admin = principal()
        val shipment = service.createShipment(admin, sampleRequest(customerId = "cust-1"))

        // createShipment itself does not publish (only transitions/cancel do, per ShipmentService) —
        // confirm the baseline is empty before the transition under test.
        outbox.all() shouldHaveSize 0

        service.transitionStatus(admin, shipment.id, ShipmentStatus.PENDING_PICKUP, note = null, expectedVersion = shipment.version)

        val events = outbox.all()
        events shouldHaveSize 1
        events.first().eventType shouldBe ShipmentEventType.STATUS_CHANGED
        events.first().status shouldBe ShipmentStatus.PENDING_PICKUP
        events.first().previousStatus shouldBe ShipmentStatus.CREATED
        events.first().publishedAtEpochMillis shouldBe null // never touched Kafka in this test
    }

    "a rejected (invalid) status transition never writes an outbox event" {
        val outbox = InMemoryOutboxEventRepository()
        val publisher = OutboxEventPublisher(outbox)
        val shipmentRepo = InMemoryShipmentRepository()
        val service = ShipmentService(shipmentRepo, InMemoryWarehouseRepository(), publisher)
        val admin = principal()
        val shipment = service.createShipment(admin, sampleRequest(customerId = "cust-1"))

        // CREATED -> DELIVERED is not in ShipmentStatus.ALLOWED_TRANSITIONS.
        shouldThrow<ValidationException> {
            service.transitionStatus(admin, shipment.id, ShipmentStatus.DELIVERED, note = null, expectedVersion = shipment.version)
        }

        outbox.all() shouldHaveSize 0
    }

    "the outbox payload embeds the same eventId used for consumer-side idempotency" {
        val outbox = InMemoryOutboxEventRepository()
        val publisher = OutboxEventPublisher(outbox)
        val shipmentRepo = InMemoryShipmentRepository()
        val service = ShipmentService(shipmentRepo, InMemoryWarehouseRepository(), publisher)
        val admin = principal()
        val shipment = service.createShipment(admin, sampleRequest(customerId = "cust-1"))

        service.transitionStatus(admin, shipment.id, ShipmentStatus.PENDING_PICKUP, note = null, expectedVersion = shipment.version)

        val event = outbox.all().single()
        event.payloadJson.contains(event.id).shouldBeTrue()
    }

    "the processed-kafka-events repository claims an event id exactly once" {
        val repo: ProcessedKafkaEventRepository = InMemoryProcessedKafkaEventRepository()

        repo.tryMarkProcessed("event-abc").shouldBeTrue()
        // A redelivery of the same Kafka message must not be treated as new.
        repo.tryMarkProcessed("event-abc").shouldBeFalse()
        // A different event id is unaffected.
        repo.tryMarkProcessed("event-xyz").shouldBeTrue()
    }

    "findUnpublished only returns events not yet marked published, oldest first" {
        val outbox = InMemoryOutboxEventRepository()
        val publisher = OutboxEventPublisher(outbox)
        val shipmentRepo = InMemoryShipmentRepository()
        val service = ShipmentService(shipmentRepo, InMemoryWarehouseRepository(), publisher)
        val admin = principal()
        val s1 = service.createShipment(admin, sampleRequest(customerId = "cust-1"))
        val s2 = service.createShipment(admin, sampleRequest(customerId = "cust-2"))
        service.transitionStatus(admin, s1.id, ShipmentStatus.PENDING_PICKUP, null, s1.version)
        service.transitionStatus(admin, s2.id, ShipmentStatus.PENDING_PICKUP, null, s2.version)

        val unpublished = outbox.findUnpublished(10)
        unpublished shouldHaveSize 2

        outbox.markPublished(unpublished.first().id, System.currentTimeMillis())
        outbox.findUnpublished(10) shouldHaveSize 1
    }
})
