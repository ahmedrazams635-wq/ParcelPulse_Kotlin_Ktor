package com.parcelpulse.api.dto

import com.parcelpulse.domain.model.DeliveryAssignment
import com.parcelpulse.domain.model.DeliveryAttempt
import com.parcelpulse.domain.model.DeliveryOutcome
import com.parcelpulse.service.AgentStatistics
import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
data class AssignAgentRequest(
    val agentId: String,
)

@Serializable
data class RecordPickupRequest(
    val expectedVersion: Long,
    val notes: String? = null,
)

/** [outcome] must be DELIVERED or FAILED — PICKUP is recorded only via [RecordPickupRequest]. */
@Serializable
data class RecordDeliveryAttemptRequest(
    val outcome: DeliveryOutcome,
    val expectedVersion: Long,
    val failureReason: String? = null,
    val recipientName: String? = null,
    val recipientSignature: String? = null,
    val notes: String? = null,
)

@Serializable
data class DeliveryAssignmentResponse(
    val id: String,
    val shipmentId: String,
    val deliveryAgentId: String,
    val assignedByUserId: String,
    val active: Boolean,
    val assignedAt: String,
    val unassignedAt: String?,
)

fun DeliveryAssignment.toResponse(): DeliveryAssignmentResponse = DeliveryAssignmentResponse(
    id = id,
    shipmentId = shipmentId,
    deliveryAgentId = deliveryAgentId,
    assignedByUserId = assignedByUserId,
    active = active,
    assignedAt = Instant.ofEpochMilli(assignedAtEpochMillis).toString(),
    unassignedAt = unassignedAtEpochMillis?.let { Instant.ofEpochMilli(it).toString() },
)

@Serializable
data class DeliveryAttemptResponse(
    val id: String,
    val shipmentId: String,
    val deliveryAgentId: String,
    val outcome: DeliveryOutcome,
    val failureReason: String?,
    val recipientName: String?,
    val recipientSignature: String?,
    val notes: String?,
    val attemptedAt: String,
)

fun DeliveryAttempt.toResponse(): DeliveryAttemptResponse = DeliveryAttemptResponse(
    id = id,
    shipmentId = shipmentId,
    deliveryAgentId = deliveryAgentId,
    outcome = outcome,
    failureReason = failureReason,
    recipientName = recipientName,
    recipientSignature = recipientSignature,
    notes = notes,
    attemptedAt = Instant.ofEpochMilli(attemptedAtEpochMillis).toString(),
)

@Serializable
data class AgentStatsResponse(
    val agentId: String,
    val activeAssignments: Long,
    val totalPickups: Long,
    val totalDelivered: Long,
    val totalFailed: Long,
)

fun AgentStatistics.toResponse(): AgentStatsResponse = AgentStatsResponse(
    agentId = agentId,
    activeAssignments = activeAssignments,
    totalPickups = totalPickups,
    totalDelivered = totalDelivered,
    totalFailed = totalFailed,
)
