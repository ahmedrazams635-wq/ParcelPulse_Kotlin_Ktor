package com.parcelpulse.api

import com.parcelpulse.api.dto.AgentStatsResponse
import com.parcelpulse.api.dto.AssignAgentRequest
import com.parcelpulse.api.dto.RecordDeliveryAttemptRequest
import com.parcelpulse.api.dto.RecordPickupRequest
import com.parcelpulse.api.dto.toResponse
import com.parcelpulse.common.ApiResponse
import com.parcelpulse.plugins.AUTH_JWT
import com.parcelpulse.plugins.currentUser
import com.parcelpulse.service.DeliveryService
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route

private const val DEFAULT_PAGE_SIZE = 20

fun Route.deliveryRoutes(deliveryService: DeliveryService) {
    authenticate(AUTH_JWT) {
        route("/shipments/{id}") {
            post("/assign") {
                val principal = call.currentUser()
                val id = call.parameters["id"]!!
                val request = call.receive<AssignAgentRequest>()
                val updated = deliveryService.assignAgent(principal, id, request.agentId)
                call.respond(ApiResponse.ok(updated.toResponse()))
            }

            // Reassignment is the same operation as assignment — assignAgent deactivates any
            // existing active assignment row before inserting the new one.
            post("/reassign") {
                val principal = call.currentUser()
                val id = call.parameters["id"]!!
                val request = call.receive<AssignAgentRequest>()
                val updated = deliveryService.assignAgent(principal, id, request.agentId)
                call.respond(ApiResponse.ok(updated.toResponse()))
            }

            get("/assignments") {
                val principal = call.currentUser()
                val id = call.parameters["id"]!!
                val history = deliveryService.getAssignmentHistory(principal, id)
                call.respond(ApiResponse.ok(history.map { it.toResponse() }))
            }

            post("/pickup") {
                val principal = call.currentUser()
                val id = call.parameters["id"]!!
                val request = call.receive<RecordPickupRequest>()
                val updated = deliveryService.recordPickup(principal, id, request.expectedVersion, request.notes)
                call.respond(ApiResponse.ok(updated.toResponse()))
            }

            post("/delivery-attempts") {
                val principal = call.currentUser()
                val id = call.parameters["id"]!!
                val request = call.receive<RecordDeliveryAttemptRequest>()
                val updated = deliveryService.recordDeliveryAttempt(principal, id, request)
                call.respond(ApiResponse.ok(updated.toResponse()))
            }
        }

        route("/delivery/agents/{agentId}") {
            get("/assignments") {
                val principal = call.currentUser()
                val agentId = call.parameters["agentId"]!!
                val params = call.request.queryParameters
                val activeOnly = params["activeOnly"]?.toBooleanStrictOrNull() ?: false
                val page = params["page"]?.toIntOrNull() ?: 1
                val pageSize = params["pageSize"]?.toIntOrNull() ?: DEFAULT_PAGE_SIZE
                val assignments = deliveryService.getAssignmentsForAgent(principal, agentId, activeOnly, page, pageSize)
                call.respond(ApiResponse.ok(assignments.map { it.toResponse() }))
            }

            get("/daily") {
                val principal = call.currentUser()
                val agentId = call.parameters["agentId"]!!
                val result = deliveryService.getDailyAssignedShipments(principal, agentId)
                call.respond(ApiResponse.ok(result.shipments.map { it.toResponse() }))
            }

            get("/stats") {
                val principal = call.currentUser()
                val agentId = call.parameters["agentId"]!!
                val stats = deliveryService.getAgentStatistics(principal, agentId)
                call.respond(
                    ApiResponse.ok(
                        AgentStatsResponse(
                            agentId = stats.agentId,
                            activeAssignments = stats.activeAssignments,
                            totalPickups = stats.totalPickups,
                            totalDelivered = stats.totalDelivered,
                            totalFailed = stats.totalFailed,
                        ),
                    ),
                )
            }
        }

        // Convenience aliases so a delivery agent doesn't need to know/pass their own user id.
        route("/delivery/me") {
            get("/assignments") {
                val principal = call.currentUser()
                val params = call.request.queryParameters
                val activeOnly = params["activeOnly"]?.toBooleanStrictOrNull() ?: false
                val page = params["page"]?.toIntOrNull() ?: 1
                val pageSize = params["pageSize"]?.toIntOrNull() ?: DEFAULT_PAGE_SIZE
                val assignments = deliveryService.getAssignmentsForAgent(principal, principal.userId, activeOnly, page, pageSize)
                call.respond(ApiResponse.ok(assignments.map { it.toResponse() }))
            }

            get("/daily") {
                val principal = call.currentUser()
                val result = deliveryService.getDailyAssignedShipments(principal, principal.userId)
                call.respond(ApiResponse.ok(result.shipments.map { it.toResponse() }))
            }

            get("/stats") {
                val principal = call.currentUser()
                val stats = deliveryService.getAgentStatistics(principal, principal.userId)
                call.respond(
                    ApiResponse.ok(
                        AgentStatsResponse(
                            agentId = stats.agentId,
                            activeAssignments = stats.activeAssignments,
                            totalPickups = stats.totalPickups,
                            totalDelivered = stats.totalDelivered,
                            totalFailed = stats.totalFailed,
                        ),
                    ),
                )
            }
        }
    }
}
