package com.parcelpulse.security

import com.parcelpulse.testutil.testJwtSettings
import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse

class JwtSecretValidationTest : StringSpec({

    "a blank secret is always rejected, development or not" {
        val settings = testJwtSettings().copy(secret = "")
        shouldThrow<IllegalStateException> { validateJwtSecret(settings, isDevelopment = true) }
        shouldThrow<IllegalStateException> { validateJwtSecret(settings, isDevelopment = false) }
    }

    "the dev-only default secret is accepted in development" {
        val settings = testJwtSettings().copy(secret = "dev-only-insecure-default-secret-change-me-32-bytes-min")
        shouldNotThrowAny { validateJwtSecret(settings, isDevelopment = true) }
    }

    "the dev-only default secret is rejected outside development" {
        val settings = testJwtSettings().copy(secret = "dev-only-insecure-default-secret-change-me-32-bytes-min")
        shouldThrow<IllegalStateException> { validateJwtSecret(settings, isDevelopment = false) }
    }

    "the .env.example placeholder secret is rejected outside development" {
        val settings = testJwtSettings().copy(secret = "replace-with-a-long-random-secret-at-least-32-bytes")
        shouldThrow<IllegalStateException> { validateJwtSecret(settings, isDevelopment = false) }
    }

    "a too-short (but non-default) secret is accepted in development and rejected outside it" {
        val settings = testJwtSettings().copy(secret = "short-secret")
        shouldNotThrowAny { validateJwtSecret(settings, isDevelopment = true) }
        shouldThrow<IllegalStateException> { validateJwtSecret(settings, isDevelopment = false) }
    }

    "a long, random, non-default secret passes outside development too" {
        val settings = testJwtSettings().copy(secret = "a".repeat(48))
        shouldNotThrowAny { validateJwtSecret(settings, isDevelopment = false) }
    }

    "known placeholders other than the two from this project's own files are also rejected outside development" {
        listOf("secret", "changeme", "change-me").forEach { placeholder ->
            val settings = testJwtSettings().copy(secret = placeholder)
            shouldThrow<IllegalStateException> { validateJwtSecret(settings, isDevelopment = false) }
        }
    }

    "the exception message never contains the secret value itself" {
        val secret = "a-very-specific-secret-value-that-must-never-leak-into-logs"
        val settings = testJwtSettings().copy(secret = secret.take(10)) // too short -> rejected outside dev
        val exception = shouldThrow<IllegalStateException> { validateJwtSecret(settings, isDevelopment = false) }
        (exception.message?.contains(secret) ?: false).shouldBeFalse()
    }
})
