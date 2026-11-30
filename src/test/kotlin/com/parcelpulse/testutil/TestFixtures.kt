package com.parcelpulse.testutil

import com.parcelpulse.config.JwtSettings

fun testJwtSettings(
    accessTokenExpiryMinutes: Long = 15,
    refreshTokenExpiryDays: Long = 30,
) = JwtSettings(
    secret = "test-secret-only-used-in-unit-tests-not-for-real-use",
    issuer = "parcelpulse-test",
    audience = "parcelpulse-test-clients",
    realm = "ParcelPulse Test",
    accessTokenExpiryMinutes = accessTokenExpiryMinutes,
    refreshTokenExpiryDays = refreshTokenExpiryDays,
)
