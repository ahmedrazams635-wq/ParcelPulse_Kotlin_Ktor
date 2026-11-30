package com.parcelpulse.security

import com.parcelpulse.config.JwtSettings

/**
 * The JWT-default-secret issue carried forward from Conversation 1 (see PROJECT_STATUS.md).
 * `application.conf`'s dev-only default secret must never reach a non-development deployment —
 * previously the app simply booted with whatever secret it was given, default or not.
 *
 * [validateJwtSecret] is called once, at startup, right after config is loaded and before a
 * single [JwtService] is constructed (see `Application.module()`). It throws
 * [IllegalStateException] — an unchecked, un-mapped-to-HTTP failure that is deliberately allowed
 * to propagate out of `module()` and crash the process at boot. A production deployment with a
 * bad secret should refuse to come up at all, not come up and silently sign tokens with it.
 *
 * Never logs [JwtSettings.secret] itself, in either the pass or the fail case.
 */
private const val MIN_SECRET_LENGTH_BYTES = 32

/** Known placeholder values that must never be used outside local development. */
private val KNOWN_INSECURE_DEFAULTS = setOf(
    "dev-only-insecure-default-secret-change-me-32-bytes-min",
    "replace-with-a-long-random-secret-at-least-32-bytes",
    "secret",
    "changeme",
    "change-me",
)

fun validateJwtSecret(settings: JwtSettings, isDevelopment: Boolean) {
    val secret = settings.secret

    if (secret.isBlank()) {
        throw IllegalStateException(
            "JWT signing secret is missing. Set JWT_SECRET (see .env.example) before starting the app.",
        )
    }

    val isKnownDefault = secret in KNOWN_INSECURE_DEFAULTS
    val isTooShort = secret.toByteArray(Charsets.UTF_8).size < MIN_SECRET_LENGTH_BYTES

    if (!isDevelopment) {
        if (isKnownDefault) {
            throw IllegalStateException(
                "JWT_SECRET is still set to a known placeholder/default value. Generate a real " +
                    "secret (e.g. `openssl rand -base64 48`) and set JWT_SECRET before starting " +
                    "outside development.",
            )
        }
        if (isTooShort) {
            throw IllegalStateException(
                "JWT_SECRET is shorter than $MIN_SECRET_LENGTH_BYTES bytes. Generate a longer " +
                    "random secret before starting outside development.",
            )
        }
    }
    // In development, a short/default secret is allowed so the app can boot with zero setup —
    // but it is still rejected the moment KTOR_DEVELOPMENT is not true, which is what actually
    // matters: nobody can accidentally ship the default to a real environment.
}
