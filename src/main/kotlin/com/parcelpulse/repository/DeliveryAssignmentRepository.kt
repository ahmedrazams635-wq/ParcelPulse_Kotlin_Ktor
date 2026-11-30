package com.parcelpulse.repository

import com.parcelpulse.domain.model.DeliveryAssignment

interface DeliveryAssignmentRepository {
    suspend fun insert(assignment: DeliveryAssignment): DeliveryAssignment
    suspend fun findActiveByShipmentId(shipmentId: String): DeliveryAssignment?

    /** Full assignment/reassignment history for one shipment, oldest first. */
    suspend fun findByShipmentId(shipmentId: String): List<DeliveryAssignment>

    suspend fun findByAgentId(agentId: String, activeOnly: Boolean, page: Int, pageSize: Int): List<DeliveryAssignment>
    suspend fun deactivate(id: String, unassignedAtEpochMillis: Long): Boolean
    suspend fun countActiveByAgentId(agentId: String): Long
}
