package app.secondmoon.tv

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** PBKDF2-HMAC-SHA256 PIN hashing with constant-time verification and zeroed character buffers. */
object PinHasher {
    const val MIN_LENGTH = 4
    const val MAX_LENGTH = 8
    const val DEFAULT_ITERATIONS = 120_000
    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256
    private const val ALGORITHM = "PBKDF2WithHmacSHA256"

    private val random = SecureRandom()

    fun isValidPinFormat(pin: String): Boolean =
        pin.length in MIN_LENGTH..MAX_LENGTH && pin.all { it in '0'..'9' }

    fun create(pin: String, iterations: Int = DEFAULT_ITERATIONS): PinCredential {
        require(isValidPinFormat(pin)) { "PIN must be $MIN_LENGTH to $MAX_LENGTH digits." }
        require(iterations > 0) { "Iterations must be positive." }
        val salt = ByteArray(SALT_BYTES)
        random.nextBytes(salt)
        val hash = derive(pin, salt, iterations)
        return PinCredential(
            saltHex = toHex(salt),
            hashHex = toHex(hash),
            iterations = iterations
        )
    }

    fun verify(pin: String, credential: PinCredential): Boolean {
        if (!isValidPinFormat(pin) || credential.iterations <= 0) return false
        val salt = fromHex(credential.saltHex) ?: return false
        val expected = fromHex(credential.hashHex) ?: return false
        if (salt.isEmpty() || expected.isEmpty()) return false
        val actual = derive(pin, salt, credential.iterations)
        return MessageDigest.isEqual(actual, expected)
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

    private fun toHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    private fun fromHex(hex: String): ByteArray? {
        if (hex.isEmpty() || hex.length % 2 != 0) return null
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}
