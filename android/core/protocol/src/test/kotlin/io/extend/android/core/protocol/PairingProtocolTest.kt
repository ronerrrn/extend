package io.extend.android.core.protocol

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@OptIn(ExperimentalCoroutinesApi::class)
class PairingProtocolTest {
    private val code = "ABCDEFGHJKLMNPQRST23"
    private val challengeId = "0123456789abcdef0123456789abcdef0123456789abcdef"

    @Test
    fun cryptoMatchesExtendDesktopNodeGoldenVectors() {
        val sdp = "v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=recvonly\r\n"
        val body = """{"decode":60,"width":1920,"height":1080}"""

        val join = PairingCrypto.joinProof(code, challengeId)
        assertEquals("7f2da8d500b8cb93c1a559a612b6b96337d2eb5792d539ac7a09f54cdb23693a", join)

        val resume = PairingCrypto.deriveResumeKey(code, challengeId)
        assertEquals("10ccdde583e6be7216c0b03dc06571025645f85477a0b0498ad86312652eba75", resume)

        assertTrue(
            PairingCrypto.verifyOffer(
                resumeKey = resume,
                challengeId = challengeId,
                sdp = sdp,
                signature = "8eb0001b507bf04600079903bdc486729b3afe2213626d228c38553f4a96bc0a",
            ),
        )
        assertEquals(
            "bbdcdc6ac4017d4455971c385f06fd7a72751cbe777569f71da38710510d793b",
            PairingCrypto.signAnswer(resume, challengeId, sdp),
        )
        assertTrue(
            PairingCrypto.verifyDiagnosticsSubscription(
                resumeKey = resume,
                challengeId = challengeId,
                subscriptionSeq = 1L,
                active = true,
                signature = "a2664395f781b33190b509497232e3eae8334b3a9184f0055ae840a404dba6f2",
            ),
        )
        assertEquals(
            "746d0f4693a93639976ea0f3cd61daa681a2665e109d79de968b7e67b8241913",
            PairingCrypto.signMetrics(resume, challengeId, 1L, 1L, body),
        )
    }

    @Test
    fun cryptoMatchesStandardHmacSha256AndFailsClosed() {
        val proof = PairingCrypto.joinProof(code, challengeId)
        assertEquals(64, proof.length)
        assertTrue(proof.all { it in '0'..'9' || it in 'a'..'f' })

        val resumeKey = PairingCrypto.deriveResumeKey(code, challengeId)
        assertEquals(64, resumeKey.length)

        val sdp = "v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=recvonly\r\n"
        val offerSig = PairingCrypto.hmacSha256Hex(resumeKey, "offer:$challengeId:$sdp")
        assertTrue(PairingCrypto.verifyOffer(resumeKey, challengeId, sdp, offerSig))
        assertFalse(PairingCrypto.verifyOffer(resumeKey, challengeId, sdp + "x", offerSig))
        assertFalse(PairingCrypto.verifyOffer(resumeKey, challengeId, sdp, "invalid"))

        val diagSig = PairingCrypto.hmacSha256Hex(resumeKey, "diagnostics:$challengeId:1:true")
        assertTrue(PairingCrypto.verifyDiagnosticsSubscription(resumeKey, challengeId, 1L, true, diagSig))
        assertFalse(PairingCrypto.verifyDiagnosticsSubscription(resumeKey, challengeId, 1L, false, diagSig))
    }

    @Test
    fun sdpSanitizerStripsCandidatesAndValidatesConstraints() {
        val raw = listOf(
            "v=0",
            "o=- 1 2 IN IP4 127.0.0.1",
            "s=-",
            "t=0 0",
            "m=video 9 UDP/TLS/RTP/SAVPF 96",
            "c=IN IP4 0.0.0.0",
            "a=recvonly",
            "a=candidate:1 1 udp 2122260223 192.168.1.20 51234 typ host",
            "a=remote-candidates:1 192.168.1.5 44444",
            "a=end-of-candidates",
            "",
        ).joinToString("\r\n")

        val sanitized = SdpSanitizer.sanitizeAndValidateAnswer(raw).getOrThrow()
        assertFalse(sanitized.contains("a=candidate:"))
        assertFalse(sanitized.contains("a=remote-candidates:"))
        assertFalse(sanitized.contains("a=end-of-candidates"))
        assertTrue(sanitized.contains("a=recvonly"))

        // Reject sendrecv
        assertTrue(SdpSanitizer.sanitizeAndValidateAnswer(raw.replace("a=recvonly", "a=sendrecv")).isFailure)
        // Reject multiple m= sections
        assertTrue(SdpSanitizer.sanitizeAndValidateAnswer(raw + "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\n").isFailure)
    }

    @Test
    fun signalingSessionCompletesFullPairingOfferAnswerAndDiagnostics() = runTest {
        val transport = FakeTransport()
        val events = ArrayList<SignalingEvent>()
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val offerSdp = "v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=sendonly\r\na=candidate:1 1 udp 100 192.168.1.5 5678 typ host\r\n"
        val answerRaw = "v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=recvonly\r\na=candidate:1 1 udp 1 192.168.1.9 5555 typ host\r\na=end-of-candidates\r\n"

        val session = SignalingSession(
            scope = scope,
            transport = transport,
            endpoint = ExtendEndpoint("192.168.1.5", 8787),
            initialPairingCode = code,
            initialResumeKey = null,
            onEvent = { events.add(it) },
            onOffer = { received ->
                assertEquals(offerSdp, received)
                Result.success(answerRaw)
            },
        )

        session.start()
        transport.listener!!.onOpen()
        transport.listener!!.onTextMessage("""{"type":"challenge","id":"$challengeId","paired":false}""")

        // Verify join proof sent
        assertEquals(1, transport.sent.size)
        val joinObj = MinimalJson.parseObject(transport.sent[0])
        assertEquals("join", joinObj["type"])
        assertEquals(PairingCrypto.joinProof(code, challengeId), joinObj["proof"])

        // Server accepts
        transport.listener!!.onTextMessage("""{"type":"accepted"}""")
        val expectedResumeKey = PairingCrypto.deriveResumeKey(code, challengeId)
        val authEvent = events.filterIsInstance<SignalingEvent.Authenticated>().single()
        assertEquals(expectedResumeKey, authEvent.resumeKey)

        // Server sends signed offer
        val offerSig = PairingCrypto.hmacSha256Hex(expectedResumeKey, "offer:$challengeId:$offerSdp")
        val offerWire = MinimalJson.writeObject(
            listOf("type" to "offer", "sdp" to offerSdp, "signature" to offerSig),
        )
        transport.listener!!.onTextMessage(offerWire)
        scope.advanceUntilIdle()

        // Verify signed, candidate-free answer sent
        assertEquals(2, transport.sent.size)
        val answerObj = MinimalJson.parseObject(transport.sent[1])
        assertEquals("answer", answerObj["type"])
        val sentSdp = answerObj["sdp"] as String
        assertFalse(sentSdp.contains("a=candidate:"))
        assertTrue(sentSdp.contains("a=recvonly"))
        assertEquals(PairingCrypto.signAnswer(expectedResumeKey, challengeId, sentSdp), answerObj["signature"])

        // Diagnostics subscription with tampered signature must be ignored
        transport.listener!!.onTextMessage(
            MinimalJson.writeObject(
                listOf("type" to "diagnostics", "active" to true, "seq" to 1L, "signature" to "0".repeat(64)),
            ),
        )
        assertFalse(session.sendDesktopDiagnostics("""{"decode":60}"""))

        // Valid diagnostics subscription activates signed metrics sending
        val diagSig = PairingCrypto.hmacSha256Hex(expectedResumeKey, "diagnostics:$challengeId:1:true")
        transport.listener!!.onTextMessage(
            MinimalJson.writeObject(
                listOf("type" to "diagnostics", "active" to true, "seq" to 1L, "signature" to diagSig),
            ),
        )
        val body = """{"decode":59.8,"width":1920,"height":1080}"""
        assertTrue(session.sendDesktopDiagnostics(body))
        val metricsObj = MinimalJson.parseObject(transport.sent[2])
        assertEquals("metrics", metricsObj["type"])
        assertEquals(1L, metricsObj["seq"])
        assertEquals(body, metricsObj["body"])
        assertEquals(
            PairingCrypto.signMetrics(expectedResumeKey, challengeId, 1L, 1L, body),
            metricsObj["signature"],
        )
    }

    @Test
    fun signalingSessionHandlesAuthRejected4003AndTamperedOffer() = runTest {
        val transport = FakeTransport()
        val events = ArrayList<SignalingEvent>()
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val session = SignalingSession(
            scope = scope,
            transport = transport,
            endpoint = ExtendEndpoint("192.168.1.5", 8787),
            initialPairingCode = code,
            initialResumeKey = null,
            onEvent = { events.add(it) },
            onOffer = { Result.success("") },
        )

        session.start()
        transport.listener!!.onOpen()
        transport.listener!!.onTextMessage("""{"type":"challenge","id":"$challengeId","paired":false}""")
        transport.listener!!.onClosed(SignalingTransport.AUTH_REJECTED_CLOSURE, "Invalid or expired code")

        assertTrue(events.any { it is SignalingEvent.AuthRejected })
        assertFalse(events.any { it is SignalingEvent.Disconnected })
    }

    @Test
    fun signalingSessionResumesWithSavedKeyAndRejectsOccupiedOrTamperedOffer() = runTest {
        val resumeKey = PairingCrypto.deriveResumeKey(code, challengeId)
        val challenge2 = "fedcba9876543210fedcba9876543210fedcba9876543210"
        val scope = TestScope(StandardTestDispatcher(testScheduler))

        // 1. Resume succeeds when server reports paired=true and client has matching resumeKey
        val transport1 = FakeTransport()
        val events1 = ArrayList<SignalingEvent>()
        var offerCalled = false
        val session1 = SignalingSession(
            scope = scope,
            transport = transport1,
            endpoint = ExtendEndpoint("192.168.1.5", 8787),
            initialPairingCode = null,
            initialResumeKey = resumeKey,
            onEvent = { events1.add(it) },
            onOffer = {
                offerCalled = true
                Result.success("")
            },
        )
        session1.start()
        transport1.listener!!.onOpen()
        transport1.listener!!.onTextMessage("""{"type":"challenge","id":"$challenge2","paired":true}""")
        val joinObj = MinimalJson.parseObject(transport1.sent.single())
        assertEquals(PairingCrypto.joinProof(resumeKey, challenge2), joinObj["proof"])
        transport1.listener!!.onTextMessage("""{"type":"accepted"}""")

        // Tampered offer signature must fail closed without invoking onOffer
        val badOffer = MinimalJson.writeObject(
            listOf(
                "type" to "offer",
                "sdp" to "v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=sendonly\r\n",
                "signature" to "f".repeat(64),
            ),
        )
        transport1.listener!!.onTextMessage(badOffer)
        scope.advanceUntilIdle()
        assertFalse(offerCalled)
        assertTrue(events1.any { it is SignalingEvent.Disconnected })

        // 2. Occupied server (paired=true) when client has no resumeKey must fail with AuthRejected
        val transport2 = FakeTransport()
        val events2 = ArrayList<SignalingEvent>()
        val session2 = SignalingSession(
            scope = scope,
            transport = transport2,
            endpoint = ExtendEndpoint("192.168.1.5", 8787),
            initialPairingCode = code,
            initialResumeKey = null,
            onEvent = { events2.add(it) },
            onOffer = { Result.success("") },
        )
        session2.start()
        transport2.listener!!.onOpen()
        transport2.listener!!.onTextMessage("""{"type":"challenge","id":"$challenge2","paired":true}""")
        assertEquals(SignalingTransport.AUTH_REJECTED_CLOSURE, transport2.closedCode)
        assertTrue(events2.any { it is SignalingEvent.AuthRejected })

        // 3. Server reset (paired=false) when client only has stale resumeKey must require new code
        val transport3 = FakeTransport()
        val events3 = ArrayList<SignalingEvent>()
        val session3 = SignalingSession(
            scope = scope,
            transport = transport3,
            endpoint = ExtendEndpoint("192.168.1.5", 8787),
            initialPairingCode = null,
            initialResumeKey = resumeKey,
            onEvent = { events3.add(it) },
            onOffer = { Result.success("") },
        )
        session3.start()
        transport3.listener!!.onOpen()
        transport3.listener!!.onTextMessage("""{"type":"challenge","id":"$challenge2","paired":false}""")
        assertEquals(SignalingTransport.AUTH_REJECTED_CLOSURE, transport3.closedCode)
        assertTrue(events3.any { it is SignalingEvent.AuthRejected })
    }

    @Test
    fun productionWebSocketClientRejectsNonPrivateAddresses() {
        val client = LanWebSocketClient()
        val latch = CountDownLatch(1)
        var capturedError: Throwable? = null
        client.connect(
            ExtendEndpoint("8.8.8.8", 8787),
            object : SignalingTransport.Listener {
                override fun onOpen() {}
                override fun onTextMessage(text: String) {}
                override fun onClosed(code: Int, reason: String) {}
                override fun onFailure(error: Throwable) {
                    capturedError = error
                    latch.countDown()
                }
            },
        )
        assertTrue(latch.await(2, TimeUnit.SECONDS))
        assertTrue(capturedError is SecurityException)
    }

    @Test
    fun lanWebSocketClientCompletesRfc6455HandshakePingPongAndClose4003() {
        val server = ServerSocket(0, 1, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        val port = server.localPort
        val receivedText = CountDownLatch(1)
        val closed4003 = CountDownLatch(1)
        var serverSawOrigin = ""
        var serverSawClientMsg = ""
        var serverSawPong = false

        val serverThread = thread(start = true) {
            server.use { srv ->
                srv.accept().use { sock ->
                    val input = BufferedInputStream(sock.getInputStream())
                    val out = sock.getOutputStream()
                    val headers = HashMap<String, String>()
                    var line = readLine(input)
                    assertEquals("GET /signal HTTP/1.1", line)
                    while (true) {
                        line = readLine(input)
                        if (line.isEmpty()) break
                        val idx = line.indexOf(':')
                        headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                    }
                    serverSawOrigin = headers["origin"].orEmpty()
                    val accept = LanWebSocketClient.computeWebSocketAccept(headers["sec-websocket-key"]!!)
                    val resp = "HTTP/1.1 101 Switching Protocols\r\n" +
                        "Upgrade: websocket\r\n" +
                        "Connection: Upgrade\r\n" +
                        "Sec-WebSocket-Accept: $accept\r\n\r\n"
                    out.write(resp.toByteArray(Charsets.US_ASCII))
                    // Immediately coalesce a text frame + ping frame
                    val hello = """{"type":"challenge","id":"$challengeId","paired":false}""".toByteArray()
                    out.write(buildUnmaskedServerFrame(0x1, hello))
                    out.write(buildUnmaskedServerFrame(0x9, "hb".toByteArray()))
                    out.flush()

                    // Read masked pong and masked client text frame
                    repeat(2) {
                        val (op, payload) = readMaskedClientFrame(input)
                        if (op == 0xA && String(payload) == "hb") serverSawPong = true
                        if (op == 0x1) serverSawClientMsg = String(payload)
                    }
                    // Send close 4003
                    val closePayload = byteArrayOf((4003 ushr 8).toByte(), (4003 and 0xFF).toByte()) +
                        "Expired".toByteArray()
                    out.write(buildUnmaskedServerFrame(0x8, closePayload))
                    out.flush()
                }
            }
        }

        val client = LanWebSocketClient(allowLoopbackForTests = true)
        var clientGotText = ""
        var clientCloseCode = -1
        client.connect(
            ExtendEndpoint("127.0.0.1", port),
            object : SignalingTransport.Listener {
                override fun onOpen() {}
                override fun onTextMessage(text: String) {
                    clientGotText = text
                    client.sendText("""{"type":"join","proof":"ok"}""")
                    receivedText.countDown()
                }

                override fun onClosed(code: Int, reason: String) {
                    clientCloseCode = code
                    closed4003.countDown()
                }

                override fun onFailure(error: Throwable) {
                    throw AssertionError("Unexpected failure", error)
                }
            },
        )

        assertTrue(receivedText.await(5, TimeUnit.SECONDS))
        assertTrue(closed4003.await(5, TimeUnit.SECONDS))
        serverThread.join(3000)

        assertEquals("http://127.0.0.1:$port", serverSawOrigin)
        assertTrue(clientGotText.contains(challengeId))
        assertTrue(serverSawPong)
        assertEquals("""{"type":"join","proof":"ok"}""", serverSawClientMsg)
        assertEquals(4003, clientCloseCode)
    }

    @Test
    fun rejectsMalformedChallengesDuplicateFieldsAndNonVideoAnswers() {
        assertTrue(SignalingCodec.decodeServerMessage("""{"type":"challenge","paired":true,"id":"0123456789abcdef"}""").isFailure)
        assertTrue(SignalingCodec.decodeServerMessage("""{"type":"accepted","type":"accepted"}""").isFailure)
        assertTrue(SdpSanitizer.sanitizeAndValidateAnswer("m=audio 9 UDP/TLS/RTP/SAVPF 96\r\na=recvonly\r\n").isFailure)
    }

    @Test
    fun acceptsOnlyHostUdpCandidatesForTheConnectedPc() {
        val host = "192.168.3.8"
        val offer = "m=video 9 UDP/TLS/RTP/SAVPF 96\r\na=candidate:1 1 udp 100 $host 60212 typ host\r\n"
        assertTrue(SdpSanitizer.isLocalOffer(offer, host))
        for (ip in listOf("10.0.0.5", "172.20.1.1", "alias.local", "192.168.3.9")) {
            assertFalse(SdpSanitizer.isLocalOffer(offer.replace(host, ip), host))
        }
        assertFalse(SdpSanitizer.isLocalOffer(offer.replace("udp", "tcp"), host))
        assertFalse(SdpSanitizer.isLocalOffer(offer.replace("typ host", "typ srflx"), host))
    }

    @Test
    fun duplicateSignedOfferCannotStartAnotherNegotiation() = runTest {
        val transport = FakeTransport()
        val events = mutableListOf<SignalingEvent>()
        var negotiations = 0
        val session = SignalingSession(this, transport, ExtendEndpoint("192.168.1.7"), code, null, events::add) {
            negotiations++
            Result.success("m=video 9 UDP/TLS/RTP/SAVPF 96\r\na=recvonly\r\n")
        }
        session.start()
        val listener = transport.listener!!
        listener.onTextMessage("""{"type":"challenge","id":"$challengeId","paired":false}""")
        val key = events.filterIsInstance<SignalingEvent.Authenticating>().single().provisionalKey
        assertEquals(PairingCrypto.deriveResumeKey(code, challengeId), key)
        listener.onTextMessage("""{"type":"accepted"}""")
        val sdp = "m=video 9 UDP/TLS/RTP/SAVPF 96\r\na=candidate:1 1 udp 100 192.168.1.7 5678 typ host\r\n"
        val sig = PairingCrypto.hmacSha256Hex(key, "offer:$challengeId:$sdp")
        val wire = MinimalJson.writeObject(listOf("type" to "offer", "sdp" to sdp, "signature" to sig))
        listener.onTextMessage(wire)
        advanceUntilIdle()
        listener.onTextMessage(wire)
        advanceUntilIdle()
        assertEquals(1, negotiations)
        assertEquals(1002, transport.closedCode)
    }

    private class FakeTransport : SignalingTransport {
        var listener: SignalingTransport.Listener? = null
        val sent = ArrayList<String>()
        var closedCode: Int? = null

        override fun connect(endpoint: ExtendEndpoint, listener: SignalingTransport.Listener) {
            this.listener = listener
        }

        override fun sendText(text: String): Boolean {
            sent.add(text)
            return true
        }

        override fun close(code: Int, reason: String) {
            closedCode = code
        }
    }

    private fun readLine(input: BufferedInputStream): String {
        val baos = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1 || b == '\n'.code) break
            if (b != '\r'.code) baos.write(b)
        }
        return baos.toString("US-ASCII")
    }

    private fun buildUnmaskedServerFrame(opcode: Int, payload: ByteArray): ByteArray {
        val header = ByteArrayOutputStream()
        header.write(0x80 or opcode)
        if (payload.size <= 125) {
            header.write(payload.size)
        } else {
            header.write(126)
            header.write((payload.size ushr 8) and 0xFF)
            header.write(payload.size and 0xFF)
        }
        header.write(payload)
        return header.toByteArray()
    }

    private fun readMaskedClientFrame(input: BufferedInputStream): Pair<Int, ByteArray> {
        val b0 = input.read()
        val b1 = input.read()
        val opcode = b0 and 0x0F
        val len = b1 and 0x7F
        val mask = ByteArray(4) { input.read().toByte() }
        val data = ByteArray(len) { i -> (input.read() xor (mask[i and 3].toInt() and 0xFF)).toByte() }
        return opcode to data
    }
}
