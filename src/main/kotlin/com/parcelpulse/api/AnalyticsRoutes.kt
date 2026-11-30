package com.parcelpulse.api

import com.parcelpulse.api.dto.toResponse
import com.parcelpulse.common.ApiResponse
import com.parcelpulse.plugins.AUTH_JWT
import com.parcelpulse.plugins.currentUser
import com.parcelpulse.service.AnalyticsService
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route

fun Route.analyticsRoutes(analyticsService: AnalyticsService) {
    authenticate(AUTH_JWT) {
        route("/analytics") {
            get("/overview") {
                val principal = call.currentUser()
                val days = call.request.queryParameters["trendDays"]?.toIntOrNull() ?: 30
                val overview = analyticsService.platformOverview(principal, days)
                call.respond(ApiResponse.ok(overview.toResponse()))
            }

            get("/warehouses/{id}") {
                val principal = call.currentUser()
                val id = call.parameters["id"]!!
                val analytics = analyticsService.warehouseAnalytics(principal, id)
                call.respond(ApiResponse.ok(analytics.toResponse()))
            }

            get("/agents/{id}") {
                val principal = call.currentUser()
                val id = call.parameters["id"]!!
                val analytics = analyticsService.agentAnalytics(principal, id)
                call.respond(ApiResponse.ok(analytics.toResponse()))
            }
        }
    }
}
