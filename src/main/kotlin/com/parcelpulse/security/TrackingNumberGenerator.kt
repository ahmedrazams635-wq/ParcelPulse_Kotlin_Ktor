package com.parcelpulse.security

import java.security.SecureRandom

/**
 * Generates shipment tracking numbers that are unique and unpredictable (see
 * [com.parcelpulse.service.ShipmentService.createShipment], which retries on the
 * (astronomically unlikely) chance of a collision against the unique index on
 * [com.parcelpulse.domain.model.Shipment.trackingNumber]).
 *
 * [ALPHABET] deliberately excludes visually ambiguous characters (0/O, 1/I) since
 * tracking numbers are meant to be read aloud and typed by customers. Random,
 * not sequential or timestamp-derived, so a tracking number can't be guessed from
 * another one — the same reasoning behind [RefreshTokenIssuer].
 */
object TrackingNumberGenerator {

    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val RANDOM_PART_LENGTH = 10
    private val secureRandom = SecureRandom()

    fun generate(): String {
        val randomPart = buildString {
            repeat(RANDOM_PART_LENGTH) { append(ALPHABET[secureRandom.nextInt(ALPHABET.length)]) }
        }
        return "PP-$randomPart"
    }
}
