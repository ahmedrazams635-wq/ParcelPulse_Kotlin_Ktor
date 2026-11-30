package com.parcelpulse.security

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.parcelpulse.config.JwtSettings
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.User
import java.security.SecureRandom
import java.util.Base64
import java.util.Date

private const val CLAIM_ROLE = "role"
private const val CLAIM_EMAIL = "email"

/**
 * Issues and validates short-lived JWT access tokens. Refresh tokens are handled
 * separately (see [RefreshTokenIssuer]) — they are opaque random strings, not JWTs,
 * because they only ever need to be looked up by hash in Mongo, never decoded.
 */
class JwtService(private val settings: JwtSettings) {

    private val algorithm = Algorithm.HMAC256(settings.secret)

    fun generateAccessToken(user: User): String =
        JWT.create()
            .withIssuer(settings.issuer)
            .withAudience(settings.audience)
            .withSubject(user.id)
            .withClaim(CLAIM_EMAIL, user.email)
            .withClaim(CLAIM_ROLE, user.role.name)
            .withIssuedAt(Date())
            .withExpiresAt(Date(System.currentTimeMillis() + settings.accessTokenExpiryMinutes * 60_000))
            .sign(algorithm)

    fun accessTokenExpirySeconds(): Long = settings.accessTokenExpiryMinutes * 60
    fun refreshTokenExpirySeconds(): Long = settings.refreshTokenExpiryDays * 24 * 60 * 60
}

data class JwtPrincipalData(val userId: String, val email: String, val role: Role)

/** Generates and hashes opaque refresh-token strings. */
object RefreshTokenIssuer {

    private val secureRandom = SecureRandom()

    fun generate(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
