package com.parcelpulse.api.dto

import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.domain.model.Warehouse
import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
data class CreateWarehouseRequest(
    val name: String,
    val code: String,
    val address: String,
)

@Serializable
data class UpdateWarehouseRequest(
    val name: String? = null,
    val address: String? = null,
)

@Serializable
data class AssignWarehouseManagersRequest(
    val managerIds: Set<String>,
)

@Serializable
data class WarehouseResponse(
    val id: String,
    val name: String,
    val code: String,
    val address: String,
    val isActive: Boolean,
    val managerIds: Set<String>,
    val createdAt: String,
    val updatedAt: String,
)

fun Warehouse.toResponse(): WarehouseResponse = WarehouseResponse(
    id = id,
    name = name,
    code = code,
    address = address,
    isActive = isActive,
    managerIds = managerIds,
    createdAt = Instant.ofEpochMilli(createdAtEpochMillis).toString(),
    updatedAt = Instant.ofEpochMilli(updatedAtEpochMillis).toString(),
)

@Serializable
data class WarehouseArrivalRequest(
    val expectedVersion: Long,
    val notes: String? = null,
)

/** [targetStatus] must be IN_TRANSIT or OUT_FOR_DELIVERY — validated in [com.parcelpulse.plugins.configureRequestValidation]. */
@Serializable
data class WarehouseDepartureRequest(
    val targetStatus: ShipmentStatus,
    val expectedVersion: Long,
    val notes: String? = null,
)

@Serializable
data class WarehouseStatsResponse(
    val warehouseId: String,
    val currentShipmentCount: Long,
    val totalArrivals: Long,
    val totalDepartures: Long,
)
