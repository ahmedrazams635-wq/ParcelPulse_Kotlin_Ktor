package com.parcelpulse.domain.model

import kotlinx.serialization.Serializable

/**
 * Embedded inside [User] rather than kept in its own collection — Mongo has no
 * need for a relational foreign key here, and a profile never exists without
 * its user.
 */
@Serializable
data class UserProfile(
    val fullName: String,
    val phoneNumber: String? = null,
    val address: String? = null,
)
