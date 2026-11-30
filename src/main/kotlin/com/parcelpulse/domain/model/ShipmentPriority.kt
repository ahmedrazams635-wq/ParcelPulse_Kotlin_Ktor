package com.parcelpulse.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class ShipmentPriority {
    STANDARD,
    EXPRESS,
    URGENT,
}
