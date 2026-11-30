package com.parcelpulse.repository

import com.parcelpulse.domain.model.RefreshToken

interface RefreshTokenRepository {
    suspend fun insert(token: RefreshToken): RefreshToken
    suspend fun findByTokenHash(tokenHash: String): RefreshToken?
    suspend fun revoke(id: String): Boolean
    suspend fun revokeAllForUser(userId: String): Long
}
