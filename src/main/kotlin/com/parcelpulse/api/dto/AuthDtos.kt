package com.parcelpulse.api.dto

import com.parcelpulse.domain.model.Role
import kotlinx.serialization.Serializable

@Serializable
data class RegisterRequest(
    val email: String,
    val password: String,
    val fullName: String,
    val phoneNumber: String? = null,
    val address: String? = null,
)

@Serializable
data class LoginRequest(
    val email: String,
    val password: String,
)

@Serializable
data class RefreshRequest(
    val refreshToken: String,
)

@Serializable
data class LogoutRequest(
    val refreshToken: String,
)

@Serializable
data class ChangePasswordRequest(
    val currentPassword: String,
    val newPassword: String,
)

@Serializable
data class RequestPasswordResetRequest(
    val email: String,
)

@Serializable
data class ConfirmPasswordResetRequest(
    val token: String,
    val newPassword: String,
)

@Serializable
data class AuthTokensResponse(
    val accessToken: String,
    val refreshToken: String,
    val tokenType: String = "Bearer",
    val expiresInSeconds: Long,
)

@Serializable
data class AuthenticatedUserResponse(
    val id: String,
    val email: String,
    val role: Role,
)
