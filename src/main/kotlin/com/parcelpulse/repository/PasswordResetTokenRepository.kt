package com.parcelpulse.repository

import com.parcelpulse.domain.model.PasswordResetToken

interface PasswordResetTokenRepository {
    suspend fun insert(token: PasswordResetToken): PasswordResetToken
    suspend fun findByTokenHash(tokenHash: String): PasswordResetToken?
    suspend fun markUsed(id: String): Boolean
}
