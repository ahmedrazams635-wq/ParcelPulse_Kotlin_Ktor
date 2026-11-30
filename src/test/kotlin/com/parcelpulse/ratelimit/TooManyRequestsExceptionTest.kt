package com.parcelpulse.ratelimit

import com.parcelpulse.common.TooManyRequestsException
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpStatusCode

/**
 * The part of "proper 429s" that doesn't need a real Redis to verify: every rate-limited route
 * (AuthRoutes login/password-reset, ShipmentRoutes creation, TrackingRoutes public lookup) throws
 * the same [TooManyRequestsException], and [com.parcelpulse.plugins.configureStatusPages] maps
 * the whole [com.parcelpulse.common.AppException] hierarchy by its own [AppException.status]/
 * [AppException.code] — so asserting on those two fields here is equivalent to asserting on the
 * HTTP response every one of those routes would actually send.
 */
class TooManyRequestsExceptionTest : StringSpec({

    "carries HTTP 429 and the TOO_MANY_REQUESTS code" {
        val exception = TooManyRequestsException()
        exception.status shouldBe HttpStatusCode.TooManyRequests
        exception.code shouldBe "TOO_MANY_REQUESTS"
    }

    "accepts a custom message without changing the status/code contract" {
        val exception = TooManyRequestsException("Slow down")
        exception.message shouldBe "Slow down"
        exception.status shouldBe HttpStatusCode.TooManyRequests
    }
})
