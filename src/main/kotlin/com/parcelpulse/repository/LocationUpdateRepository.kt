package com.parcelpulse.repository

import com.parcelpulse.domain.model.LocationUpdate

interface LocationUpdateRepository {
    suspend fun insert(update: LocationUpdate): LocationUpdate

    /** Full breadcrumb trail for a shipment, oldest first. */
    suspend fun findByShipmentId(shipmentId: String): List<LocationUpdate>

    /** The single most recent update for a shipment, if any — used for the public tracking view. */
    suspend fun findLatestForShipment(shipmentId: String): LocationUpdate?
}
