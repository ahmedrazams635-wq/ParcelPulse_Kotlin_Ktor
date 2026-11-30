package com.parcelpulse.api

import com.parcelpulse.api.dto.AssignWarehouseManagersRequest
import com.parcelpulse.api.dto.CreateWarehouseRequest
import com.parcelpulse.api.dto.UpdateWarehouseRequest
import com.parcelpulse.api.dto.WarehouseArrivalRequest
import com.parcelpulse.api.dto.WarehouseDepartureRequest
import com.parcelpulse.api.dto.WarehouseStatsResponse
import com.parcelpulse.api.dto.toResponse
import com.parcelpulse.common.ApiResponse
import com.parcelpulse.common.ForbiddenException
import com.parcelpulse.common.PagedResult
import com.parcelpulse.common.ValidationException
import com.parcelpulse.domain.model.Role
import com.parcelpulse.plugins.AUTH_JWT
import com.parcelpulse.plugins.currentUser
import com.parcelpulse.plugins.requireRole
import com.parcelpulse.service.UserService
import com.parcelpulse.service.WarehouseService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route

private const val DEFAULT_PAGE_SIZE = 20

fun Route.warehouseRoutes(warehouseService: WarehouseService, userService: UserService? = null) {
    authenticate(AUTH_JWT) {
        route("/admin/warehouses") {
            post {
                call.requireRole(Role.ADMINISTRATOR)
                val request = call.receive<CreateWarehouseRequest>()
                val warehouse = warehouseService.createWarehouse(request)
                call.respond(HttpStatusCode.Created, ApiResponse.ok(warehouse.toResponse()))
            }

            patch("/{id}") {
                call.requireRole(Role.ADMINISTRATOR)
                val id = call.parameters["id"]!!
                val request = call.receive<UpdateWarehouseRequest>()
                val updated = warehouseService.updateWarehouse(id, request)
                call.respond(ApiResponse.ok(updated.toResponse()))
            }

            patch("/{id}/activate") {
                val admin = call.requireRole(Role.ADMINISTRATOR)
                val id = call.parameters["id"]!!
                val actor = userService?.getById(admin.userId)
                val updated = warehouseService.setActive(id, isActive = true, actor = actor)
                call.respond(ApiResponse.ok(updated.toResponse()))
            }

            patch("/{id}/deactivate") {
                val admin = call.requireRole(Role.ADMINISTRATOR)
                val id = call.parameters["id"]!!
                val actor = userService?.getById(admin.userId)
                val updated = warehouseService.setActive(id, isActive = false, actor = actor)
                call.respond(ApiResponse.ok(updated.toResponse()))
            }

            patch("/{id}/managers") {
                call.requireRole(Role.ADMINISTRATOR)
                val id = call.parameters["id"]!!
                val request = call.receive<AssignWarehouseManagersRequest>()
                val updated = warehouseService.assignManagers(id, request.managerIds)
                call.respond(ApiResponse.ok(updated.toResponse()))
            }
        }

        // Read access (and the arrival/departure operations below) is for staff only — customers
        // cannot access internal warehouse management, per the brief.
        route("/warehouses") {
            get {
                val principal = call.currentUser()
                if (principal.role == Role.CUSTOMER) throw ForbiddenException("Customers cannot access warehouse management")

                val params = call.request.queryParameters
                val page = params["page"]?.toIntOrNull() ?: 1
                val pageSize = params["pageSize"]?.toIntOrNull() ?: DEFAULT_PAGE_SIZE
                val query = params["query"]
                val isActive = params["isActive"]?.toBooleanStrictOrNull()
                // A warehouse manager only ever sees warehouses assigned to them; admins/agents may
                // optionally filter by any managerId.
                val managerFilter = if (principal.role == Role.WAREHOUSE_MANAGER) principal.userId else params["managerId"]

                val result = warehouseService.search(query, isActive, managerFilter, page, pageSize)
                val safePage = page.coerceAtLeast(1)
                val safePageSize = pageSize.coerceIn(1, 100)
                val totalPages = if (result.totalCount == 0L) 0 else ((result.totalCount - 1) / safePageSize + 1).toInt()

                call.respond(
                    ApiResponse.ok(
                        PagedResult(
                            items = result.warehouses.map { it.toResponse() },
                            page = safePage,
                            pageSize = safePageSize,
                            totalItems = result.totalCount,
                            totalPages = totalPages,
                        ),
                    ),
                )
            }

            route("/{id}") {
                get {
                    val principal = call.currentUser()
                    if (principal.role == Role.CUSTOMER) throw ForbiddenException("Customers cannot access warehouse management")
                    val id = call.parameters["id"]!!
                    val warehouse = warehouseService.getById(id)
                    if (principal.role == Role.WAREHOUSE_MANAGER && principal.userId !in warehouse.managerIds) {
                        throw ForbiddenException("You are not assigned to this warehouse")
                    }
                    call.respond(ApiResponse.ok(warehouse.toResponse()))
                }

                get("/inventory") {
                    val principal = call.currentUser()
                    val id = call.parameters["id"]!!
                    val params = call.request.queryParameters
                    val direction = params["direction"] ?: "incoming"
                    if (direction != "incoming" && direction != "outgoing") {
                        throw ValidationException("direction must be 'incoming' or 'outgoing'")
                    }
                    val page = params["page"]?.toIntOrNull() ?: 1
                    val pageSize = params["pageSize"]?.toIntOrNull() ?: DEFAULT_PAGE_SIZE

                    val result = warehouseService.getInventory(principal, id, incoming = direction == "incoming", page, pageSize)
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

                get("/stats") {
                    val principal = call.currentUser()
                    val id = call.parameters["id"]!!
                    val stats = warehouseService.getStatistics(principal, id)
                    call.respond(
                        ApiResponse.ok(
                            WarehouseStatsResponse(
                                warehouseId = stats.warehouseId,
                                currentShipmentCount = stats.currentShipmentCount,
                                totalArrivals = stats.totalArrivals,
                                totalDepartures = stats.totalDepartures,
                            ),
                        ),
                    )
                }

                post("/shipments/{shipmentId}/arrival") {
                    val principal = call.currentUser()
                    val warehouseId = call.parameters["id"]!!
                    val shipmentId = call.parameters["shipmentId"]!!
                    val request = call.receive<WarehouseArrivalRequest>()
                    val updated =
                        warehouseService.recordArrival(principal, warehouseId, shipmentId, request.expectedVersion, request.notes)
                    call.respond(ApiResponse.ok(updated.toResponse()))
                }

                post("/shipments/{shipmentId}/departure") {
                    val principal = call.currentUser()
                    val warehouseId = call.parameters["id"]!!
                    val shipmentId = call.parameters["shipmentId"]!!
                    val request = call.receive<WarehouseDepartureRequest>()
                    val updated = warehouseService.recordDeparture(
                        principal,
                        warehouseId,
                        shipmentId,
                        request.targetStatus,
                        request.expectedVersion,
                        request.notes,
                    )
                    call.respond(ApiResponse.ok(updated.toResponse()))
                }
            }
        }
    }
}
