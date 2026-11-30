package com.parcelpulse.repository

import com.parcelpulse.domain.model.Shipment
import com.parcelpulse.domain.model.ShipmentPriority
import com.parcelpulse.domain.model.ShipmentStatus

data class ShipmentSearchResult(
    val shipments: List<Shipment>,
    val totalCount: Long,
)

/** @param query case-insensitive partial match against tracking number or package description */
data class ShipmentSearchFilter(
    val customerId: String? = null,
    val warehouseId: String? = null,
    val deliveryAgentId: String? = null,
    val status: ShipmentStatus? = null,
    val priority: ShipmentPriority? = null,
    val query: String? = null,
    val createdFromEpochMillis: Long? = null,
    val createdToEpochMillis: Long? = null,
)

interface ShipmentRepository {
    suspend fun insert(shipment: Shipment): Shipment
    suspend fun findById(id: String): Shipment?
    suspend fun findByTrackingNumber(trackingNumber: String): Shipment?
    suspend fun existsByTrackingNumber(trackingNumber: String): Boolean

    /**
     * Atomically replaces the document, but only if it is still at [expectedVersion]
     * (optimistic concurrency — see [Shipment.version]). Returns the saved shipment
     * (version incremented) on success, or null if the document had already moved on,
     * which the caller treats as a conflict to report rather than a silent overwrite.
     */
    suspend fun replaceWithVersionCheck(updated: Shipment, expectedVersion: Long): Shipment?

    suspend fun search(filter: ShipmentSearchFilter, page: Int, pageSize: Int): ShipmentSearchResult
}
