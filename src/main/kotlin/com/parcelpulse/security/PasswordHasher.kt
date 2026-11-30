package com.parcelpulse.security

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mindrot.jbcrypt.BCrypt

/**
 * BCrypt is intentionally slow (that's what makes it resistant to brute-forcing),
 * which makes it a blocking, CPU-bound call. Running it on [Dispatchers.Default]
 * keeps it off the IO-bound threads Ktor uses to serve requests.
 */
object PasswordHasher {

    private const val BCRYPT_COST = 12

    suspend fun hash(plainPassword: String): String = withContext(Dispatchers.Default) {
        BCrypt.hashpw(plainPassword, BCrypt.gensalt(BCRYPT_COST))
    }

    suspend fun verify(plainPassword: String, hash: String): Boolean = withContext(Dispatchers.Default) {
        try {
            BCrypt.checkpw(plainPassword, hash)
        } catch (e: IllegalArgumentException) {
            // Malformed stored hash — treat as a non-match rather than propagating.
            false
        }
    }
}
