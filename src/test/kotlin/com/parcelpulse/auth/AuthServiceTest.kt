package com.parcelpulse.auth

import com.parcelpulse.api.dto.RegisterRequest
import com.parcelpulse.common.ConflictException
import com.parcelpulse.common.ForbiddenException
import com.parcelpulse.common.InvalidCredentialsException
import com.parcelpulse.common.UnauthorizedException
import com.parcelpulse.domain.model.Role
import com.parcelpulse.security.JwtService
import com.parcelpulse.security.PasswordHasher
import com.parcelpulse.service.AuthService
import com.parcelpulse.testutil.InMemoryPasswordResetTokenRepository
import com.parcelpulse.testutil.InMemoryRefreshTokenRepository
import com.parcelpulse.testutil.InMemoryUserRepository
import com.parcelpulse.testutil.testJwtSettings
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

private fun registerRequest(email: String = "new.customer@example.com") = RegisterRequest(
    email = email,
    password = "StrongPass1",
    fullName = "New Customer",
)

class AuthServiceTest : StringSpec({

    fun newService(): AuthService {
        val users = InMemoryUserRepository()
        val refreshTokens = InMemoryRefreshTokenRepository()
        val resetTokens = InMemoryPasswordResetTokenRepository()
        val jwt = JwtService(testJwtSettings())
        return AuthService(users, refreshTokens, resetTokens, jwt)
    }

    "registration always creates a CUSTOMER, regardless of request" {
        val service = newService()
        val user = service.register(registerRequest())
        user.role shouldBe Role.CUSTOMER
        user.isActive shouldBe true
    }

    "registration lower-cases the stored email" {
        val service = newService()
        val user = service.register(registerRequest(email = "Mixed.Case@Example.com"))
        user.email shouldBe "mixed.case@example.com"
    }

    "registering a second account with the same email is rejected" {
        val service = newService()
        service.register(registerRequest())

        shouldThrow<ConflictException> {
            service.register(registerRequest())
        }
    }

    "registering the same email with different casing is still a duplicate" {
        val service = newService()
        service.register(registerRequest(email = "same@example.com"))

        shouldThrow<ConflictException> {
            service.register(registerRequest(email = "SAME@EXAMPLE.COM"))
        }
    }

    "login with correct credentials returns an access and refresh token" {
        val service = newService()
        service.register(registerRequest())

        val (user, tokens) = service.login("new.customer@example.com", "StrongPass1")
        user.email shouldBe "new.customer@example.com"
        tokens.accessToken.isBlank() shouldBe false
        tokens.refreshToken.isBlank() shouldBe false
        tokens.tokenType shouldBe "Bearer"
    }

    "login with a wrong password is rejected without revealing which part was wrong" {
        val service = newService()
        service.register(registerRequest())

        shouldThrow<InvalidCredentialsException> {
            service.login("new.customer@example.com", "WrongPassword1")
        }
    }

    "login with an unknown email is rejected the same way as a wrong password" {
        val service = newService()

        shouldThrow<InvalidCredentialsException> {
            service.login("nobody@example.com", "whatever1")
        }
    }

    "a deactivated user cannot log in even with the correct password" {
        val users = InMemoryUserRepository()
        val refreshTokens = InMemoryRefreshTokenRepository()
        val resetTokens = InMemoryPasswordResetTokenRepository()
        val jwt = JwtService(testJwtSettings())
        val service = AuthService(users, refreshTokens, resetTokens, jwt)

        val user = service.register(registerRequest())
        users.update(user.copy(isActive = false))

        shouldThrow<ForbiddenException> {
            service.login("new.customer@example.com", "StrongPass1")
        }
    }

    "refresh issues a new token pair and revokes the old refresh token (rotation)" {
        val service = newService()
        service.register(registerRequest())
        val (_, firstTokens) = service.login("new.customer@example.com", "StrongPass1")

        val secondTokens = service.refresh(firstTokens.refreshToken)
        secondTokens.refreshToken shouldNotBe firstTokens.refreshToken

        // The rotated-out token must no longer work — replay is rejected, not silently allowed.
        shouldThrow<UnauthorizedException> {
            service.refresh(firstTokens.refreshToken)
        }
    }

    "logout revokes the refresh token so it can no longer be refreshed" {
        val service = newService()
        service.register(registerRequest())
        val (_, tokens) = service.login("new.customer@example.com", "StrongPass1")

        service.logout(tokens.refreshToken)

        shouldThrow<UnauthorizedException> {
            service.refresh(tokens.refreshToken)
        }
    }

    "logging out an unknown refresh token is a no-op, not an error" {
        val service = newService()
        service.logout("some-token-that-was-never-issued")
    }

    "changing password invalidates existing sessions" {
        val service = newService()
        val user = service.register(registerRequest())
        val (_, tokens) = service.login("new.customer@example.com", "StrongPass1")

        service.changePassword(user.id, "StrongPass1", "EvenStronger2")

        shouldThrow<UnauthorizedException> {
            service.refresh(tokens.refreshToken)
        }

        // And the new password actually works for a fresh login.
        val (_, newTokens) = service.login("new.customer@example.com", "EvenStronger2")
        newTokens.accessToken.isBlank() shouldBe false
    }

    "changing password with the wrong current password is rejected" {
        val service = newService()
        val user = service.register(registerRequest())

        shouldThrow<InvalidCredentialsException> {
            service.changePassword(user.id, "NotTheRealPassword1", "EvenStronger2")
        }
    }

    "requesting a password reset for an unknown email returns null without error" {
        val service = newService()
        service.requestPasswordReset("nobody@example.com").shouldBeNull()
    }

    "the full password reset flow: request, confirm, then login with the new password" {
        val service = newService()
        service.register(registerRequest())

        val rawToken = service.requestPasswordReset("new.customer@example.com")
        rawToken.shouldNotBeNull()

        service.confirmPasswordReset(rawToken, "BrandNewPass9")

        val (_, tokens) = service.login("new.customer@example.com", "BrandNewPass9")
        tokens.accessToken.isBlank() shouldBe false

        // Old password no longer works.
        shouldThrow<InvalidCredentialsException> {
            service.login("new.customer@example.com", "StrongPass1")
        }
    }

    "a password reset token can only be used once" {
        val service = newService()
        service.register(registerRequest())
        val rawToken = service.requestPasswordReset("new.customer@example.com")!!

        service.confirmPasswordReset(rawToken, "FirstNewPass9")

        shouldThrow<UnauthorizedException> {
            service.confirmPasswordReset(rawToken, "SecondNewPass9")
        }
    }

    "confirming a password reset with a bogus token is rejected" {
        val service = newService()

        shouldThrow<UnauthorizedException> {
            service.confirmPasswordReset("this-token-does-not-exist", "WhateverPass9")
        }
    }
})
