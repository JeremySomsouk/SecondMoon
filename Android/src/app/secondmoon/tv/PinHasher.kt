package app.secondmoon.tv

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** PBKDF2-HMAC-SHA256 PIN hashing with constant-time verification and zeroed character buffers. */
internal object PinHasher {
    const val MIN_LENGTH = 4
    const val MAX_LENGTH = 8
    const val MIN_ITERATIONS = 1_000
    const val MAX_ITERATIONS = 1_000_000
    const val DEFAULT_ITERATIONS = 120_000
    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256
    private const val KEY_BYTES = KEY_BITS / 8
    private const val ALGORITHM = "PBKDF2WithHmacSHA256"

    private val random = SecureRandom()

    fun isValidPinFormat(pin: String): Boolean =
        pin.length in MIN_LENGTH..MAX_LENGTH && pin.all { it in '0'..'9' }

    fun create(pin: String, iterations: Int = DEFAULT_ITERATIONS): PinCredential {
        require(isValidPinFormat(pin)) { "PIN must be $MIN_LENGTH to $MAX_LENGTH digits." }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) {
            "Iterations must be between $MIN_ITERATIONS and $MAX_ITERATIONS."
        }
        val salt = ByteArray(SALT_BYTES)
        random.nextBytes(salt)
        val hash = derive(pin, salt, iterations)
        return try {
            PinCredential(
                saltHex = salt.toHexString(),
                hashHex = hash.toHexString(),
                iterations = iterations,
            )
        } finally {
            Arrays.fill(hash, 0)
        }
    }

    fun verify(pin: String, credential: PinCredential): Boolean {
        if (!isValidPinFormat(pin) || credential.iterations !in MIN_ITERATIONS..MAX_ITERATIONS) return false
        val salt = fromHex(credential.saltHex) ?: return false
        val expected = fromHex(credential.hashHex) ?: return false
        if (salt.size != SALT_BYTES || expected.size != KEY_BYTES) return false
        val actual = derive(pin, salt, credential.iterations)
        return try {
            MessageDigest.isEqual(actual, expected)
        } finally {
            Arrays.fill(actual, 0)
            Arrays.fill(expected, 0)
        }
    }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val chars = pin.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            Arrays.fill(chars, '\u0000')
        }
    }

    private fun fromHex(hex: String): ByteArray? =
        if (hex.isEmpty() || hex.length % 2 != 0) null
        else runCatching { hex.hexToByteArray() }.getOrNull()
}
