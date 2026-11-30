package com.parcelpulse.repository

import com.mongodb.client.model.Filters
import com.mongodb.client.model.Sorts
import com.mongodb.kotlin.coroutine.client.MongoDatabase
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.User
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.toList
import org.bson.conversions.Bson

class MongoUserRepository(database: MongoDatabase) : UserRepository {

    private val collection = database.getCollection<User>("users")

    override suspend fun insert(user: User): User {
        collection.insertOne(user)
        return user
    }

    override suspend fun findById(id: String): User? =
        collection.find(Filters.eq("_id", id)).firstOrNull()

    override suspend fun findByEmail(email: String): User? =
        collection.find(Filters.eq("email", email.lowercase())).firstOrNull()

    override suspend fun existsByEmail(email: String): Boolean =
        findByEmail(email) != null

    override suspend fun update(user: User): Boolean {
        val result = collection.replaceOne(Filters.eq("_id", user.id), user)
        return result.modifiedCount > 0
    }

    override suspend fun search(
        query: String?,
        role: Role?,
        isActive: Boolean?,
        page: Int,
        pageSize: Int,
    ): UserSearchResult {
        val filters = mutableListOf<Bson>()

        if (!query.isNullOrBlank()) {
            // Regex.escape neutralizes any regex metacharacters in user input so search
            // text can't be used to build an expensive/malicious pattern (ReDoS-style input).
            val escaped = Regex.escape(query.trim())
            filters += Filters.or(
                Filters.regex("email", escaped, "i"),
                Filters.regex("profile.fullName", escaped, "i"),
            )
        }
        role?.let { filters += Filters.eq("role", it.name) }
        isActive?.let { filters += Filters.eq("isActive", it) }

        val filter: Bson = if (filters.isEmpty()) Filters.empty() else Filters.and(filters)

        val totalCount = collection.countDocuments(filter)
        val users = collection.find(filter)
            .sort(Sorts.descending("createdAtEpochMillis"))
            .skip((page - 1) * pageSize)
            .limit(pageSize)
            .toList()

        return UserSearchResult(users = users, totalCount = totalCount)
    }

    override suspend fun countByRole(role: Role, isActive: Boolean?): Long {
        val filters = mutableListOf<Bson>(Filters.eq("role", role.name))
        isActive?.let { filters += Filters.eq("isActive", it) }
        return collection.countDocuments(Filters.and(filters))
    }
}
