package com.parcelpulse.api.dto

import com.parcelpulse.domain.model.ContactInfo
import com.parcelpulse.domain.model.PackageDimensions
import com.parcelpulse.domain.model.Shipment
import com.parcelpulse.domain.model.ShipmentPriority
import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.domain.model.ShipmentStatusEvent
import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
data class CreateShipmentRequest(
    /** Only honored when the caller is an ADMINISTRATOR creating a shipment on a customer's behalf. */
    val customerId: String? = null,
    val sender: ContactInfo,
    val recipient: ContactInfo,
    val pickupAddress: String,
    val destinationAddress: String,
    val packageDescription: String,
    val weightKg: Double,
    val dimensions: PackageDimensions,
    val priority: ShipmentPriority = ShipmentPriority.STANDARD,
)

@Serializable
data class UpdateShipmentStatusRequest(
    val status: ShipmentStatus,
    val note: String? = null,
    val expectedVersion: Long,
)

@Serializable
data class CancelShipmentRequest(
    val reason: String,
    val expectedVersion: Long,
)

@Serializable
data class ShipmentStatusEventResponse(
    val status: ShipmentStatus,
    val note: String?,
    val actorUserId: String?,
    val warehouseId: String?,
    val at: String,
)

private fun ShipmentStatusEvent.toResponse() = ShipmentStatusEventResponse(
    status = status,
    note = note,
    actorUserId = actorUserId,
    warehouseId = warehouseId,
    at = Instant.ofEpochMilli(atEpochMillis).toString(),
)

@Serializable
data class ShipmentResponse(
    val id: String,
    val trackingNumber: String,
    val customerId: String,
    val sender: ContactInfo,
    val recipient: ContactInfo,
    val pickupAddress: String,
    val destinationAddress: String,
    val packageDescription: String,
    val weightKg: Double,
    val dimensions: PackageDimensions,
    val priority: ShipmentPriority,
    val status: ShipmentStatus,
    val currentWarehouseId: String?,
    val assignedDeliveryAgentId: String?,
    val version: Long,
    val statusHistory: List<ShipmentStatusEventResponse>,
    val createdAt: String,
    val updatedAt: String,
)

fun Shipment.toResponse(): ShipmentResponse = ShipmentResponse(
    id = id,
    trackingNumber = trackingNumber,
    customerId = customerId,
    sender = sender,
    recipient = recipient,
    pickupAddress = pickupAddress,
    destinationAddress = destinationAddress,
    packageDescription = packageDescription,
    weightKg = weightKg,
    dimensions = dimensions,
    priority = priority,
    status = status,
    currentWarehouseId = currentWarehouseId,
    assignedDeliveryAgentId = assignedDeliveryAgentId,
    version = version,
    statusHistory = statusHistory.map { it.toResponse() },
    createdAt = Instant.ofEpochMilli(createdAtEpochMillis).toString(),
    updatedAt = Instant.ofEpochMilli(updatedAtEpochMillis).toString(),
)
