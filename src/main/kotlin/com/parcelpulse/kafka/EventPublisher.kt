package com.parcelpulse.kafka

import com.parcelpulse.domain.model.OutboxEvent
import com.parcelpulse.domain.model.Shipment
import com.parcelpulse.domain.model.ShipmentEventType
import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.repository.OutboxEventRepository
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory

/**
 * What a service calls after a shipment mutation succeeds. Never talks to Kafka directly — see
 * [OutboxEvent] for why — it only ever writes to the outbox collection, which is cheap, local to
 * the same Mongo the shipment itself lives in, and cannot itself fail the request if Kafka is
 * down (contrast with [com.parcelpulse.kafka.KafkaProducerService], which can).
 */
interface EventPublisher {
    suspend fun publish(
        eventType: ShipmentEventType,
        shipment: Shipment,
        previousStatus: ShipmentStatus? = null,
        note: String? = null,
        actorUserId: String? = null,
    )
}

/** Default for every service constructor and every existing test — keeps Phases 1-6 compiling with zero Kafka/outbox setup. */
object NoopEventPublisher : EventPublisher {
    override suspend fun publish(
        eventType: ShipmentEventType,
        shipment: Shipment,
        previousStatus: ShipmentStatus?,
        note: String?,
        actorUserId: String?,
    ) {
        // Intentionally does nothing — see class doc.
    }
}

class OutboxEventPublisher(private val outboxEventRepository: OutboxEventRepository) : EventPublisher {

    private val logger = LoggerFactory.getLogger(OutboxEventPublisher::class.java)
    private val json = Json { encodeDefaults = true }

    override suspend fun publish(
        eventType: ShipmentEventType,
        shipment: Shipment,
        previousStatus: ShipmentStatus?,
        note: String?,
        actorUserId: String?,
    ) {
        val now = System.currentTimeMillis()
        // The eventId IS the outbox document's own _id, generated up front so it can be embedded
        // in the payload itself (and therefore in the Kafka message) before the row is inserted.
        val eventId = org.bson.types.ObjectId().toHexString()
        val payload = buildShipmentEventPayload(eventId, eventType, shipment, previousStatus, note, actorUserId)

        try {
            outboxEventRepository.insert(
                OutboxEvent(
                    id = eventId,
                    eventType = eventType,
                    shipmentId = shipment.id,
                    trackingNumber = shipment.trackingNumber,
                    customerId = shipment.customerId,
                    assignedDeliveryAgentId = shipment.assignedDeliveryAgentId,
                    status = shipment.status,
                    previousStatus = previousStatus,
                    note = note,
                    actorUserId = actorUserId,
                    payloadJson = json.encodeToString(ShipmentEventPayload.serializer(), payload),
                    createdAtEpochMillis = now,
                ),
            )
        } catch (e: Exception) {
            // The outbox write is secondary to the shipment update that already succeeded (same
            // reasoning as the warehouse/delivery audit-log inserts — see PROJECT_STATUS.md
            // "Concurrency approach"). Losing one outbox row means one missed notification/analytics
            // event, not a corrupted shipment, so this is logged and swallowed rather than thrown.
            logger.error("Failed to write outbox event for shipment {}: {}", shipment.id, e.message, e)
        }
    }
}
