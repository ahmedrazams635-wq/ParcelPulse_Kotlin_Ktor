package com.parcelpulse.kafka

import com.parcelpulse.domain.model.Shipment
import com.parcelpulse.domain.model.ShipmentEventType
import com.parcelpulse.domain.model.ShipmentStatus
import kotlinx.serialization.Serializable

/**
 * The Kafka record value. [eventId] doubles as the idempotency key for both the Kafka message
 * key (so all events for one shipment land on the same partition and are read in order) and the
 * consumer-side dedupe check (see [com.parcelpulse.domain.model.ProcessedKafkaEvent]).
 */
@Serializable
data class ShipmentEventPayload(
    val eventId: String,
    val eventType: ShipmentEventType,
    val shipmentId: String,
    val trackingNumber: String,
    val customerId: String,
    val assignedDeliveryAgentId: String? = null,
    val status: ShipmentStatus,
    val previousStatus: ShipmentStatus? = null,
    val note: String? = null,
    val actorUserId: String? = null,
    val atEpochMillis: Long,
)

fun buildShipmentEventPayload(
    eventId: String,
    eventType: ShipmentEventType,
    shipment: Shipment,
    previousStatus: ShipmentStatus? = null,
    note: String? = null,
    actorUserId: String? = null,
): ShipmentEventPayload = ShipmentEventPayload(
    eventId = eventId,
    eventType = eventType,
    shipmentId = shipment.id,
    trackingNumber = shipment.trackingNumber,
    customerId = shipment.customerId,
    assignedDeliveryAgentId = shipment.assignedDeliveryAgentId,
    status = shipment.status,
    previousStatus = previousStatus,
    note = note,
    actorUserId = actorUserId,
    atEpochMillis = System.currentTimeMillis(),
)
