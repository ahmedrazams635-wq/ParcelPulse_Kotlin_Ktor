package com.parcelpulse.service

import com.parcelpulse.common.NotFoundException
import com.parcelpulse.domain.model.AuditLog
import com.parcelpulse.domain.model.DeliveryAttempt
import com.parcelpulse.domain.model.DeliveryOutcome
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.Shipment
import com.parcelpulse.domain.model.ShipmentPriority
import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.domain.model.User
import com.parcelpulse.repository.AuditLogRepository
import com.parcelpulse.repository.AuditLogSearchResult
import com.parcelpulse.repository.DeliveryAttemptRepository
import com.parcelpulse.repository.NotificationRepository
import com.parcelpulse.repository.ShipmentRepository
import com.parcelpulse.repository.ShipmentSearchFilter
import com.parcelpulse.repository.ShipmentSearchResult
import com.parcelpulse.repository.UserRepository
import com.parcelpulse.repository.WarehouseRepository
import com.parcelpulse.security.UserPrincipal

data class AdminDashboard(
    val totalUsers: Long,
    val activeUsers: Long,
    val totalShipments: Long,
    val shipmentsByStatus: List<StatusCount>,
    val deliveredShipments: Long,
    val failedShipments: Long,
    val averageDeliveryDurationMillis: Double?,
    val totalWarehouses: Long,
    val activeDeliveryAgents: Long,
    val totalPickups: Long,
    val totalDeliveryAttemptsSucceeded: Long,
    val totalDeliveryAttemptsFailed: Long,
    val totalNotifications: Long,
    val recentActivity: List<AuditLog>,
)

/**
 * Phase 9 — the administration/platform-dashboard API. Deliberately thin: per the brief
 * ("reuse existing services and policies... do not duplicate business logic"), every mutation
 * this exposes is delegated to the Phase 3-8 service that already owns that invariant
 * ([UserService] for user admin, [WarehouseService] for warehouse admin, [ShipmentService]/
 * [DeliveryService] for shipment/delivery status) — [AdminService] itself only adds read-side
 * aggregation and platform-wide (unscoped) search that didn't exist yet, plus the audit-log
 * query surface. See [com.parcelpulse.api.adminRoutes] for the one place every method here
 * requires [Role.ADMINISTRATOR] (enforced there via `requireRole`, same pattern as every other
 * admin-only route in this project — not re-checked here, since every caller is that route file).
 */
class AdminService(
    private val userRepository: UserRepository,
    private val warehouseRepository: WarehouseRepository,
    private val shipmentRepository: ShipmentRepository,
    private val deliveryAttemptRepository: DeliveryAttemptRepository,
    private val notificationRepository: NotificationRepository,
    private val auditLogRepository: AuditLogRepository,
    private val userService: UserService,
    private val warehouseService: WarehouseService,
    private val shipmentService: ShipmentService,
    private val deliveryService: DeliveryService,
    private val analyticsService: AnalyticsService,
) {

    suspend fun getUserDetail(userId: String): User = userService.getById(userId)

    /**
     * Platform-wide shipment search with every filter the brief calls for ("Search and filter
     * shipments... by status, warehouse, delivery agent and date"). Distinct from
     * [ShipmentService.listForPrincipal], which scopes results to the caller's own
     * shipments/assignments — this is the unscoped admin view, so it goes straight to
     * [ShipmentRepository] rather than through that ownership-filtering method.
     */
    suspend fun searchShipments(
        status: ShipmentStatus?,
        priority: ShipmentPriority?,
        warehouseId: String?,
        deliveryAgentId: String?,
        query: String?,
        createdFromEpochMillis: Long?,
        createdToEpochMillis: Long?,
        page: Int,
        pageSize: Int,
    ): ShipmentSearchResult {
        val safePage = page.coerceAtLeast(1)
        val safePageSize = pageSize.coerceIn(1, 100)
        val filter = ShipmentSearchFilter(
            warehouseId = warehouseId,
            deliveryAgentId = deliveryAgentId,
            status = status,
            priority = priority,
            query = query,
            createdFromEpochMillis = createdFromEpochMillis,
            createdToEpochMillis = createdToEpochMillis,
        )
        return shipmentRepository.search(filter, safePage, safePageSize)
    }

    /** No ownership check — unlike [ShipmentService.getByIdAuthorized], an administrator may view any shipment. */
    suspend fun getShipmentDetail(shipmentId: String): Shipment = shipmentService.getByIdOrThrow(shipmentId)

    suspend fun getFailedDeliveries(page: Int, pageSize: Int): Pair<List<DeliveryAttempt>, Long> {
        val safePage = page.coerceAtLeast(1)
        val safePageSize = pageSize.coerceIn(1, 100)
        val items = deliveryAttemptRepository.findAllByOutcome(DeliveryOutcome.FAILED, safePage, safePageSize)
        val total = deliveryAttemptRepository.countAllByOutcome(DeliveryOutcome.FAILED)
        return items to total
    }

    /** Reuses [DeliveryService.getAgentStatisticsUnchecked] — an administrator may view any agent's performance, same as [AnalyticsService.agentAnalytics]. */
    suspend fun getAgentPerformance(agentId: String): AgentStatistics {
        val agent = userRepository.findById(agentId) ?: throw NotFoundException("Delivery agent not found")
        if (agent.role != Role.DELIVERY_AGENT) throw NotFoundException("Delivery agent not found")
        return deliveryService.getAgentStatisticsUnchecked(agentId)
    }

    suspend fun getAuditLogs(
        actorUserId: String?,
        targetType: String?,
        targetId: String?,
        action: String?,
        page: Int,
        pageSize: Int,
    ): AuditLogSearchResult {
        val safePage = page.coerceAtLeast(1)
        val safePageSize = pageSize.coerceIn(1, 100)
        return auditLogRepository.search(actorUserId, targetType, targetId, action, safePage, safePageSize)
    }

    /**
     * Platform dashboard. [principal] is forwarded to [AnalyticsService.platformOverview] (which
     * does its own administrator check — belt-and-suspenders with [com.parcelpulse.api.adminRoutes]'s
     * `requireRole`, exactly like [com.parcelpulse.api.analyticsRoutes] already relies on).
     * Everything else here is a handful of cheap counts — no new aggregation pipeline, re-using
     * [UserRepository.countByRole] / [WarehouseRepository.search] / [DeliveryAttemptRepository]
     * the same way [WarehouseService.getStatistics] already does (`search(..., 1, 1).totalCount`
     * as a cheap total-count-only query).
     */
    suspend fun getDashboard(principal: UserPrincipal, trendDays: Int = 30): AdminDashboard {
        val overview = analyticsService.platformOverview(principal, trendDays)

        val totalUsers = Role.entries.sumOf { userRepository.countByRole(it, isActive = null) }
        val activeUsers = Role.entries.sumOf { userRepository.countByRole(it, isActive = true) }
        val totalWarehouses = warehouseRepository.search(null, null, null, 1, 1).totalCount
        val activeDeliveryAgents = userRepository.countByRole(Role.DELIVERY_AGENT, isActive = true)

        val totalPickups = deliveryAttemptRepository.countAllByOutcome(DeliveryOutcome.PICKUP)
        val totalDelivered = deliveryAttemptRepository.countAllByOutcome(DeliveryOutcome.DELIVERED)
        val totalFailedAttempts = deliveryAttemptRepository.countAllByOutcome(DeliveryOutcome.FAILED)

        val totalNotifications = notificationRepository.countAll()
        val recentActivity = auditLogRepository.search(page = 1, pageSize = 10).logs

        return AdminDashboard(
            totalUsers = totalUsers,
            activeUsers = activeUsers,
            totalShipments = overview.totalShipments,
            shipmentsByStatus = overview.byStatus,
            deliveredShipments = overview.delivered,
            failedShipments = overview.failedDeliveries,
            averageDeliveryDurationMillis = overview.averageDeliveryDurationMillis,
            totalWarehouses = totalWarehouses,
            activeDeliveryAgents = activeDeliveryAgents,
            totalPickups = totalPickups,
            totalDeliveryAttemptsSucceeded = totalDelivered,
            totalDeliveryAttemptsFailed = totalFailedAttempts,
            totalNotifications = totalNotifications,
            recentActivity = recentActivity,
        )
    }
}
