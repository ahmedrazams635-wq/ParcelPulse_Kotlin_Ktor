package com.parcelpulse.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class Role {
    ADMINISTRATOR,
    WAREHOUSE_MANAGER,
    DELIVERY_AGENT,
    CUSTOMER;

    companion object {
        /** Roles that may only be assigned by an administrator, never by self-registration. */
        val PRIVILEGED: Set<Role> = setOf(ADMINISTRATOR, WAREHOUSE_MANAGER, DELIVERY_AGENT)
    }
}
