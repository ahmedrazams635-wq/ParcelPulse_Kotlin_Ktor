package com.parcelpulse.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.bson.types.ObjectId

@Serializable
enum class DeliveryOutcome {
    PICKUP,
    DELIVERED,
    FAILED,
}

/**
 * The `delivery_attempts` collection — one row per pickup, successful delivery, or
 * failed delivery attempt. Kept distinct from [Shipment.statusHistory] (which only
 * records the status itself) because an attempt carries delivery-specific detail
 * (recipient confirmation, failure reason) that doesn't belong on every status
 * change, and because an agent's statistics are a direct count over this
 * collection.
 */
@Serializable
data class DeliveryAttempt(
    @SerialName("_id") val id: String = ObjectId().toHexString(),
    val shipmentId: String,
    val deliveryAgentId: String,
    val outcome: DeliveryOutcome,
    val failureReason: String? = null,
    val recipientName: String? = null,
    val recipientSignature: String? = null,
    val notes: String? = null,
    val attemptedAtEpochMillis: Long,
)
