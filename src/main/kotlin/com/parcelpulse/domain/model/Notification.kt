package com.parcelpulse.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.bson.types.ObjectId

@Serializable
enum class NotificationType {
    SHIPMENT_CREATED,
    SHIPMENT_PICKED_UP,
    SHIPMENT_IN_TRANSIT,
    SHIPMENT_OUT_FOR_DELIVERY,
    SHIPMENT_DELIVERED,
    SHIPMENT_DELIVERY_FAILED,
    SHIPMENT_REASSIGNED,
}

/**
 * The `notifications` collection — persisted in-app notifications, fanned out from Kafka
 * shipment events by [com.parcelpulse.service.NotificationService]/[com.parcelpulse.kafka.ShipmentEventConsumer].
 *
 * [dedupeKey] is the source event id (the originating [com.parcelpulse.domain.model.OutboxEvent.id]).
 * It carries a unique index (see [com.parcelpulse.database.ensureIndexes]) so a redelivered Kafka
 * message — at-least-once delivery means this *will* happen — produces a duplicate-key error on
 * the second insert attempt rather than a second notification; callers treat that as "already
 * created" and move on, not as a failure.
 */
@Serializable
data class Notification(
    @SerialName("_id") val id: String = ObjectId().toHexString(),
    val recipientUserId: String,
    val type: NotificationType,
    val title: String,
    val message: String,
    val shipmentId: String? = null,
    val read: Boolean = false,
    val dedupeKey: String,
    val createdAtEpochMillis: Long,
)
