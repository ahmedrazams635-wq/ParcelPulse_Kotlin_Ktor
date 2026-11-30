package com.parcelpulse.api.dto

import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.service.AgentAnalytics
import com.parcelpulse.service.ShipmentAnalyticsOverview
import com.parcelpulse.service.WarehouseAnalytics
import kotlinx.serialization.Serializable

@Serializable
data class StatusCountResponse(val status: ShipmentStatus, val count: Long)

@Serializable
data class DailyCountResponse(val date: String, val count: Long)

@Serializable
data class ShipmentAnalyticsOverviewResponse(
    val totalShipments: Long,
    val byStatus: List<StatusCountResponse>,
    val delivered: Long,
    val failedDeliveries: Long,
    val averageDeliveryDurationMillis: Double?,
    val dailyShipmentCounts: List<DailyCountResponse>,
)

@Serializable
data class WarehouseAnalyticsResponse(
    val warehouseId: String,
    val currentShipmentCount: Long,
    val totalArrivals: Long,
    val totalDepartures: Long,
)

@Serializable
data class AgentAnalyticsResponse(
    val agentId: String,
    val activeAssignments: Long,
    val totalPickups: Long,
    val totalDelivered: Long,
    val totalFailed: Long,
)

fun ShipmentAnalyticsOverview.toResponse(): ShipmentAnalyticsOverviewResponse = ShipmentAnalyticsOverviewResponse(
    totalShipments = totalShipments,
    byStatus = byStatus.map { StatusCountResponse(it.status, it.count) },
    delivered = delivered,
    failedDeliveries = failedDeliveries,
    averageDeliveryDurationMillis = averageDeliveryDurationMillis,
    dailyShipmentCounts = dailyShipmentCounts.map { DailyCountResponse(it.date, it.count) },
)

fun WarehouseAnalytics.toResponse(): WarehouseAnalyticsResponse =
    WarehouseAnalyticsResponse(warehouseId, currentShipmentCount, totalArrivals, totalDepartures)

fun AgentAnalytics.toResponse(): AgentAnalyticsResponse =
    AgentAnalyticsResponse(agentId, activeAssignments, totalPickups, totalDelivered, totalFailed)
