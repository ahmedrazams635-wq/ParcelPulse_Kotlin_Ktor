package com.parcelpulse.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.bson.types.ObjectId

/**
 * The `delivery_assignments` collection — an append-only history of which delivery
 * agent was assigned to which shipment. [Shipment.assignedDeliveryAgentId] always
 * holds the *current* agent (or null); this collection is what makes reassignment
 * auditable: assigning a new agent marks the previous active row inactive rather
 * than overwriting it.
 */
@Serializable
data class DeliveryAssignment(
    @SerialName("_id") val id: String = ObjectId().toHexString(),
    val shipmentId: String,
    val deliveryAgentId: String,
    val assignedByUserId: String,
    val active: Boolean = true,
    val assignedAtEpochMillis: Long,
    val unassignedAtEpochMillis: Long? = null,
)
