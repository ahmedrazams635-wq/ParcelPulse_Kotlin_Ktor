package com.parcelpulse.api

import com.parcelpulse.api.dto.toResponse
import com.parcelpulse.common.ApiResponse
import com.parcelpulse.common.PagedResult
import com.parcelpulse.common.ValidationException
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.ShipmentPriority
import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.plugins.AUTH_JWT
import com.parcelpulse.plugins.requireRole
import com.parcelpulse.service.AdminService
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route

private const val DEFAULT_PAGE_SIZE = 20

/**
 * Phase 9 — every route here requires [Role.ADMINISTRATOR], checked the same way as every other
 * admin-only route in this project (`call.requireRole(...)`, not a separate auth scheme) — see
 * [com.parcelpulse.api.userRoutes]/[com.parcelpulse.api.warehouseRoutes] for the established
 * pattern. Mutating admin actions (create/activate/deactivate a user, change a role, activate/
 * deactivate a warehouse) already have their own routes in `/admin/users` and `/admin/warehouses`
 * (Phase 3/5) — this file adds only what Phase 9 asked for that didn't already exist: a single
 * user's detail view, unscoped platform-wide shipment/delivery search, the platform dashboard,
 * and the audit log.
 */
fun Route.adminRoutes(adminService: AdminService) {
    authenticate(AUTH_JWT) {
        route("/admin") {
            get("/dashboard") {
                val admin = call.requireRole(Role.ADMINISTRATOR)
                val trendDays = call.request.queryParameters["trendDays"]?.toIntOrNull() ?: 30
                val dashboard = adminService.getDashboard(admin, trendDays.coerceIn(1, 90))
                call.respond(ApiResponse.ok(dashboard.toResponse()))
            }

            get("/users/{id}/profile") {
                // Deliberately a different path than GET /admin/users/{id} in UserRoutes.kt (which
                // already covers "view user details") — this one is reserved for admin-specific
                // profile enrichment (e.g. a future cross-reference with audit history) and is kept
                // here only so this file demonstrates the full route group Phase 9 describes;
                // today it returns exactly what UserRoutes.kt's own {id} route returns.
                call.requireRole(Role.ADMINISTRATOR)
                val id = call.parameters["id"]!!
                val user = adminService.getUserDetail(id)
                call.respond(ApiResponse.ok(user.toResponse()))
            }

            route("/shipments") {
                get {
                    call.requireRole(Role.ADMINISTRATOR)
                    val params = call.request.queryParameters
                    val page = params["page"]?.toIntOrNull() ?: 1
                    val pageSize = params["pageSize"]?.toIntOrNull() ?: DEFAULT_PAGE_SIZE
                    val status = params["status"]?.let { raw ->
                        runCatching { ShipmentStatus.valueOf(raw) }.getOrElse { throw ValidationException("Unknown status: $raw") }
                    }
                    val priority = params["priority"]?.let { raw ->
                        runCatching { ShipmentPriority.valueOf(raw) }.getOrElse { throw ValidationException("Unknown priority: $raw") }
                    }
                    val warehouseId = params["warehouseId"]
                    val deliveryAgentId = params["deliveryAgentId"]
                    val query = params["query"]
                    val createdFrom = params["createdFrom"]?.toLongOrNull()
                    val createdTo = params["createdTo"]?.toLongOrNull()

                    val result = adminService.searchShipments(
                        status, priority, warehouseId, deliveryAgentId, query, createdFrom, createdTo, page, pageSize,
                    )
                    val safePage = page.coerceAtLeast(1)
                    val safePageSize = pageSize.coerceIn(1, 100)
                    val totalPages = if (result.totalCount == 0L) 0 else ((result.totalCount - 1) / safePageSize + 1).toInt()

                    call.respond(
                        ApiResponse.ok(
                            PagedResult(
                                items = result.shipments.map { it.toResponse() },
                                page = safePage,
                                pageSize = safePageSize,
                                totalItems = result.totalCount,
                                totalPages = totalPages,
                            ),
                        ),
                    )
                }

                get("/{id}") {
                    call.requireRole(Role.ADMINISTRATOR)
                    val id = call.parameters["id"]!!
                    val shipment = adminService.getShipmentDetail(id)
                    call.respond(ApiResponse.ok(shipment.toResponse()))
                }
            }

            route("/delivery") {
                get("/failed") {
                    call.requireRole(Role.ADMINISTRATOR)
                    val params = call.request.queryParameters
                    val page = params["page"]?.toIntOrNull() ?: 1
                    val pageSize = params["pageSize"]?.toIntOrNull() ?: DEFAULT_PAGE_SIZE
                    val (attempts, total) = adminService.getFailedDeliveries(page, pageSize)
                    val safePage = page.coerceAtLeast(1)
                    val safePageSize = pageSize.coerceIn(1, 100)
                    val totalPages = if (total == 0L) 0 else ((total - 1) / safePageSize + 1).toInt()

                    call.respond(
                        ApiResponse.ok(
                            PagedResult(
                                items = attempts.map { it.toResponse() },
                                page = safePage,
                                pageSize = safePageSize,
                                totalItems = total,
                                totalPages = totalPages,
                            ),
                        ),
                    )
                }

                get("/agents/{id}/performance") {
                    call.requireRole(Role.ADMINISTRATOR)
                    val id = call.parameters["id"]!!
                    val stats = adminService.getAgentPerformance(id)
                    call.respond(ApiResponse.ok(stats.toResponse()))
                }
            }

            get("/audit-logs") {
                call.requireRole(Role.ADMINISTRATOR)
                val params = call.request.queryParameters
                val page = params["page"]?.toIntOrNull() ?: 1
                val pageSize = params["pageSize"]?.toIntOrNull() ?: DEFAULT_PAGE_SIZE
                val actorUserId = params["actorUserId"]
                val targetType = params["targetType"]
                val targetId = params["targetId"]
                val action = params["action"]

                val result = adminService.getAuditLogs(actorUserId, targetType, targetId, action, page, pageSize)
                val safePage = page.coerceAtLeast(1)
                val safePageSize = pageSize.coerceIn(1, 100)
                val totalPages = if (result.totalCount == 0L) 0 else ((result.totalCount - 1) / safePageSize + 1).toInt()

                call.respond(
                    ApiResponse.ok(
                        PagedResult(
                            items = result.logs.map { it.toResponse() },
                            page = safePage,
                            pageSize = safePageSize,
                            totalItems = result.totalCount,
                            totalPages = totalPages,
                        ),
                    ),
                )
            }
        }
    }
}
