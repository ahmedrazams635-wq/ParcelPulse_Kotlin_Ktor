package com.parcelpulse.repository

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Updates
import com.mongodb.kotlin.coroutine.client.MongoDatabase
import com.parcelpulse.domain.model.PasswordResetToken
import kotlinx.coroutines.flow.firstOrNull

class MongoPasswordResetTokenRepository(database: MongoDatabase) : PasswordResetTokenRepository {

    private val collection = database.getCollection<PasswordResetToken>("password_reset_tokens")

    override suspend fun insert(token: PasswordResetToken): PasswordResetToken {
        collection.insertOne(token)
        return token
    }

    override suspend fun findByTokenHash(tokenHash: String): PasswordResetToken? =
        collection.find(Filters.eq("tokenHash", tokenHash)).firstOrNull()

    override suspend fun markUsed(id: String): Boolean {
        val result = collection.updateOne(Filters.eq("_id", id), Updates.set("used", true))
        return result.modifiedCount > 0
    }
}
