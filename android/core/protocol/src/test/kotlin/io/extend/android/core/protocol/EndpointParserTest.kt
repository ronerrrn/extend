package io.extend.android.core.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EndpointParserTest {
    private val validCode = "ABCDEFGHJKLMNPQRST23"

    @Test
    fun parsesStandardExtendQrPayload() {
        val parsed = EndpointParser.parseQrPayload("http://192.168.1.42:8787/#$validCode").getOrThrow()
        assertEquals("192.168.1.42", parsed.endpoint.host)
        assertEquals(8787, parsed.endpoint.port)
        assertEquals("http://192.168.1.42:8787", parsed.endpoint.origin)
        assertEquals("ws://192.168.1.42:8787/signal", parsed.endpoint.signalUrl)
        assertEquals(validCode, parsed.pairingCode)
    }

    @Test
    fun normalizesGroupedAndLowercaseCode() {
        val grouped = "abcd-efgh jklm npqr st23"
        val parsed = EndpointParser.parseManualInput("10.0.0.15", grouped).getOrThrow()
        assertEquals("10.0.0.15", parsed.endpoint.host)
        assertEquals(EndpointParser.DEFAULT_PORT, parsed.endpoint.port)
        assertEquals(validCode, parsed.pairingCode)
        assertEquals("ABCD EFGH JKLM NPQR ST23", PairingCode.formatGrouped(grouped))
    }

    @Test
    fun parsesAllRfc1918RangesAndCustomPort() {
        assertTrue(LanAddressValidator.isPrivateIpv4("10.0.0.1"))
        assertTrue(LanAddressValidator.isPrivateIpv4("10.255.255.254"))
        assertTrue(LanAddressValidator.isPrivateIpv4("172.16.0.1"))
        assertTrue(LanAddressValidator.isPrivateIpv4("172.31.255.254"))
        assertTrue(LanAddressValidator.isPrivateIpv4("192.168.0.10"))

        val ep = EndpointParser.parseEndpointOnly("http://172.20.10.2:9001/").getOrThrow()
        assertEquals("172.20.10.2", ep.host)
        assertEquals(9001, ep.port)
    }

    @Test
    fun rejectsNonPrivateIpsHostnamesAndMalformedCodes() {
        val rejectedHosts = listOf(
            "127.0.0.1",
            "8.8.8.8",
            "172.15.0.1",
            "172.32.0.1",
            "169.254.1.2",
            "100.64.0.1",
            "0.0.0.0",
            "localhost",
            "example.com",
            "192.168.01.2",
            "192.168.1.256",
            "::1",
        )
        for (host in rejectedHosts) {
            assertFalse("Expected $host to be rejected", LanAddressValidator.isPrivateIpv4(host))
            assertTrue(EndpointParser.parseQrPayload("http://$host:8787/#$validCode").isFailure)
            assertTrue(EndpointParser.parseManualInput(host, validCode).isFailure)
        }

        // Ambiguous characters (0, 1, I, O) and wrong lengths must fail.
        assertFalse(PairingCode.isValid("ABCDEFGHIJKLMNOPQRST")) // contains I, O
        assertFalse(PairingCode.isValid("ABCDEFGHJKLMNPQRST01")) // contains 0, 1
        assertFalse(PairingCode.isValid("ABCDEFGHJKLMNPQRST2")) // 19 chars
        assertTrue(EndpointParser.parseQrPayload("https://192.168.1.5:8787/#$validCode").isFailure)
        assertTrue(EndpointParser.parseQrPayload("http://192.168.1.5:8787/evil#$validCode").isFailure)
    }
}
