package com.parcelpulse.repository

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Updates
import com.mongodb.kotlin.coroutine.client.MongoDatabase
import com.parcelpulse.domain.model.RefreshToken
import kotlinx.coroutines.flow.firstOrNull

/**
 * No Mongo TTL index here: [RefreshToken.expiresAtEpochMillis] is a plain Long,
 * not a BSON Date, so it can't drive automatic expiry. Expiry is checked by the
 * caller ([com.parcelpulse.service.AuthService]) on every use. A periodic cleanup
 * job for long-expired rows is a reasonable future addition, not required for
 * correctness.
 */
class MongoRefreshTokenRepository(database: MongoDatabase) : RefreshTokenRepository {

    private val collection = database.getCollection<RefreshToken>("refresh_tokens")

    override suspend fun insert(token: RefreshToken): RefreshToken {
        collection.insertOne(token)
        return token
    }

    override suspend fun findByTokenHash(tokenHash: String): RefreshToken? =
        collection.find(Filters.eq("tokenHash", tokenHash)).firstOrNull()

    override suspend fun revoke(id: String): Boolean {
        val result = collection.updateOne(Filters.eq("_id", id), Updates.set("revoked", true))
        return result.modifiedCount > 0
    }

    override suspend fun revokeAllForUser(userId: String): Long {
        val result = collection.updateMany(
            Filters.and(Filters.eq("userId", userId), Filters.eq("revoked", false)),
            Updates.set("revoked", true),
        )
        return result.modifiedCount
    }
}
