package com.parcelpulse.testutil

import com.parcelpulse.domain.model.PasswordResetToken
import com.parcelpulse.domain.model.RefreshToken
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.User
import com.parcelpulse.repository.PasswordResetTokenRepository
import com.parcelpulse.repository.RefreshTokenRepository
import com.parcelpulse.repository.UserRepository
import com.parcelpulse.repository.UserSearchResult
import java.util.concurrent.ConcurrentHashMap

/**
 * Plain in-memory fakes, not mocks: real (if simplified) behaviour over a
 * ConcurrentHashMap, so service tests exercise real control flow (duplicate
 * detection, revocation, search filtering) without needing a running MongoDB.
 */
class InMemoryUserRepository : UserRepository {
    private val byId = ConcurrentHashMap<String, User>()

    override suspend fun insert(user: User): User {
        byId[user.id] = user
        return user
    }

    override suspend fun findById(id: String): User? = byId[id]

    override suspend fun findByEmail(email: String): User? =
        byId.values.firstOrNull { it.email.equals(email, ignoreCase = true) }

    override suspend fun existsByEmail(email: String): Boolean = findByEmail(email) != null

    override suspend fun update(user: User): Boolean {
        val existed = byId.containsKey(user.id)
        byId[user.id] = user
        return existed
    }

    override suspend fun search(
        query: String?,
        role: Role?,
        isActive: Boolean?,
        page: Int,
        pageSize: Int,
    ): UserSearchResult {
        var results = byId.values.toList()
        if (!query.isNullOrBlank()) {
            results = results.filter {
                it.email.contains(query, ignoreCase = true) || it.profile.fullName.contains(query, ignoreCase = true)
            }
        }
        role?.let { r -> results = results.filter { it.role == r } }
        isActive?.let { a -> results = results.filter { it.isActive == a } }

        val sorted = results.sortedByDescending { it.createdAtEpochMillis }
        val paged = sorted.drop((page - 1) * pageSize).take(pageSize)
        return UserSearchResult(users = paged, totalCount = sorted.size.toLong())
    }

    override suspend fun countByRole(role: Role, isActive: Boolean?): Long =
        byId.values.count { it.role == role && (isActive == null || it.isActive == isActive) }.toLong()
}

class InMemoryRefreshTokenRepository : RefreshTokenRepository {
    private val byId = ConcurrentHashMap<String, RefreshToken>()

    override suspend fun insert(token: RefreshToken): RefreshToken {
        byId[token.id] = token
        return token
    }

    override suspend fun findByTokenHash(tokenHash: String): RefreshToken? =
        byId.values.firstOrNull { it.tokenHash == tokenHash }

    override suspend fun revoke(id: String): Boolean {
        val existing = byId[id] ?: return false
        byId[id] = existing.copy(revoked = true)
        return true
    }

    override suspend fun revokeAllForUser(userId: String): Long {
        var count = 0L
        byId.values.filter { it.userId == userId && !it.revoked }.forEach {
            byId[it.id] = it.copy(revoked = true)
            count++
        }
        return count
    }
}

class InMemoryPasswordResetTokenRepository : PasswordResetTokenRepository {
    private val byId = ConcurrentHashMap<String, PasswordResetToken>()

    override suspend fun insert(token: PasswordResetToken): PasswordResetToken {
        byId[token.id] = token
        return token
    }

    override suspend fun findByTokenHash(tokenHash: String): PasswordResetToken? =
        byId.values.firstOrNull { it.tokenHash == tokenHash }

    override suspend fun markUsed(id: String): Boolean {
        val existing = byId[id] ?: return false
        byId[id] = existing.copy(used = true)
        return true
    }
}
