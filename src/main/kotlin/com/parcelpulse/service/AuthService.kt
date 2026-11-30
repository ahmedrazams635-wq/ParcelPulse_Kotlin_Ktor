package com.parcelpulse.service

import com.parcelpulse.api.dto.AuthTokensResponse
import com.parcelpulse.api.dto.RegisterRequest
import com.parcelpulse.common.ConflictException
import com.parcelpulse.common.ForbiddenException
import com.parcelpulse.common.InvalidCredentialsException
import com.parcelpulse.common.NotFoundException
import com.parcelpulse.common.UnauthorizedException
import com.parcelpulse.domain.model.PasswordResetToken
import com.parcelpulse.domain.model.RefreshToken
import com.parcelpulse.domain.model.Role
import com.parcelpulse.domain.model.User
import com.parcelpulse.domain.model.UserProfile
import com.parcelpulse.repository.PasswordResetTokenRepository
import com.parcelpulse.repository.RefreshTokenRepository
import com.parcelpulse.repository.UserRepository
import com.parcelpulse.security.JwtService
import com.parcelpulse.security.PasswordHasher
import com.parcelpulse.security.RefreshTokenIssuer
import com.parcelpulse.security.sha256Hex

/**
 * Minimum time a password-reset token stays valid for. Kept short because the
 * token, once issued, is as powerful as the password itself.
 */
private const val PASSWORD_RESET_TOKEN_TTL_MINUTES = 30L

class AuthService(
    private val userRepository: UserRepository,
    private val refreshTokenRepository: RefreshTokenRepository,
    private val passwordResetTokenRepository: PasswordResetTokenRepository,
    private val jwtService: JwtService,
) {
    /** Public self-registration always creates a CUSTOMER — privileged roles go through [UserService.createPrivilegedUser]. */
    suspend fun register(request: RegisterRequest): User {
        val normalizedEmail = request.email.trim().lowercase()
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw ConflictException("An account with this email already exists")
        }

        val now = System.currentTimeMillis()
        val user = User(
            email = normalizedEmail,
            passwordHash = PasswordHasher.hash(request.password),
            role = Role.CUSTOMER,
            profile = UserProfile(
                fullName = request.fullName.trim(),
                phoneNumber = request.phoneNumber?.trim(),
                address = request.address?.trim(),
            ),
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        )

        return userRepository.insert(user)
    }

    suspend fun login(email: String, password: String): Pair<User, AuthTokensResponse> {
        val user = userRepository.findByEmail(email.trim().lowercase())
            ?: throw InvalidCredentialsException()

        if (!PasswordHasher.verify(password, user.passwordHash)) {
            throw InvalidCredentialsException()
        }
        if (!user.isActive) {
            throw ForbiddenException("This account has been deactivated")
        }

        return user to issueTokens(user)
    }

    suspend fun refresh(refreshTokenPlain: String): AuthTokensResponse {
        val tokenHash = sha256Hex(refreshTokenPlain)
        val stored = refreshTokenRepository.findByTokenHash(tokenHash)
            ?: throw UnauthorizedException("Invalid refresh token")

        if (stored.revoked || stored.expiresAtEpochMillis < System.currentTimeMillis()) {
            throw UnauthorizedException("Refresh token is no longer valid")
        }

        val user = userRepository.findById(stored.userId) ?: throw UnauthorizedException("Invalid refresh token")
        if (!user.isActive) {
            throw ForbiddenException("This account has been deactivated")
        }

        // Rotate: revoke the used refresh token and issue a brand-new pair. If this
        // token is ever presented again, it's a replay — the revoked check above
        // already guards that.
        refreshTokenRepository.revoke(stored.id)
        return issueTokens(user)
    }

    suspend fun logout(refreshTokenPlain: String) {
        val tokenHash = sha256Hex(refreshTokenPlain)
        val stored = refreshTokenRepository.findByTokenHash(tokenHash) ?: return
        refreshTokenRepository.revoke(stored.id)
    }

    suspend fun changePassword(userId: String, currentPassword: String, newPassword: String) {
        val user = userRepository.findById(userId) ?: throw NotFoundException("User not found")

        if (!PasswordHasher.verify(currentPassword, user.passwordHash)) {
            throw InvalidCredentialsException("Current password is incorrect")
        }

        val updated = user.copy(
            passwordHash = PasswordHasher.hash(newPassword),
            updatedAtEpochMillis = System.currentTimeMillis(),
        )
        userRepository.update(updated)

        // Changing a password invalidates every existing session, not just the current one.
        refreshTokenRepository.revokeAllForUser(userId)
    }

    /**
     * Returns the raw token only to the caller (never persisted or logged) so it can be
     * emailed/displayed. If the email doesn't match an account, this still returns
     * successfully with no token — callers must not reveal whether an account exists.
     */
    suspend fun requestPasswordReset(email: String): String? {
        val user = userRepository.findByEmail(email.trim().lowercase()) ?: return null

        val rawToken = RefreshTokenIssuer.generate()
        val now = System.currentTimeMillis()
        passwordResetTokenRepository.insert(
            PasswordResetToken(
                userId = user.id,
                tokenHash = sha256Hex(rawToken),
                expiresAtEpochMillis = now + PASSWORD_RESET_TOKEN_TTL_MINUTES * 60_000,
                createdAtEpochMillis = now,
            ),
        )
        return rawToken
    }

    suspend fun confirmPasswordReset(rawToken: String, newPassword: String) {
        val tokenHash = sha256Hex(rawToken)
        val stored = passwordResetTokenRepository.findByTokenHash(tokenHash)
            ?: throw UnauthorizedException("Invalid or expired reset token")

        if (stored.used || stored.expiresAtEpochMillis < System.currentTimeMillis()) {
            throw UnauthorizedException("Invalid or expired reset token")
        }

        val user = userRepository.findById(stored.userId) ?: throw NotFoundException("User not found")
        val updated = user.copy(
            passwordHash = PasswordHasher.hash(newPassword),
            updatedAtEpochMillis = System.currentTimeMillis(),
        )
        userRepository.update(updated)
        passwordResetTokenRepository.markUsed(stored.id)
        refreshTokenRepository.revokeAllForUser(user.id)
    }

    private suspend fun issueTokens(user: User): AuthTokensResponse {
        val accessToken = jwtService.generateAccessToken(user)
        val rawRefreshToken = RefreshTokenIssuer.generate()
        val now = System.currentTimeMillis()

        refreshTokenRepository.insert(
            RefreshToken(
                userId = user.id,
                tokenHash = sha256Hex(rawRefreshToken),
                expiresAtEpochMillis = now + jwtService.refreshTokenExpirySeconds() * 1000,
                createdAtEpochMillis = now,
            ),
        )

        return AuthTokensResponse(
            accessToken = accessToken,
            refreshToken = rawRefreshToken,
            expiresInSeconds = jwtService.accessTokenExpirySeconds(),
        )
    }
}
