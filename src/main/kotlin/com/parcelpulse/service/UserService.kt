package com.parcelpulse.service

import com.parcelpulse.api.dto.CreatePrivilegedUserRequest
import com.parcelpulse.api.dto.UpdateProfileRequest
import com.parcelpulse.common.ConflictException
import com.parcelpulse.common.ForbiddenException
import com.parcelpulse.common.NotFoundException
import com.parcelpulse.common.ValidationException
import com.parcelpulse.domain.model.AuditLog
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.User
import com.parcelpulse.domain.model.UserProfile
import com.parcelpulse.repository.AuditLogRepository
import com.parcelpulse.repository.RefreshTokenRepository
import com.parcelpulse.repository.UserRepository
import com.parcelpulse.repository.UserSearchResult
import com.parcelpulse.security.PasswordHasher
import org.bson.types.ObjectId

class UserService(
    private val userRepository: UserRepository,
    private val refreshTokenRepository: RefreshTokenRepository,
    private val auditLogRepository: AuditLogRepository? = null,
) {

    /** No-op when [auditLogRepository] is null (true for every pre-Phase-9 test fixture). */
    private suspend fun audit(actor: User, action: String, targetType: String, targetId: String, metadata: Map<String, String> = emptyMap()) {
        auditLogRepository?.insert(
            AuditLog(
                id = ObjectId().toHexString(),
                actorUserId = actor.id,
                actorEmail = actor.email,
                action = action,
                targetType = targetType,
                targetId = targetId,
                metadata = metadata,
                atEpochMillis = System.currentTimeMillis(),
            ),
        )
    }

    /**
     * Phase 9 guard: a *different* administrator deactivating or demoting the very last other
     * active administrator would leave the platform with zero admins and no way to recover
     * without direct database access. The pre-existing self-lockout check
     * (`targetUserId == actingAdminId`) only covers an admin acting on themselves — this covers
     * the gap. Checked against the pre-mutation count, before [target] is actually changed.
     */
    private suspend fun assertNotLastActiveAdministrator(target: User) {
        if (target.role != Role.ADMINISTRATOR || !target.isActive) return
        val activeAdminCount = userRepository.countByRole(Role.ADMINISTRATOR, isActive = true)
        if (activeAdminCount <= 1) {
            throw ValidationException("Cannot disable or demote the last active administrator")
        }
    }

    suspend fun getById(userId: String): User =
        userRepository.findById(userId) ?: throw NotFoundException("User not found")

    suspend fun updateOwnProfile(userId: String, request: UpdateProfileRequest): User {
        val user = getById(userId)
        val updated = user.copy(
            profile = user.profile.copy(
                fullName = request.fullName?.trim() ?: user.profile.fullName,
                phoneNumber = request.phoneNumber?.trim() ?: user.profile.phoneNumber,
                address = request.address?.trim() ?: user.profile.address,
            ),
            updatedAtEpochMillis = System.currentTimeMillis(),
        )
        userRepository.update(updated)
        return updated
    }

    suspend fun search(query: String?, role: Role?, isActive: Boolean?, page: Int, pageSize: Int): UserSearchResult {
        val safePage = page.coerceAtLeast(1)
        val safePageSize = pageSize.coerceIn(1, 100)
        return userRepository.search(query, role, isActive, safePage, safePageSize)
    }

    /**
     * Admin-only: creates an account with a role other than CUSTOMER (ADMINISTRATOR,
     * WAREHOUSE_MANAGER, DELIVERY_AGENT). [actor] is optional and trailing so every pre-Phase-9
     * single-argument call site (including the existing test) keeps compiling; when present,
     * the creation is audit-logged.
     */
    suspend fun createPrivilegedUser(request: CreatePrivilegedUserRequest, actor: User? = null): User {
        val normalizedEmail = request.email.trim().lowercase()
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw ConflictException("An account with this email already exists")
        }

        val now = System.currentTimeMillis()
        val user = User(
            email = normalizedEmail,
            passwordHash = PasswordHasher.hash(request.password),
            role = request.role,
            profile = UserProfile(
                fullName = request.fullName.trim(),
                phoneNumber = request.phoneNumber?.trim(),
                address = request.address?.trim(),
            ),
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )
        val saved = userRepository.insert(user)
        actor?.let { audit(it, "USER_CREATED", "User", saved.id, mapOf("role" to saved.role.name)) }
        return saved
    }

    suspend fun setActive(targetUserId: String, actingAdminId: String, isActive: Boolean, actor: User? = null): User {
        if (targetUserId == actingAdminId && !isActive) {
            throw ForbiddenException("An administrator cannot deactivate their own account")
        }

        val user = getById(targetUserId)
        if (!isActive) {
            assertNotLastActiveAdministrator(user)
        }
        val updated = user.copy(isActive = isActive, updatedAtEpochMillis = System.currentTimeMillis())
        userRepository.update(updated)

        if (!isActive) {
            // Deactivation must end any session that's already in progress, not just block new logins.
            refreshTokenRepository.revokeAllForUser(targetUserId)
        }
        actor?.let {
            audit(
                it,
                if (isActive) "USER_ACTIVATED" else "USER_DEACTIVATED",
                "User",
                targetUserId,
            )
        }
        return updated
    }

    suspend fun assignRole(targetUserId: String, actingAdminId: String, newRole: Role, actor: User? = null): User {
        if (targetUserId == actingAdminId) {
            throw ForbiddenException("Use another administrator account to change your own role")
        }

        val user = getById(targetUserId)
        if (newRole != Role.ADMINISTRATOR) {
            assertNotLastActiveAdministrator(user)
        }
        val updated = user.copy(role = newRole, updatedAtEpochMillis = System.currentTimeMillis())
        userRepository.update(updated)
        actor?.let { audit(it, "USER_ROLE_CHANGED", "User", targetUserId, mapOf("previousRole" to user.role.name, "newRole" to newRole.name)) }
        return updated
    }
}
