package com.parcelpulse.repository

import com.parcelpulse.domain.model.DeliveryAttempt
import com.parcelpulse.domain.model.DeliveryOutcome

interface DeliveryAttemptRepository {
    suspend fun insert(attempt: DeliveryAttempt): DeliveryAttempt

    /** Full attempt history for one shipment, oldest first. */
    suspend fun findByShipmentId(shipmentId: String): List<DeliveryAttempt>

    suspend fun findByAgentId(agentId: String, page: Int, pageSize: Int): List<DeliveryAttempt>
    suspend fun countByAgentAndOutcome(agentId: String, outcome: DeliveryOutcome): Long

    /** Platform-wide, not scoped to one agent — used by the admin "failed deliveries" view and dashboard. */
    suspend fun countAllByOutcome(outcome: DeliveryOutcome): Long

    /** Platform-wide, newest first — used by the admin "failed deliveries" view. */
    suspend fun findAllByOutcome(outcome: DeliveryOutcome, page: Int, pageSize: Int): List<DeliveryAttempt>
}
