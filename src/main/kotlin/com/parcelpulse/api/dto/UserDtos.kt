package com.parcelpulse.api.dto

import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.User
import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
data class UserResponse(
    val id: String,
    val email: String,
    val role: Role,
    val isActive: Boolean,
    val fullName: String,
    val phoneNumber: String? = null,
    val address: String? = null,
    val createdAt: String,
    val updatedAt: String,
)

fun User.toResponse(): UserResponse = UserResponse(
    id = id,
    email = email,
    role = role,
    isActive = isActive,
    fullName = profile.fullName,
    phoneNumber = profile.phoneNumber,
    address = profile.address,
    createdAt = Instant.ofEpochMilli(createdAtEpochMillis).toString(),
    updatedAt = Instant.ofEpochMilli(updatedAtEpochMillis).toString(),
)

@Serializable
data class UpdateProfileRequest(
    val fullName: String? = null,
    val phoneNumber: String? = null,
    val address: String? = null,
)

@Serializable
data class CreatePrivilegedUserRequest(
    val email: String,
    val password: String,
    val fullName: String,
    val role: Role,
    val phoneNumber: String? = null,
    val address: String? = null,
)

@Serializable
data class UpdateUserRoleRequest(
    val role: Role,
)
