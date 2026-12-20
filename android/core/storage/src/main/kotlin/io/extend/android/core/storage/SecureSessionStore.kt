package io.extend.android.core.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import io.extend.android.core.protocol.ExtendEndpoint
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore (AES-256-GCM) backed storage for active session resume keys only.
 * One-time pairing codes are never accepted or persisted here.
 */
class SecureSessionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    fun saveResumeKey(endpoint: ExtendEndpoint, resumeKey: String) {
        if (!HEX_64_REGEX.matches(resumeKey)) return
        synchronized(lock) {
            runCatching {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
                cipher.updateAAD(endpoint.hostPort.toByteArray(Charsets.UTF_8))
                val iv = cipher.iv
                val encrypted = cipher.doFinal(resumeKey.toByteArray(Charsets.UTF_8))
                val packed = ByteArray(1 + iv.size + encrypted.size)
                packed[0] = iv.size.toByte()
                System.arraycopy(iv, 0, packed, 1, iv.size)
                System.arraycopy(encrypted, 0, packed, 1 + iv.size, encrypted.size)
                val encoded = Base64.encodeToString(packed, Base64.NO_WRAP)
                prefs.edit().putString(keyFor(endpoint), encoded).apply()
            }
        }
    }

    fun loadResumeKey(endpoint: ExtendEndpoint): String? = synchronized(lock) {
        val encoded = prefs.getString(keyFor(endpoint), null) ?: return null
        val decrypted = runCatching {
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            if (packed.size < 14) return@runCatching null
            val ivLen = packed[0].toInt() and 0xFF
            if (ivLen != 12 || packed.size <= 1 + ivLen) return@runCatching null
            val iv = packed.copyOfRange(1, 1 + ivLen)
            val ciphertext = packed.copyOfRange(1 + ivLen, packed.size)
            val key = getExistingSecretKey() ?: return@runCatching null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(endpoint.hostPort.toByteArray(Charsets.UTF_8))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()

        if (decrypted == null || !HEX_64_REGEX.matches(decrypted)) {
            prefs.edit().remove(keyFor(endpoint)).apply()
            return null
        }
        return decrypted
    }

    fun hasResumeKey(endpoint: ExtendEndpoint): Boolean = synchronized(lock) {
        prefs.contains(keyFor(endpoint))
    }

    fun clearResumeKey(endpoint: ExtendEndpoint) {
        synchronized(lock) {
            prefs.edit().remove(keyFor(endpoint)).apply()
        }
    }

    fun clearAll() {
        synchronized(lock) {
            prefs.edit().clear().apply()
        }
    }

    private fun keyFor(endpoint: ExtendEndpoint): String = "resume_${endpoint.host}:${endpoint.port}"

    private fun getExistingSecretKey(): SecretKey? {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return ks.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun getOrCreateSecretKey(): SecretKey {
        getExistingSecretKey()?.let { return it }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "extend_resume_session_aes_gcm_v1"
        private const val PREFS_NAME = "extend_secure_sessions"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private val HEX_64_REGEX = Regex("^[a-f0-9]{64}$")
    }
}
