package com.parcelpulse.plugins

import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.callid.CallId
import io.ktor.server.plugins.callid.callIdMdc
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import org.slf4j.event.Level
import java.util.UUID

/**
 * Structured request logging. Every log line carries a `callId` (generated here,
 * echoed back in the `X-Call-Id` response header) via MDC, so one request's log
 * lines can be grepped out even under concurrent traffic.
 *
 * Credentials and tokens are never logged: only method + path + status + timing.
 */
fun Application.configureLogging() {
    install(CallId) {
        generate { UUID.randomUUID().toString() }
        verify { it.isNotBlank() }
        header("X-Call-Id")
    }

    install(CallLogging) {
        level = Level.INFO
        callIdMdc("callId")
        format { call ->
            val status = call.response.status()
            val method = call.request.httpMethod.value
            val path = call.request.path()
            "$method $path -> $status"
        }
    }
}
