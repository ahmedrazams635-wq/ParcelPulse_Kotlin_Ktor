package com.parcelpulse.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.bson.types.ObjectId

/**
 * The `location_updates` collection — a GPS breadcrumb trail submitted by the delivery
 * agent currently assigned to a shipment. Kept separate from [Shipment.statusHistory]
 * (which only records status transitions, not raw coordinates) so a live tracking map
 * can query "where has this shipment been" without touching the shipment document at all.
 *
 * Only the agent assigned to the shipment at submission time may write here (enforced in
 * [com.parcelpulse.service.TrackingService.recordLocationUpdate]) — a shipment's assigned
 * agent can change over time, so this is checked at write time, not derived later.
 */
@Serializable
data class LocationUpdate(
    @SerialName("_id") val id: String = ObjectId().toHexString(),
    val shipmentId: String,
    val deliveryAgentId: String,
    val latitude: Double,
    val longitude: Double,
    val notes: String? = null,
    val recordedAtEpochMillis: Long,
)
