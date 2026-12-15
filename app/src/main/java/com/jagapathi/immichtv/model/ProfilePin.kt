package com.jagapathi.immichtv.model

import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Salted PBKDF2-HMAC-SHA256 hash of a profile's local 4-digit PIN. Stored inside encrypted
 * `AppSettings` so casual viewers on a shared TV can't open a locked profile without the PIN.
 */
@Serializable
data class ProfilePin(
    val saltBase64: String,
    val hashBase64: String,
    val iterations: Int = DEFAULT_ITERATIONS
) {
    /** Returns true if [candidate] is a valid PIN matching this stored hash. */
    fun verify(candidate: String): Boolean {
        if (!isValidFormat(candidate) || iterations <= 0) return false
        val salt = runCatching { Base64.getDecoder().decode(saltBase64) }.getOrNull() ?: return false
        val expected = runCatching { Base64.getDecoder().decode(hashBase64) }.getOrNull() ?: return false
        if (salt.isEmpty() || expected.isEmpty()) return false
        val actual = derive(candidate, salt, iterations, expected.size * BITS_PER_BYTE)
        return MessageDigest.isEqual(actual, expected)
    }

    companion object {
        const val PIN_LENGTH = 4
        const val DEFAULT_ITERATIONS = 100_000
        private const val SALT_BYTES = 16
        private const val HASH_BITS = 256
        private const val BITS_PER_BYTE = 8
        private const val ALGORITHM = "PBKDF2WithHmacSHA256"
        private val secureRandom = SecureRandom()

        fun isValidFormat(pin: String): Boolean = pin.length == PIN_LENGTH && pin.all { it.isDigit() }

        fun create(pin: String, iterations: Int = DEFAULT_ITERATIONS): ProfilePin {
            require(isValidFormat(pin)) { "PIN must be $PIN_LENGTH digits" }
            require(iterations > 0) { "Iterations must be positive" }
            val salt = ByteArray(SALT_BYTES).also(secureRandom::nextBytes)
            val hash = derive(pin, salt, iterations, HASH_BITS)
            val encoder = Base64.getEncoder()
            return ProfilePin(
                saltBase64 = encoder.encodeToString(salt),
                hashBase64 = encoder.encodeToString(hash),
                iterations = iterations
            )
        }

        private fun derive(pin: String, salt: ByteArray, iterations: Int, keyLengthBits: Int): ByteArray {
            val chars = pin.toCharArray()
            val spec = PBEKeySpec(chars, salt, iterations, keyLengthBits)
            return try {
                SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
                chars.fill('\u0000')
            }
        }
    }
}
