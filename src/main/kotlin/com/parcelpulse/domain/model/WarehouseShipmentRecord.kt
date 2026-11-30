package com.parcelpulse.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.bson.types.ObjectId

@Serializable
enum class WarehouseEventType {
    ARRIVAL,
    DEPARTURE,
}

/**
 * The `warehouse_shipment_records` collection — an append-only audit log of every
 * time a shipment arrived at or departed a warehouse. Kept separate from
 * [Shipment.statusHistory] (which is warehouse-agnostic) specifically so a
 * warehouse's own incoming/outgoing log and statistics can be queried directly by
 * [warehouseId] without scanning every shipment.
 */
@Serializable
data class WarehouseShipmentRecord(
    @SerialName("_id") val id: String = ObjectId().toHexString(),
    val shipmentId: String,
    val warehouseId: String,
    val eventType: WarehouseEventType,
    val recordedByUserId: String,
    val notes: String? = null,
    val atEpochMillis: Long,
)
