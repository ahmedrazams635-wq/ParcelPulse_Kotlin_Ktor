package com.parcelpulse.api

import com.parcelpulse.common.ApiResponse
import com.parcelpulse.database.MongoDatabaseFactory
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.Serializable

@Serializable
data class LivenessResponse(val status: String = "UP")

@Serializable
data class ReadinessResponse(val status: String, val mongo: String)

/**
 * `/health/live`: is the process up at all? Never touches external systems —
 * a slow/down database should not make the container get killed and restarted.
 * `/health/ready`: is the app able to actually serve traffic right now?
 */
fun Route.healthRoutes(mongoDatabaseFactory: MongoDatabaseFactory) {
    get("/health/live") {
        call.respond(ApiResponse.ok(LivenessResponse()))
    }

    get("/health/ready") {
        val mongoUp = mongoDatabaseFactory.ping()
        val body = ReadinessResponse(
            status = if (mongoUp) "UP" else "DOWN",
            mongo = if (mongoUp) "UP" else "DOWN",
        )
        if (mongoUp) {
            call.respond(ApiResponse.ok(body))
        } else {
            call.respond(HttpStatusCode.ServiceUnavailable, ApiResponse.ok(body))
        }
    }
}
