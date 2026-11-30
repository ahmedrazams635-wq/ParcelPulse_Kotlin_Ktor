package com.parcelpulse.plugins

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.parcelpulse.common.ApiResponse
import com.parcelpulse.common.ForbiddenException
import com.parcelpulse.common.UnauthorizedException
import com.parcelpulse.config.JwtSettings
import com.parcelpulse.domain.model.Role
import com.parcelpulse.security.UserPrincipal
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.auth.principal
import io.ktor.server.response.respond

const val AUTH_JWT = "auth-jwt"

fun Application.configureSecurity(jwtSettings: JwtSettings) {
    install(Authentication) {
        jwt(AUTH_JWT) {
            realm = jwtSettings.realm

            verifier(
                JWT.require(Algorithm.HMAC256(jwtSettings.secret))
                    .withIssuer(jwtSettings.issuer)
                    .withAudience(jwtSettings.audience)
                    .build(),
            )

            validate { credential ->
                val userId = credential.payload.subject ?: return@validate null
                val email = credential.payload.getClaim("email")?.asString() ?: return@validate null
                val roleName = credential.payload.getClaim("role")?.asString() ?: return@validate null
                val role = runCatching { Role.valueOf(roleName) }.getOrNull() ?: return@validate null
                UserPrincipal(userId = userId, email = email, role = role)
            }

            challenge { _, _ ->
                call.respond(HttpStatusCode.Unauthorized, ApiResponse.fail("UNAUTHORIZED", "Invalid or expired access token"))
            }
        }
    }
}

/** The `jwt { validate { ... } }` block above returns [UserPrincipal] directly, so that's the type to fetch here. */
fun ApplicationCall.currentUser(): UserPrincipal =
    principal<UserPrincipal>() ?: throw UnauthorizedException()

/** Throws [ForbiddenException] unless the current user's role is one of [roles]. */
fun ApplicationCall.requireRole(vararg roles: Role): UserPrincipal {
    val user = currentUser()
    if (user.role !in roles) {
        throw ForbiddenException("This action requires one of: ${roles.joinToString()}")
    }
    return user
}
