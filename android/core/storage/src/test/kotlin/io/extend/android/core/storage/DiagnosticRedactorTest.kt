package io.extend.android.core.storage

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticRedactorTest {
    @Test
    fun redactsLowercaseMixedSeparatorsEmbeddedHexAndJson() {
        val token = "ad".repeat(32)
        val raw = "prefix_${token}_suffix abcd-efgh jklm-npqr st23 \"resumeKey\":\"secret\""
        val safe = DiagnosticRedactor.sanitize(raw)
        assertFalse(safe.contains("secret"))
        assertFalse(safe.contains(token))
        assertFalse(safe.contains("abcd"))
    }

    @Test
    fun redactsPairingCodesHexTokensFragmentsAndSdpSecrets() {
        val code = "ABCDEFGHJKLMNPQRST23"
        val hex = "10ccdde583e6be7216c0b03dc06571025645f85477a0b0498ad86312652eba75"
        val raw = "connect http://192.168.1.6:8787/#$code key=$hex code=ABCD EFGH JKLM NPQR ST23 a=ice-pwd:supersecret123"
        val sanitized = DiagnosticRedactor.sanitize(raw)

        assertFalse(sanitized.contains(code))
        assertFalse(sanitized.contains(hex))
        assertFalse(sanitized.contains("ABCD EFGH"))
        assertFalse(sanitized.contains("supersecret123"))
        assertTrue(sanitized.contains("192.168.1.6:8787"))
    }
}
