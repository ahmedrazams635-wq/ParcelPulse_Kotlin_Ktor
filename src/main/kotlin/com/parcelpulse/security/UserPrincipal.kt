package com.parcelpulse.security

import com.parcelpulse.domain.model.Role
import io.ktor.server.auth.Principal

data class UserPrincipal(
    val userId: String,
    val email: String,
    val role: Role,
) : Principal
