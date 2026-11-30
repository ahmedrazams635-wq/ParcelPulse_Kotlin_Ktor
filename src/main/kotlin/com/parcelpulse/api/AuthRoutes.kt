package com.parcelpulse.api

import com.parcelpulse.api.dto.AuthenticatedUserResponse
import com.parcelpulse.api.dto.ChangePasswordRequest
import com.parcelpulse.api.dto.ConfirmPasswordResetRequest
import com.parcelpulse.api.dto.LoginRequest
import com.parcelpulse.api.dto.LogoutRequest
import com.parcelpulse.api.dto.RefreshRequest
import com.parcelpulse.api.dto.RegisterRequest
import com.parcelpulse.api.dto.RequestPasswordResetRequest
import com.parcelpulse.api.dto.toResponse
import com.parcelpulse.common.ApiResponse
import com.parcelpulse.common.TooManyRequestsException
import com.parcelpulse.config.RateLimitSettings
import com.parcelpulse.plugins.AUTH_JWT
import com.parcelpulse.plugins.currentUser
import com.parcelpulse.ratelimit.RateLimiter
import com.parcelpulse.service.AuthService
import io.ktor.http.HttpStatusCode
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
 * [rateLimiter] is nullable (Redis disabled, or a test) — see [RateLimiter] for the fail-open
 * justification. Both rate-limited endpoints here key by remote IP, not account: keying by email
 * on `/login` would itself leak whether an email is registered (a failed login for an unknown
 * email would never count against that email's budget, revealing the account doesn't exist), and
 * `/password/reset/request` already refuses to reveal account existence in its response body, so
 * keying its limiter the same way would quietly reopen that leak through timing/behavior instead.
 */
fun Route.authRoutes(authService: AuthService, isDevelopment: Boolean, rateLimiter: RateLimiter? = null, rateLimitSettings: RateLimitSettings = RateLimitSettings()) {
    route("/auth") {
        post("/register") {
            val request = call.receive<RegisterRequest>()
            val user = authService.register(request)
            call.respond(HttpStatusCode.Created, ApiResponse.ok(user.toResponse()))
        }

        post("/login") {
            val clientIp = call.request.origin.remoteHost
            val allowed = rateLimiter?.tryAcquire("login", clientIp, rateLimitSettings.login) ?: true
            if (!allowed) throw TooManyRequestsException()

            val request = call.receive<LoginRequest>()
            val (_, tokens) = authService.login(request.email, request.password)
            call.respond(ApiResponse.ok(tokens))
        }

        post("/refresh") {
            val request = call.receive<RefreshRequest>()
            val tokens = authService.refresh(request.refreshToken)
            call.respond(ApiResponse.ok(tokens))
        }

        post("/logout") {
            val request = call.receive<LogoutRequest>()
            authService.logout(request.refreshToken)
            call.respond(ApiResponse.ok())
        }

        post("/password/reset/request") {
            val clientIp = call.request.origin.remoteHost
            val allowed = rateLimiter?.tryAcquire("password-reset-request", clientIp, rateLimitSettings.passwordResetRequest) ?: true
            if (!allowed) throw TooManyRequestsException()

            val request = call.receive<RequestPasswordResetRequest>()
            val rawToken = authService.requestPasswordReset(request.email)

            // Never reveal whether the email matched an account. In development,
            // the token is returned so it can be exercised without an email
            // provider wired up; in any other environment it must never leave
            // the server (it would need to be emailed instead).
            if (isDevelopment && rawToken != null) {
                call.respond(ApiResponse.ok(mapOf("resetToken" to rawToken)))
            } else {
                call.respond(ApiResponse.ok(mapOf("message" to "If that email is registered, a reset link has been sent")))
            }
        }

        post("/password/reset/confirm") {
            val request = call.receive<ConfirmPasswordResetRequest>()
            authService.confirmPasswordReset(request.token, request.newPassword)
            call.respond(ApiResponse.ok())
        }

        authenticate(AUTH_JWT) {
            get("/me") {
                val principal = call.currentUser()
                call.respond(
                    ApiResponse.ok(
                        AuthenticatedUserResponse(id = principal.userId, email = principal.email, role = principal.role),
                    ),
                )
            }

            post("/password/change") {
                val principal = call.currentUser()
                val request = call.receive<ChangePasswordRequest>()
                authService.changePassword(principal.userId, request.currentPassword, request.newPassword)
                call.respond(ApiResponse.ok())
            }
        }
    }
}
