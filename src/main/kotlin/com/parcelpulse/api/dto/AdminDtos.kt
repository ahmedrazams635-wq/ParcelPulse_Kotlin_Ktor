package com.parcelpulse.api.dto

import com.parcelpulse.domain.model.AuditLog
import com.parcelpulse.service.AdminDashboard
import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
data class AuditLogResponse(
    val id: String,
    val actorUserId: String,
    val actorEmail: String,
    val action: String,
    val targetType: String,
    val targetId: String,
    val metadata: Map<String, String>,
    val at: String,
)

fun AuditLog.toResponse(): AuditLogResponse = AuditLogResponse(
    id = id,
    actorUserId = actorUserId,
    actorEmail = actorEmail,
    action = action,
    targetType = targetType,
    targetId = targetId,
    metadata = metadata,
    at = Instant.ofEpochMilli(atEpochMillis).toString(),
)

@Serializable
data class AdminDashboardResponse(
    val totalUsers: Long,
    val activeUsers: Long,
    val totalShipments: Long,
    val shipmentsByStatus: List<StatusCountResponse>,
    val deliveredShipments: Long,
    val failedShipments: Long,
    val averageDeliveryDurationMillis: Double?,
    val totalWarehouses: Long,
    val activeDeliveryAgents: Long,
    val totalPickups: Long,
    val totalDeliveryAttemptsSucceeded: Long,
    val totalDeliveryAttemptsFailed: Long,
    val totalNotifications: Long,
    val recentActivity: List<AuditLogResponse>,
)

fun AdminDashboard.toResponse(): AdminDashboardResponse = AdminDashboardResponse(
    totalUsers = totalUsers,
    activeUsers = activeUsers,
    totalShipments = totalShipments,
    shipmentsByStatus = shipmentsByStatus.map { StatusCountResponse(it.status, it.count) },
    deliveredShipments = deliveredShipments,
    failedShipments = failedShipments,
    averageDeliveryDurationMillis = averageDeliveryDurationMillis,
    totalWarehouses = totalWarehouses,
    activeDeliveryAgents = activeDeliveryAgents,
    totalPickups = totalPickups,
    totalDeliveryAttemptsSucceeded = totalDeliveryAttemptsSucceeded,
    totalDeliveryAttemptsFailed = totalDeliveryAttemptsFailed,
    totalNotifications = totalNotifications,
    recentActivity = recentActivity.map { it.toResponse() },
)
