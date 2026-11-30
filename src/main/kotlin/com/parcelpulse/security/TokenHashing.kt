package com.parcelpulse.security

import java.security.MessageDigest

/**
 * One-way hash used for refresh tokens and password-reset tokens: only the hash is
 * ever persisted, so a database read (or leak) cannot be replayed as a live token.
 * SHA-256 (not bcrypt) is appropriate here because these tokens are already
 * high-entropy random strings, not low-entropy user passwords — there is nothing
 * for a slow hash to protect against.
 */
fun sha256Hex(value: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}
