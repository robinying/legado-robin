package io.legado.app.help.storage

import io.legado.app.help.config.LocalConfig
import io.legado.app.help.crypto.SymmetricCryptoAndroid
import io.legado.app.utils.MD5Utils
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Backup credential cipher with forward-upgraded PBKDF2WithHmacSHA256 + AES-256-GCM (`v2:`)
 * and full backward compatibility for legacy AES/ECB (`v1`) backups.
 */
class BackupAES(
    private val passwordProvider: () -> String = { LocalConfig.password ?: "" }
) : SymmetricCryptoAndroid(
    "AES",
    MD5Utils.md5Encode(passwordProvider()).encodeToByteArray(0, 16)
) {

    override fun encryptBase64(data: String): String {
        val salt = ByteArray(SALT_LEN).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { SecureRandom().nextBytes(it) }
        val key = deriveKey(passwordProvider(), salt)
        val cipher = Cipher.getInstance(GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val cipherText = cipher.doFinal(data.toByteArray(Charsets.UTF_8))
        val payload = ByteArray(salt.size + iv.size + cipherText.size)
        System.arraycopy(salt, 0, payload, 0, salt.size)
        System.arraycopy(iv, 0, payload, salt.size, iv.size)
        System.arraycopy(cipherText, 0, payload, salt.size + iv.size, cipherText.size)
        return V2_PREFIX + Base64.getEncoder().encodeToString(payload)
    }

    override fun decryptStr(data: String): String {
        if (data.startsWith(V2_PREFIX)) {
            val payload = Base64.getDecoder().decode(data.removePrefix(V2_PREFIX))
            require(payload.size > SALT_LEN + IV_LEN) { "Invalid v2 backup ciphertext" }
            val salt = payload.copyOfRange(0, SALT_LEN)
            val iv = payload.copyOfRange(SALT_LEN, SALT_LEN + IV_LEN)
            val cipherText = payload.copyOfRange(SALT_LEN + IV_LEN, payload.size)
            val key = deriveKey(passwordProvider(), salt)
            val cipher = Cipher.getInstance(GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            return cipher.doFinal(cipherText).toString(Charsets.UTF_8)
        }
        // Backward-compatible legacy v1 AES/ECB decryption for pre-existing backups
        return super.decryptStr(data)
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_BITS)
        val factory = SecretKeyFactory.getInstance(PBKDF2_ALGORITHM)
        val keyBytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(keyBytes, "AES")
    }

    companion object {
        const val V2_PREFIX = "v2:"
        private const val GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
        private const val PBKDF2_ITERATIONS = 100_000
        private const val KEY_BITS = 256
        private const val SALT_LEN = 16
        private const val IV_LEN = 12
        private const val GCM_TAG_BITS = 128
    }
}
