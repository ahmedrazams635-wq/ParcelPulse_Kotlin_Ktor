package com.parcelpulse.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.bson.types.ObjectId

/**
 * The event types this project emits for a shipment. Deliberately a closed set matching the
 * Phase 8 brief exactly (`ShipmentCreated`, `ShipmentPickedUp`, `ShipmentStatusChanged`,
 * `ShipmentAssigned`, `ShipmentDelivered`, `ShipmentDeliveryFailed`) — anything that changes a
 * shipment's status through the generic path (`ShipmentService.transitionStatus`, warehouse
 * arrival/departure, cancellation) is reported as [STATUS_CHANGED]; the four operations with
 * their own named event get their own, more specific, type instead.
 */
@Serializable
enum class ShipmentEventType {
    CREATED,
    PICKED_UP,
    STATUS_CHANGED,
    ASSIGNED,
    DELIVERED,
    DELIVERY_FAILED,
}

/**
 * The `outbox_events` collection — the transactional-outbox half of the event-publishing
 * strategy described in PROJECT_STATUS.md. MongoDB and Kafka do not share a transaction, so
 * instead of publishing to Kafka directly from inside a service method (which could succeed in
 * Mongo and then fail to reach Kafka, or the reverse), every event is first written here, in the
 * same logical step as — immediately after — the shipment's own versioned update succeeds. A
 * separate [com.parcelpulse.kafka.OutboxPublisherWorker] polls this collection and republishes
 * anything not yet marked [publishedAtEpochMillis], so a crash between the shipment write and the
 * Kafka publish only delays the event; it never loses it. This is at-least-once delivery, not
 * exactly-once — [com.parcelpulse.kafka.ShipmentEventConsumer] is written to be idempotent
 * (see [ProcessedKafkaEvent]) specifically to absorb the resulting duplicates.
 */
@Serializable
data class OutboxEvent(
    @SerialName("_id") val id: String = ObjectId().toHexString(),
    val eventType: ShipmentEventType,
    val shipmentId: String,
    val trackingNumber: String,
    val customerId: String,
    val assignedDeliveryAgentId: String? = null,
    val status: ShipmentStatus,
    val previousStatus: ShipmentStatus? = null,
    val note: String? = null,
    val actorUserId: String? = null,
    /** The exact JSON body published as the Kafka record value — built once, at insert time. */
    val payloadJson: String,
    val createdAtEpochMillis: Long,
    val publishedAtEpochMillis: Long? = null,
    val publishAttempts: Int = 0,
)

/**
 * The `processed_kafka_events` collection — the consumer-side half of idempotent processing.
 * [id] is set to the source [OutboxEvent.id]/[ShipmentEventPayload.eventId], never app-generated,
 * so a second insert attempt for the same event collides on the unique `_id` and is rejected by
 * MongoDB itself; the consumer treats that collision as "already handled this one", not an error.
 */
@Serializable
data class ProcessedKafkaEvent(
    @SerialName("_id") val id: String,
    val processedAtEpochMillis: Long,
)
