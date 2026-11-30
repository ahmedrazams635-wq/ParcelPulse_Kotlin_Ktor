package com.parcelpulse.repository

import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.User

data class UserSearchResult(
    val users: List<User>,
    val totalCount: Long,
)

interface UserRepository {
    suspend fun insert(user: User): User
    suspend fun findById(id: String): User?
    suspend fun findByEmail(email: String): User?
    suspend fun existsByEmail(email: String): Boolean
    suspend fun update(user: User): Boolean

    /**
     * @param query case-insensitive partial match against email or full name
     */
    suspend fun search(
        query: String?,
        role: Role?,
        isActive: Boolean?,
        page: Int,
        pageSize: Int,
    ): UserSearchResult

    /** Used by [com.parcelpulse.service.UserService]'s last-active-administrator guard and by the admin dashboard. */
    suspend fun countByRole(role: Role, isActive: Boolean? = null): Long
}
