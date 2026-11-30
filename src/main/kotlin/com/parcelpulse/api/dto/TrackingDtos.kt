package com.parcelpulse.api.dto

import com.parcelpulse.domain.model.LocationUpdate
import com.parcelpulse.domain.model.Shipment
import com.parcelpulse.domain.model.ShipmentPriority
import com.parcelpulse.domain.model.ShipmentStatus
import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
data class PublicStatusEvent(val status: ShipmentStatus, val at: String)

/**
 * Deliberately a much narrower shape than [ShipmentResponse] — this is what an unauthenticated
 * caller holding only a tracking number receives. See [TrackingService.publicLookup] for the
 * full list of what is withheld (customer/recipient contact details and addresses, the assigned
 * agent's identity, internal operational notes, audit/actor information).
 */
@Serializable
data class PublicTrackingResponse(
    val trackingNumber: String,
    val status: ShipmentStatus,
    val priority: ShipmentPriority,
    val statusHistory: List<PublicStatusEvent>,
    val currentLocation: PublicLocationResponse? = null,
    val updatedAt: String,
)

@Serializable
data class PublicLocationResponse(val latitude: Double, val longitude: Double, val at: String)

fun Shipment.toPublicResponse(latestLocation: LocationUpdate?): PublicTrackingResponse = PublicTrackingResponse(
    trackingNumber = trackingNumber,
    status = status,
    priority = priority,
    statusHistory = statusHistory.map { PublicStatusEvent(it.status, Instant.ofEpochMilli(it.atEpochMillis).toString()) },
    currentLocation = latestLocation?.let {
        PublicLocationResponse(it.latitude, it.longitude, Instant.ofEpochMilli(it.recordedAtEpochMillis).toString())
    },
    updatedAt = Instant.ofEpochMilli(updatedAtEpochMillis).toString(),
)

@Serializable
data class TrackingHistoryResponse(
    val shipment: ShipmentResponse,
    val locationHistory: List<LocationUpdateResponse>,
)

@Serializable
data class RecordLocationUpdateRequest(
    val latitude: Double,
    val longitude: Double,
    val notes: String? = null,
)

@Serializable
data class LocationUpdateResponse(
    val id: String,
    val shipmentId: String,
    val deliveryAgentId: String,
    val latitude: Double,
    val longitude: Double,
    val notes: String?,
    val recordedAt: String,
)

fun LocationUpdate.toResponse(): LocationUpdateResponse = LocationUpdateResponse(
    id = id,
    shipmentId = shipmentId,
    deliveryAgentId = deliveryAgentId,
    latitude = latitude,
    longitude = longitude,
    notes = notes,
    recordedAt = Instant.ofEpochMilli(recordedAtEpochMillis).toString(),
)
