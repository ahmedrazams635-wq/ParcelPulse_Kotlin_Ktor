package com.parcelpulse.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.bson.types.ObjectId

/**
 * The `refresh_tokens` collection. Backs login-session revocation ("logout") without
 * requiring Redis: only [tokenHash] (a SHA-256 digest of the actual refresh token) is
 * stored, never the raw token, so a leaked database cannot be used to forge sessions.
 */
@Serializable
data class RefreshToken(
    @SerialName("_id") val id: String = ObjectId().toHexString(),
    val userId: String,
    val tokenHash: String,
    val expiresAtEpochMillis: Long,
    val revoked: Boolean = false,
    val createdAtEpochMillis: Long,
)
