package com.parcelpulse.api

import com.parcelpulse.api.dto.RecordLocationUpdateRequest
import com.parcelpulse.api.dto.TrackingHistoryResponse
import com.parcelpulse.api.dto.toPublicResponse
import com.parcelpulse.api.dto.toResponse
import com.parcelpulse.common.ApiResponse
import com.parcelpulse.common.TooManyRequestsException
import com.parcelpulse.config.RateLimitSettings
import com.parcelpulse.plugins.AUTH_JWT
import com.parcelpulse.plugins.currentUser
import com.parcelpulse.ratelimit.RateLimiter
import com.parcelpulse.service.TrackingService
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.plugins.origin
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route

/**
 * Phase 7 tracking endpoints. `/tracking/{trackingNumber}` is deliberately outside
 * `authenticate(AUTH_JWT)` — it is the one endpoint in this project meant to be called by
 * someone who was only ever handed a tracking number, never given an account — which is exactly
 * why it is also the one endpoint rate-limited purely by IP (see [RateLimiter]): there is no
 * user id to key on, and it is the most natural target for scraping every tracking number in
 * sequence.
 */
fun Route.trackingRoutes(trackingService: TrackingService, rateLimiter: RateLimiter?, rateLimitSettings: RateLimitSettings) {
    route("/tracking") {
        get("/{trackingNumber}") {
            val clientIp = call.request.origin.remoteHost
            val allowed = rateLimiter?.tryAcquire("public-tracking", clientIp, rateLimitSettings.publicTracking) ?: true
            if (!allowed) throw TooManyRequestsException()

            val trackingNumber = call.parameters["trackingNumber"]!!
            val (shipment, latestLocation) = trackingService.publicLookup(trackingNumber)
            call.respond(ApiResponse.ok(shipment.toPublicResponse(latestLocation)))
        }
    }

    authenticate(AUTH_JWT) {
        route("/tracking/{id}") {
            get("/history") {
                val principal = call.currentUser()
                val id = call.parameters["id"]!!
                val (shipment, locations) = trackingService.authenticatedHistory(principal, id)
                call.respond(
                    ApiResponse.ok(
                        TrackingHistoryResponse(
                            shipment = shipment.toResponse(),
                            locationHistory = locations.map { it.toResponse() },
                        ),
                    ),
                )
            }

            get("/location") {
                val principal = call.currentUser()
                val id = call.parameters["id"]!!
                val history = trackingService.locationHistory(principal, id)
                call.respond(ApiResponse.ok(history.map { it.toResponse() }))
            }

            post("/location") {
                val principal = call.currentUser()
                val id = call.parameters["id"]!!
                val request = call.receive<RecordLocationUpdateRequest>()
                val update = trackingService.recordLocationUpdate(principal, id, request.latitude, request.longitude, request.notes)
                call.respond(ApiResponse.ok(update.toResponse()))
            }
        }
    }
}
