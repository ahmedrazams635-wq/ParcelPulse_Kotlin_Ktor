package com.parcelpulse.plugins

import com.parcelpulse.common.ApiResponse
import com.parcelpulse.common.AppException
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.plugins.requestvalidation.RequestValidationException
import io.ktor.server.request.path
import io.ktor.server.response.respond
import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger("com.parcelpulse.plugins.StatusPages")

/**
 * The single place exceptions become HTTP responses. Routes and services throw
 * [AppException] subtypes for expected failures (bad input, not found, auth,
 * conflicts) and let them propagate — nothing else should be catching these.
 *
 * Deliberately generic for anything unexpected: the client gets a 500 with no
 * stack trace or exception message (which could leak internals), while the
 * full detail goes to the server log.
 */
fun Application.configureStatusPages() {
    install(StatusPages) {
        exception<AppException> { call, cause ->
            if (cause.status == HttpStatusCode.InternalServerError) {
                logger.error("Unhandled AppException on {}", call.request.path(), cause)
            }
            call.respond(cause.status, ApiResponse.fail(cause.code, cause.message ?: "Request failed", cause.details))
        }

        exception<RequestValidationException> { call, cause ->
            call.respond(
                HttpStatusCode.BadRequest,
                ApiResponse.fail("VALIDATION_ERROR", cause.reasons.joinToString("; ")),
            )
        }

        exception<IllegalArgumentException> { call, cause ->
            call.respond(
                HttpStatusCode.BadRequest,
                ApiResponse.fail("VALIDATION_ERROR", cause.message ?: "Invalid request"),
            )
        }

        exception<Throwable> { call, cause ->
            logger.error("Unhandled exception on {}", call.request.path(), cause)
            call.respond(
                HttpStatusCode.InternalServerError,
                ApiResponse.fail("INTERNAL_ERROR", "An unexpected error occurred"),
            )
        }

        status(HttpStatusCode.NotFound) { call, status ->
            call.respond(status, ApiResponse.fail("NOT_FOUND", "The requested resource was not found"))
        }

        status(HttpStatusCode.MethodNotAllowed) { call, status ->
            call.respond(status, ApiResponse.fail("METHOD_NOT_ALLOWED", "This method is not supported for this route"))
        }
    }
}
