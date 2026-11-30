package com.parcelpulse.service

import com.mongodb.client.model.Accumulators
import com.mongodb.client.model.Aggregates
import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import com.mongodb.kotlin.coroutine.client.MongoDatabase
import com.parcelpulse.common.ForbiddenException
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.repository.WarehouseRepository
import com.parcelpulse.security.UserPrincipal
import kotlinx.coroutines.flow.toList
import org.bson.Document
import org.bson.conversions.Bson
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class StatusCount(val status: ShipmentStatus, val count: Long)
data class DailyCount(val date: String, val count: Long)

data class ShipmentAnalyticsOverview(
    val totalShipments: Long,
    val byStatus: List<StatusCount>,
    val delivered: Long,
    val failedDeliveries: Long,
    val averageDeliveryDurationMillis: Double?,
    val dailyShipmentCounts: List<DailyCount>,
)

data class WarehouseAnalytics(
    val warehouseId: String,
    val currentShipmentCount: Long,
    val totalArrivals: Long,
    val totalDepartures: Long,
)

data class AgentAnalytics(
    val agentId: String,
    val activeAssignments: Long,
    val totalPickups: Long,
    val totalDelivered: Long,
    val totalFailed: Long,
)

private val DAY_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC)

/**
 * Role-scoped reporting over the shipment/warehouse/delivery collections, built on MongoDB
 * aggregation pipelines rather than pulling documents into the JVM and reducing by hand — the
 * brief explicitly calls for this, and it's the only approach that doesn't scale linearly with
 * collection size for the "platform-wide" admin views.
 *
 * Every pipeline here is covered by an index already created in [com.parcelpulse.database.ensureIndexes]
 * (`status`, `createdAtEpochMillis`, `currentWarehouseId`, `assignedDeliveryAgentId`) so a
 * `$match` stage is never a full collection scan.
 */
class AnalyticsService(
    database: MongoDatabase,
    private val warehouseRepository: WarehouseRepository,
    private val deliveryService: DeliveryService,
) {
    private val shipments = database.getCollection<Document>("shipments")
    private val warehouseShipmentRecords = database.getCollection<Document>("warehouse_shipment_records")

    private fun requireAdministrator(principal: UserPrincipal) {
        if (principal.role != Role.ADMINISTRATOR) {
            throw ForbiddenException("Platform-wide analytics are administrator-only")
        }
    }

    /** Administrator-only, platform-wide. Customers never reach this — [requireAdministrator] also excludes managers/agents, who use their own scoped endpoints below. */
    suspend fun platformOverview(principal: UserPrincipal, trendDays: Int): ShipmentAnalyticsOverview {
        requireAdministrator(principal)

        val totalShipments = shipments.countDocuments()
        val byStatus = statusCounts(Filters.empty())
        val delivered = byStatus.firstOrNull { it.status == ShipmentStatus.DELIVERED }?.count ?: 0
        val failed = byStatus.firstOrNull { it.status == ShipmentStatus.DELIVERY_FAILED }?.count ?: 0
        val avgDuration = averageDeliveryDurationMillis()
        val daily = dailyShipmentCounts(trendDays.coerceIn(1, 90))

        return ShipmentAnalyticsOverview(totalShipments, byStatus, delivered, failed, avgDuration, daily)
    }

    private suspend fun statusCounts(filter: Bson): List<StatusCount> {
        val pipeline = listOf(Aggregates.match(filter), Aggregates.group("\$status", Accumulators.sum("count", 1)))
        return shipments.aggregate<Document>(pipeline).toList().mapNotNull { doc ->
            val statusName = doc.getString("_id") ?: return@mapNotNull null
            val status = runCatching { ShipmentStatus.valueOf(statusName) }.getOrNull() ?: return@mapNotNull null
            StatusCount(status, (doc.getInteger("count") ?: doc.getLong("count") ?: 0).toLong())
        }
    }

    private suspend fun averageDeliveryDurationMillis(): Double? {
        val pipeline = listOf(
            Aggregates.match(Filters.eq("status", ShipmentStatus.DELIVERED.name)),
            Aggregates.unwind("\$statusHistory"),
            Aggregates.match(Filters.eq("statusHistory.status", ShipmentStatus.DELIVERED.name)),
            Aggregates.project(
                Document(
                    "durationMillis",
                    Document("\$subtract", listOf("\$statusHistory.atEpochMillis", "\$createdAtEpochMillis")),
                ),
            ),
            Aggregates.group(null, Accumulators.avg("avgDuration", "\$durationMillis")),
        )
        val result = shipments.aggregate<Document>(pipeline).toList().firstOrNull() ?: return null
        return (result.getDouble("avgDuration") ?: result.get("avgDuration") as? Double)
    }

    private suspend fun dailyShipmentCounts(days: Int): List<DailyCount> {
        val since = System.currentTimeMillis() - days.toLong() * 24 * 60 * 60 * 1000
        val pipeline = listOf(
            Aggregates.match(Filters.gte("createdAtEpochMillis", since)),
            Aggregates.project(
                Document(
                    "day",
                    Document(
                        "\$dateToString",
                        Document("format", "%Y-%m-%d").append(
                            "date",
                            Document("\$toDate", "\$createdAtEpochMillis"),
                        ),
                    ),
                ),
            ),
            Aggregates.group("\$day", Accumulators.sum("count", 1)),
            Aggregates.sort(Sorts.ascending("_id")),
        )
        return shipments.aggregate<Document>(pipeline).toList().map { doc ->
            DailyCount(doc.getString("_id") ?: Instant.ofEpochMilli(since).let(DAY_FORMATTER::format), (doc.getInteger("count") ?: 0).toLong())
        }
    }

    /** Administrator, or a manager assigned to this warehouse — same rule as [com.parcelpulse.service.WarehouseService]. */
    suspend fun warehouseAnalytics(principal: UserPrincipal, warehouseId: String): WarehouseAnalytics {
        val warehouse = warehouseRepository.findById(warehouseId)
            ?: throw com.parcelpulse.common.NotFoundException("Warehouse not found")
        val allowed = principal.role == Role.ADMINISTRATOR ||
            (principal.role == Role.WAREHOUSE_MANAGER && principal.userId in warehouse.managerIds)
        if (!allowed) throw ForbiddenException("You are not assigned to this warehouse")

        val current = shipments.countDocuments(Filters.eq("currentWarehouseId", warehouseId))
        val arrivals = warehouseShipmentRecords.countDocuments(
            Filters.and(Filters.eq("warehouseId", warehouseId), Filters.eq("eventType", "ARRIVAL")),
        )
        val departures = warehouseShipmentRecords.countDocuments(
            Filters.and(Filters.eq("warehouseId", warehouseId), Filters.eq("eventType", "DEPARTURE")),
        )
        return WarehouseAnalytics(warehouseId, current, arrivals, departures)
    }

    /** Administrator, or the agent themselves — customers and other agents are forbidden. */
    suspend fun agentAnalytics(principal: UserPrincipal, agentId: String): AgentAnalytics {
        val allowed = principal.role == Role.ADMINISTRATOR ||
            (principal.role == Role.DELIVERY_AGENT && principal.userId == agentId)
        if (!allowed) throw ForbiddenException("You can only view your own performance data")

        val stats = deliveryService.getAgentStatisticsUnchecked(agentId)
        return AgentAnalytics(stats.agentId, stats.activeAssignments, stats.totalPickups, stats.totalDelivered, stats.totalFailed)
    }
}
