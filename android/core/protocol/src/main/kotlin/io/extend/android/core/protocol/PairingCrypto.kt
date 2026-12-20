package io.extend.android.core.protocol

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic primitives compatible byte-for-byte with Extend desktop (app/pairing.js & app/feedback.js).
 * All keys (both the 20-char one-time code and the 64-hex derived resume key) are hashed as UTF-8 bytes,
 * matching Node.js createHmac('sha256', key) and js-sha256 sha256.hmac(key, message).
 */
object PairingCrypto {
    private const val HMAC_ALGORITHM = "HmacSHA256"
    private val hexChars = "0123456789abcdef".toCharArray()
    private val hex64Pattern = Regex("^[a-f0-9]{64}$")

    fun hmacSha256Hex(key: String, message: String): String {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), HMAC_ALGORITHM))
        val digest = mac.doFinal(message.toByteArray(Charsets.UTF_8))
        return toLowerHex(digest)
    }

    fun constantTimeEqualsHex64(expectedHex: String, actualHex: String): Boolean {
        if (!hex64Pattern.matches(expectedHex) || !hex64Pattern.matches(actualHex)) {
            return false
        }
        return MessageDigest.isEqual(
            expectedHex.toByteArray(Charsets.US_ASCII),
            actualHex.toByteArray(Charsets.US_ASCII),
        )
    }

    fun joinProof(secret: String, challengeId: String): String =
        hmacSha256Hex(secret, "join:$challengeId")

    fun deriveResumeKey(pairingCode: String, challengeId: String): String =
        hmacSha256Hex(pairingCode, "resume:$challengeId")

    fun verifyOffer(resumeKey: String, challengeId: String, sdp: String, signature: String): Boolean {
        if (resumeKey.isEmpty() || sdp.isEmpty() || sdp.length >= SdpSanitizer.MAX_SDP_LENGTH) return false
        val expected = hmacSha256Hex(resumeKey, "offer:$challengeId:$sdp")
        return constantTimeEqualsHex64(expected, signature)
    }

    fun signAnswer(resumeKey: String, challengeId: String, sdp: String): String =
        hmacSha256Hex(resumeKey, "answer:$challengeId:$sdp")

    fun verifyDiagnosticsSubscription(
        resumeKey: String,
        challengeId: String,
        subscriptionSeq: Long,
        active: Boolean,
        signature: String,
    ): Boolean {
        if (resumeKey.isEmpty() || subscriptionSeq <= 0) return false
        val expected = hmacSha256Hex(resumeKey, "diagnostics:$challengeId:$subscriptionSeq:$active")
        return constantTimeEqualsHex64(expected, signature)
    }

    fun signMetrics(
        resumeKey: String,
        challengeId: String,
        subscriptionSeq: Long,
        sampleSeq: Long,
        bodyJson: String,
    ): String = hmacSha256Hex(resumeKey, "metrics:$challengeId:$subscriptionSeq:$sampleSeq:$bodyJson")

    private fun toLowerHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }
}
