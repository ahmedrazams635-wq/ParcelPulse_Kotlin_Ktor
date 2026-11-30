package com.parcelpulse.domain.model

import kotlinx.serialization.Serializable

/**
 * Sender/recipient details for a shipment. Embedded directly on [Shipment] — a
 * contact never exists independently of the shipment it was given for.
 */
@Serializable
data class ContactInfo(
    val name: String,
    val phoneNumber: String,
    val address: String,
)
