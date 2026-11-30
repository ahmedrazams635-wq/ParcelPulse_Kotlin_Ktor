package com.parcelpulse.service

import com.parcelpulse.common.ForbiddenException
import com.parcelpulse.common.NotFoundException
import com.parcelpulse.common.ValidationException
import com.parcelpulse.domain.model.LocationUpdate
import com.parcelpulse.domain.model.Shipment
import com.parcelpulse.repository.LocationUpdateRepository
import com.parcelpulse.security.UserPrincipal

/**
 * Phase 7 — real-time shipment tracking. Deliberately does **not** introduce a second status
 * system: every status/timestamp/actor fact this exposes comes straight from
 * [Shipment.statusHistory], which is already the single source of truth maintained by
 * [ShipmentService] against [com.parcelpulse.domain.model.ShipmentStatus.ALLOWED_TRANSITIONS].
 * The only genuinely new state this service owns is [LocationUpdate] — raw GPS breadcrumbs,
 * which never existed before Phase 7 and have no status implications of their own.
 */
class TrackingService(
    private val shipmentService: ShipmentService,
    private val locationUpdateRepository: LocationUpdateRepository,
) {

    /**
     * The public, unauthenticated lookup. Returns only what a stranger holding a tracking number
     * should be able to see: current status, the status history with no actor/warehouse/internal
     * note attached, and the most recent location point if one exists. Never includes customer
     * contact details, the customer's or recipient's address, delivery-agent identity, or
     * operational notes — see [com.parcelpulse.api.dto.PublicTrackingResponse].
     */
    suspend fun publicLookup(trackingNumber: String): Pair<Shipment, LocationUpdate?> {
        val shipment = shipmentService.findByTrackingNumberPublic(trackingNumber)
            ?: throw NotFoundException("No shipment found for this tracking number")
        val latestLocation = locationUpdateRepository.findLatestForShipment(shipment.id)
        return shipment to latestLocation
    }

    /** Full detail, subject to the same role-based view rules as every other shipment read. */
    suspend fun authenticatedHistory(principal: UserPrincipal, shipmentId: String): Pair<Shipment, List<LocationUpdate>> {
        val shipment = shipmentService.getByIdAuthorized(principal, shipmentId)
        return shipment to locationUpdateRepository.findByShipmentId(shipmentId)
    }

    /**
     * Only the delivery agent *currently* assigned to the shipment may submit a location — not
     * any agent, not a former agent from before a reassignment, since
     * [Shipment.assignedDeliveryAgentId] always reflects who holds the shipment right now.
     */
    suspend fun recordLocationUpdate(
        principal: UserPrincipal,
        shipmentId: String,
        latitude: Double,
        longitude: Double,
        notes: String?,
    ): LocationUpdate {
        val shipment = shipmentService.getByIdOrThrow(shipmentId)
        if (shipment.assignedDeliveryAgentId != principal.userId) {
            throw ForbiddenException("You are not the delivery agent assigned to this shipment")
        }
        if (latitude < -90.0 || latitude > 90.0) throw ValidationException("latitude must be between -90 and 90")
        if (longitude < -180.0 || longitude > 180.0) throw ValidationException("longitude must be between -180 and 180")

        return locationUpdateRepository.insert(
            LocationUpdate(
                shipmentId = shipmentId,
                deliveryAgentId = principal.userId,
                latitude = latitude,
                longitude = longitude,
                notes = notes,
                recordedAtEpochMillis = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun locationHistory(principal: UserPrincipal, shipmentId: String): List<LocationUpdate> {
        val shipment = shipmentService.getByIdOrThrow(shipmentId)
        shipmentService.assertCanView(principal, shipment)
        return locationUpdateRepository.findByShipmentId(shipmentId)
    }
}
