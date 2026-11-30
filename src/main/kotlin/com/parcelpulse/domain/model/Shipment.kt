package com.parcelpulse.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.bson.types.ObjectId

/**
 * The `shipments` collection. Its own collection rather than embedded anywhere —
 * shipments are queried on their own, from several different angles (by customer,
 * by warehouse, by delivery agent), which is exactly the case for a reference
 * rather than an embedded document (see IMPLEMENTATION_PLAN.md).
 *
 * [trackingNumber] is the stable, human-shareable identifier (see
 * [com.parcelpulse.security.TrackingNumberGenerator]) — distinct from [id], which
 * is an internal, app-generated hex string exactly like [User.id].
 *
 * [version] backs optimistic concurrency control: every mutation goes through
 * [com.parcelpulse.repository.ShipmentRepository.replaceWithVersionCheck], which
 * does an atomic `replaceOne` filtered on both `_id` and the caller's expected
 * `version`. Two concurrent updates can't both succeed — the second one's filter
 * no longer matches once the first has incremented the version, and the repository
 * reports that as a failed update rather than silently overwriting the first.
 */
@Serializable
data class Shipment(
    @SerialName("_id") val id: String = ObjectId().toHexString(),
    val trackingNumber: String,
    val customerId: String,
    val sender: ContactInfo,
    val recipient: ContactInfo,
    val pickupAddress: String,
    val destinationAddress: String,
    val packageDescription: String,
    val weightKg: Double,
    val dimensions: PackageDimensions,
    val priority: ShipmentPriority = ShipmentPriority.STANDARD,
    val status: ShipmentStatus = ShipmentStatus.CREATED,
    val currentWarehouseId: String? = null,
    val assignedDeliveryAgentId: String? = null,
    val statusHistory: List<ShipmentStatusEvent> = emptyList(),
    val version: Long = 0,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
)
