package com.parcelpulse.api

import com.parcelpulse.api.dto.CancelShipmentRequest
import com.parcelpulse.api.dto.CreateShipmentRequest
import com.parcelpulse.api.dto.UpdateShipmentStatusRequest
import com.parcelpulse.api.dto.toResponse
import com.parcelpulse.common.ApiResponse
import com.parcelpulse.common.PagedResult
import com.parcelpulse.common.TooManyRequestsException
import com.parcelpulse.common.ValidationException
import com.parcelpulse.config.RateLimitSettings
import com.parcelpulse.domain.model.ShipmentPriority
import com.parcelpulse.domain.model.ShipmentStatus
import com.parcelpulse.plugins.AUTH_JWT
import com.parcelpulse.plugins.currentUser
import com.parcelpulse.ratelimit.RateLimiter
import com.parcelpulse.service.DeliveryService
import com.parcelpulse.service.ShipmentService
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

/**
 * Shipment creation is rate-limited per authenticated user (not per IP) — this is the "sensitive
 * operations" bucket the Phase 8 brief calls for on write-heavy endpoints that are already
 * behind auth, where the identity to key on is the account, not the network address.
 */
fun Route.shipmentRoutes(
    shipmentService: ShipmentService,
    warehouseService: WarehouseService,
    deliveryService: DeliveryService,
    rateLimiter: RateLimiter? = null,
    rateLimitSettings: RateLimitSettings = RateLimitSettings(),
) {
    authenticate(AUTH_JWT) {
        route("/shipments") {
            post {
                val principal = call.currentUser()
                val allowed = rateLimiter?.tryAcquire("shipment-create", principal.userId, rateLimitSettings.shipmentCreate) ?: true
                if (!allowed) throw TooManyRequestsException()

                val request = call.receive<CreateShipmentRequest>()
                val shipment = shipmentService.createShipment(principal, request)
                call.respond(HttpStatusCode.Created, ApiResponse.ok(shipment.toResponse()))
            }

            get {
                val principal = call.currentUser()
                val params = call.request.queryParameters
                val page = params["page"]?.toIntOrNull() ?: 1
                val pageSize = params["pageSize"]?.toIntOrNull() ?: DEFAULT_PAGE_SIZE
                val status = params["status"]?.let { raw ->
                    runCatching { ShipmentStatus.valueOf(raw) }.getOrElse { throw ValidationException("Unknown status: $raw") }
                }
                val priority = params["priority"]?.let { raw ->
                    runCatching { ShipmentPriority.valueOf(raw) }.getOrElse { throw ValidationException("Unknown priority: $raw") }
                }
                val query = params["query"]

                val result = shipmentService.listForPrincipal(principal, query, status, priority, page, pageSize)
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

            route("/{id}") {
                get {
                    val principal = call.currentUser()
                    val id = call.parameters["id"]!!
                    val shipment = shipmentService.getByIdAuthorized(principal, id)
                    call.respond(ApiResponse.ok(shipment.toResponse()))
                }

                patch("/status") {
                    val principal = call.currentUser()
                    val id = call.parameters["id"]!!
                    val request = call.receive<UpdateShipmentStatusRequest>()
                    val updated =
                        shipmentService.transitionStatus(principal, id, request.status, request.note, request.expectedVersion)
                    call.respond(ApiResponse.ok(updated.toResponse()))
                }

                post("/cancel") {
                    val principal = call.currentUser()
                    val id = call.parameters["id"]!!
                    val request = call.receive<CancelShipmentRequest>()
                    val updated = shipmentService.cancelShipment(principal, id, request.reason, request.expectedVersion)
                    call.respond(ApiResponse.ok(updated.toResponse()))
                }

                get("/warehouse-history") {
                    val principal = call.currentUser()
                    val id = call.parameters["id"]!!
                    val history = warehouseService.getShipmentWarehouseHistory(principal, id)
                    call.respond(ApiResponse.ok(history))
                }

                get("/delivery-attempts") {
                    val principal = call.currentUser()
                    val id = call.parameters["id"]!!
                    val attempts = deliveryService.getAttemptHistory(principal, id)
                    call.respond(ApiResponse.ok(attempts.map { it.toResponse() }))
                }
            }
        }
    }
}
