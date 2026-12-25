package io.extend.android.core.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import io.extend.android.core.protocol.ExtendEndpoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    private var revision = 0L

    suspend fun saveResumeKey(endpoint: ExtendEndpoint, resumeKey: String): Boolean {
        if (!HEX_64_REGEX.matches(resumeKey)) return false
        val expected = synchronized(lock) { ++revision }
        val encoded = withContext(Dispatchers.IO) {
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
                Base64.encodeToString(packed, Base64.NO_WRAP)
            }.getOrNull()
        } ?: return false
        synchronized(lock) {
            // A forget/revoke/new pairing while Keystore was busy wins.
            if (expected != revision) return false
            prefs.edit().putString(keyFor(endpoint), encoded).apply()
            return true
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
            revision++
            prefs.edit().remove(keyFor(endpoint)).apply()
        }
    }

    fun clearAll() {
        synchronized(lock) {
            revision++
            prefs.edit().clear().apply()
        }
    }

    /**
     * Marks an active WebRTC handshake/session so an abrupt native crash (e.g. SIGABRT)
     * can be reported on the next cold start without discarding a verified pairing.
     */
    fun markSessionInFlight(endpoint: ExtendEndpoint, stage: String) {
        synchronized(lock) {
            prefs.edit()
                .putString(KEY_IN_FLIGHT_ENDPOINT, endpoint.hostPort)
                .putString(KEY_IN_FLIGHT_STAGE, stage.take(40))
                .apply()
        }
    }

    fun clearSessionInFlight() {
        synchronized(lock) {
            if (!prefs.contains(KEY_IN_FLIGHT_ENDPOINT)) return
            prefs.edit()
                .remove(KEY_IN_FLIGHT_ENDPOINT)
                .remove(KEY_IN_FLIGHT_STAGE)
                .apply()
        }
    }

    /**
     * Checks whether the previous process exited abnormally while a WebRTC session was active.
     * If so, preserves the verified key until explicit deletion or rejection and returns `(hostPort, stage)`.
     */
    fun consumeUncleanSessionExit(): Pair<String, String>? = synchronized(lock) {
        val hostPort = prefs.getString(KEY_IN_FLIGHT_ENDPOINT, null) ?: return null
        val stage = prefs.getString(KEY_IN_FLIGHT_STAGE, "UNKNOWN") ?: "UNKNOWN"
        prefs.edit()
            .remove(KEY_IN_FLIGHT_ENDPOINT)
            .remove(KEY_IN_FLIGHT_STAGE)
            .apply()
        hostPort to stage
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
        private const val KEY_IN_FLIGHT_ENDPOINT = "in_flight_endpoint"
        private const val KEY_IN_FLIGHT_STAGE = "in_flight_stage"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private val HEX_64_REGEX = Regex("^[a-f0-9]{64}$")
    }
}
