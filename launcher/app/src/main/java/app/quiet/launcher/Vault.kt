package app.quiet.launcher

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-protected backups: PBKDF2-HMAC-SHA256 stretches the password, AES-256-GCM encrypts and
 * detects any change to the file. The password is never stored, so a forgotten one can't be recovered.
 *
 * Layout: magic (8), iterations (4), salt (16), nonce (12), ciphertext and tag.
 */
object Vault {
    private val MAGIC = "QUIETBK1".toByteArray()
    private const val ROUNDS = 600_000
    private const val HEAD = 8 + 4 + 16 + 12

    fun isLocked(b: ByteArray) = b.size > HEAD && MAGIC.indices.all { b[it] == MAGIC[it] }

    fun lock(text: String, password: CharArray): ByteArray {
        val r = SecureRandom()
        val head = ByteBuffer.allocate(HEAD).put(MAGIC).putInt(ROUNDS)
            .put(ByteArray(16).also(r::nextBytes)).put(ByteArray(12).also(r::nextBytes)).array()
        return head + cipher(Cipher.ENCRYPT_MODE, head, password).doFinal(text.toByteArray())
    }

    /** Throws if the password is wrong or the file was changed. */
    fun unlock(b: ByteArray, password: CharArray): String {
        require(isLocked(b))
        val head = b.copyOf(HEAD)
        return cipher(Cipher.DECRYPT_MODE, head, password).doFinal(b, HEAD, b.size - HEAD).decodeToString()
    }

    private fun cipher(mode: Int, head: ByteArray, password: CharArray): Cipher {
        val rounds = ByteBuffer.wrap(head).getInt(8)
        require(rounds in 100_000..5_000_000) { "Damaged file" }
        val spec = PBEKeySpec(password, head.copyOfRange(12, 28), rounds, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, head, 28, 12))
            updateAAD(head)
        }
    }
}
