package com.parcelpulse.domain.model

import kotlinx.serialization.Serializable

/**
 * The full shipment lifecycle. [ALLOWED_TRANSITIONS] is the single source of truth
 * for which moves are legal — [com.parcelpulse.service.ShipmentService] consults it
 * before ever writing a new status, so an invalid transition is rejected the same
 * way everywhere it could be attempted (route, service, or a future caller).
 */
@Serializable
enum class ShipmentStatus {
    CREATED,
    PENDING_PICKUP,
    PICKED_UP,
    IN_TRANSIT,
    AT_WAREHOUSE,
    OUT_FOR_DELIVERY,
    DELIVERED,
    DELIVERY_FAILED,
    RETURNED,
    CANCELLED;

    val isTerminal: Boolean
        get() = ALLOWED_TRANSITIONS[this]?.isEmpty() ?: true

    companion object {
        /** Legal next statuses from each status. A status mapped to an empty set is terminal. */
        val ALLOWED_TRANSITIONS: Map<ShipmentStatus, Set<ShipmentStatus>> = mapOf(
            CREATED to setOf(PENDING_PICKUP, CANCELLED),
            PENDING_PICKUP to setOf(PICKED_UP, CANCELLED),
            PICKED_UP to setOf(IN_TRANSIT, AT_WAREHOUSE, CANCELLED),
            IN_TRANSIT to setOf(AT_WAREHOUSE, OUT_FOR_DELIVERY, CANCELLED),
            AT_WAREHOUSE to setOf(IN_TRANSIT, OUT_FOR_DELIVERY, CANCELLED),
            OUT_FOR_DELIVERY to setOf(DELIVERED, DELIVERY_FAILED),
            DELIVERY_FAILED to setOf(OUT_FOR_DELIVERY, RETURNED, CANCELLED),
            DELIVERED to emptySet(),
            RETURNED to emptySet(),
            CANCELLED to emptySet(),
        )

        fun isAllowedTransition(from: ShipmentStatus, to: ShipmentStatus): Boolean =
            to in (ALLOWED_TRANSITIONS[from] ?: emptySet())
    }
}
