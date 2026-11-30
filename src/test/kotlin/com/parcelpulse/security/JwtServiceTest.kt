package com.parcelpulse.security

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.auth0.jwt.exceptions.TokenExpiredException
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.User
import com.parcelpulse.domain.model.UserProfile
import com.parcelpulse.testutil.testJwtSettings
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

private fun testUser(role: Role = Role.CUSTOMER) = User(
    email = "jane@example.com",
    passwordHash = "irrelevant-for-this-test",
    role = role,
    profile = UserProfile(fullName = "Jane Doe"),
    createdAtEpochMillis = 0,
    updatedAtEpochMillis = 0,
)

class JwtServiceTest : StringSpec({

    "generated access token carries subject, email and role claims" {
        val settings = testJwtSettings()
        val service = JwtService(settings)
        val user = testUser(role = Role.WAREHOUSE_MANAGER)

        val token = service.generateAccessToken(user)
        val decoded = JWT.decode(token)

        decoded.subject shouldBe user.id
        decoded.getClaim("email").asString() shouldBe user.email
        decoded.getClaim("role").asString() shouldBe "WAREHOUSE_MANAGER"
        decoded.issuer shouldBe settings.issuer
        decoded.audience shouldBe listOf(settings.audience)
    }

    "an expired access token fails verification" {
        val settings = testJwtSettings(accessTokenExpiryMinutes = 0)
        val service = JwtService(settings)
        val user = testUser()
        val token = service.generateAccessToken(user)

        // The access token expiry is clamped to "now", so it is already expired by
        // the time the verifier runs a moment later.
        val verifier = JWT.require(Algorithm.HMAC256(settings.secret))
            .withIssuer(settings.issuer)
            .withAudience(settings.audience)
            .build()

        shouldThrow<TokenExpiredException> {
            verifier.verify(token)
        }
    }

    "a token signed with a different secret fails verification" {
        val settings = testJwtSettings()
        val service = JwtService(settings)
        val token = service.generateAccessToken(testUser())

        val wrongSecretVerifier = JWT.require(Algorithm.HMAC256("a-completely-different-secret-value"))
            .withIssuer(settings.issuer)
            .withAudience(settings.audience)
            .build()

        shouldThrow<com.auth0.jwt.exceptions.SignatureVerificationException> {
            wrongSecretVerifier.verify(token)
        }
    }
})
