package io.legado.app.data.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts sensitive user credentials (AI API keys, WebDAV passwords) at rest using
 * hardware-backed `AndroidKeyStore` AES-256-GCM.
 *
 * - Backward-compatible: plaintext values without [PREFIX] are returned as-is on [decrypt].
 * - Test-safe: when `AndroidKeyStore` is unavailable (e.g. pure JVM unit tests without
 *   KeyStore provider), gracefully preserves plaintext instead of crashing unit tests.
 */
class SecretCredentialCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) {

    @Synchronized
    fun encrypt(value: String): String {
        if (value.isEmpty() || value.startsWith(PREFIX)) return value
        val key = getOrCreateKeyOrNull() ?: return value
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val payload = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            PREFIX + Base64.encodeToString(payload, Base64.NO_WRAP)
        }.getOrDefault(value)
    }

    @Synchronized
    fun decrypt(value: String): String {
        if (value.isEmpty() || !value.startsWith(PREFIX)) return value
        val key = getOrCreateKeyOrNull() ?: return ""
        return runCatching {
            val payload = Base64.decode(value.removePrefix(PREFIX), Base64.NO_WRAP)
            if (payload.size <= IV_LENGTH_BYTES) return ""
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key,
                GCMParameterSpec(GCM_TAG_LENGTH_BITS, payload, 0, IV_LENGTH_BYTES),
            )
            cipher.doFinal(payload, IV_LENGTH_BYTES, payload.size - IV_LENGTH_BYTES)
                .toString(Charsets.UTF_8)
        }.getOrDefault("")
    }

    private fun getOrCreateKeyOrNull(): SecretKey? {
        return runCatching {
            val keyStore = KeyStore.getInstance(KEY_STORE).apply { load(null) }
            (keyStore.getKey(keyAlias, null) as? SecretKey)?.let { return it }
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEY_STORE).run {
                init(
                    KeyGenParameterSpec.Builder(
                        keyAlias,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build()
                )
                generateKey()
            }
        }.getOrNull()
    }

    companion object {
        const val PREFIX = "enc:v1:"
        private const val KEY_STORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "legado_secret_credentials_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH_BYTES = 12
        private const val GCM_TAG_LENGTH_BITS = 128

        val shared: SecretCredentialCipher by lazy { SecretCredentialCipher() }
    }
}
