package com.parcelpulse.domain.model

import kotlinx.serialization.Serializable

/**
 * One entry in [Shipment.statusHistory]. Appended (never mutated or removed) every
 * time the status changes, so the full lifecycle of a shipment can be reconstructed
 * from the document alone.
 */
@Serializable
data class ShipmentStatusEvent(
    val status: ShipmentStatus,
    val note: String? = null,
    val actorUserId: String? = null,
    val warehouseId: String? = null,
    val atEpochMillis: Long,
)
