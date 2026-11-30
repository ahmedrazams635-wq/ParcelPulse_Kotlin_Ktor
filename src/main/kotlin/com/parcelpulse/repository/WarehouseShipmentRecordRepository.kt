package com.parcelpulse.repository

import com.parcelpulse.domain.model.WarehouseEventType
import com.parcelpulse.domain.model.WarehouseShipmentRecord

interface WarehouseShipmentRecordRepository {
    suspend fun insert(record: WarehouseShipmentRecord): WarehouseShipmentRecord

    /** Full warehouse-visit history for one shipment, oldest first. */
    suspend fun findByShipmentId(shipmentId: String): List<WarehouseShipmentRecord>

    suspend fun findByWarehouseId(
        warehouseId: String,
        eventType: WarehouseEventType?,
        page: Int,
        pageSize: Int,
    ): List<WarehouseShipmentRecord>

    suspend fun countByWarehouseId(warehouseId: String, eventType: WarehouseEventType): Long
}
