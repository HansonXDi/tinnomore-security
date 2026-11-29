package com.tinnomore.data.account

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Platform PBKDF2 avoids a new dependency. Call expensive functions off the main thread. */
object PasswordHasher {
    private const val PREFIX = "pbkdf2-sha256"
    private const val ITERATIONS = 600_000
    private val random = SecureRandom()

    fun hash(password: String): String {
        require(password.length <= 128)
        val salt = ByteArray(16).also(random::nextBytes)
        val encodedSalt = Base64.getEncoder().encodeToString(salt)
        val encodedHash = Base64.getEncoder().encodeToString(derive(password, salt, ITERATIONS))
        return "$PREFIX\$$ITERATIONS\$$encodedSalt\$$encodedHash"
    }

    fun isEncoded(stored: String): Boolean = stored.startsWith("$PREFIX\$")

    fun verify(password: String, stored: String): Boolean {
        if (password.length > 128) return false
        if (!isEncoded(stored)) {
            // Legacy accounts are upgraded after successful verification, never on a failed login.
            return MessageDigest.isEqual(password.toByteArray(Charsets.UTF_8), stored.toByteArray(Charsets.UTF_8))
        }
        return try {
            val parts = stored.split('$')
            if (parts.size != 4) return false
            val iterations = parts[1].toIntOrNull() ?: return false
            if (iterations !in ITERATIONS..2_000_000) return false
            val salt = Base64.getDecoder().decode(parts[2])
            val expected = Base64.getDecoder().decode(parts[3])
            if (salt.size != 16 || expected.size != 32) return false
            MessageDigest.isEqual(expected, derive(password, salt, iterations))
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun derive(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
