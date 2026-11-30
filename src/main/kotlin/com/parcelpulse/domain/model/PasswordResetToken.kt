package com.parcelpulse.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.bson.types.ObjectId

/**
 * The `password_reset_tokens` collection. Only [tokenHash] (SHA-256 of the raw token
 * that would be emailed/shown to the user) is stored, and each token is single-use
 * ([used]) and time-boxed ([expiresAtEpochMillis]).
 */
@Serializable
data class PasswordResetToken(
    @SerialName("_id") val id: String = ObjectId().toHexString(),
    val userId: String,
    val tokenHash: String,
    val expiresAtEpochMillis: Long,
    val used: Boolean = false,
    val createdAtEpochMillis: Long,
)
