package io.extend.android.core.protocol

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * End-to-end interoperability test running the production Kotlin [LanWebSocketClient] and
 * [SignalingSession] over a real RFC 1918 TCP socket against Extend desktop's unmodified
 * Node.js `app/server.js` (LocalServer, Pairing, Feedback, lanOffer).
 */
class ExtendDesktopInteropTest {

    @Test
    fun interoperatesEndToEndWithRealExtendDesktopLocalServer() {
        val repoRoot = findExtendNodeRepoRoot()
        Assume.assumeTrue("Node.js Extend repo with node_modules not found; skipping live interop test", repoRoot != null)
        val lanNic = findRfc1918Nic()
        Assume.assumeTrue("No RFC 1918 IPv4 interface available; skipping live interop test", lanNic != null)

        val (lanIp, netmask) = lanNic!!
        val freePort = ServerSocket(0).use { it.localPort }

        val harnessScript = """
            const { LocalServer } = require('./app/server');
            const nic = { address: process.env.EXTEND_IP, netmask: process.env.EXTEND_MASK };
            const port = Number(process.env.EXTEND_PORT);
            let lastStatus = null;
            const emit = obj => process.stdout.write(JSON.stringify(obj) + '\n');
            const server = new LocalServer(
              nic,
              signal => {
                emit({ kind: 'sender', signal });
                if (signal.type === 'join') {
                  const rawOffer = [
                    'v=0',
                    'o=- 100 2 IN IP4 127.0.0.1',
                    's=-',
                    't=0 0',
                    'm=video 9 UDP/TLS/RTP/SAVPF 96',
                    'c=IN IP4 127.0.0.1',
                    'a=sendonly',
                    'a=candidate:1 1 udp 2122260223 ' + nic.address + ' 54321 typ host',
                    'a=end-of-candidates',
                    ''
                  ].join('\r\n');
                  server.fromSender('offer', signal.id, rawOffer);
                }
              },
              status => {
                lastStatus = status;
                emit({ kind: 'status', status: { state: status.state, url: status.url, code: status.code } });
              },
              port
            );
            server.start().then(() => {
              emit({ kind: 'ready', url: server.origin + '/#' + server.pair.code });
            }).catch(err => {
              emit({ kind: 'fatal', message: String(err && err.message || err) });
              process.exit(1);
            });
            let buf = '';
            process.stdin.setEncoding('utf8');
            process.stdin.on('data', chunk => {
              buf += chunk;
              let idx;
              while ((idx = buf.indexOf('\n')) >= 0) {
                const line = buf.slice(0, idx).trim();
                buf = buf.slice(idx + 1);
                if (!line) continue;
                const cmd = JSON.parse(line);
                if (cmd.cmd === 'inspect') {
                  server.inspect(!!cmd.active);
                } else if (cmd.cmd === 'expire') {
                  server.pair.until = 0;
                  emit({ kind: 'expired' });
                } else if (cmd.cmd === 'reset') {
                  server.reset();
                  emit({ kind: 'reset', url: server.origin + '/#' + server.pair.code });
                } else if (cmd.cmd === 'stop') {
                  server.close();
                  process.exit(0);
                }
              }
            });
        """.trimIndent()

        val process = ProcessBuilder("node", "-e", harnessScript)
            .directory(repoRoot!!)
            .apply {
                environment()["EXTEND_IP"] = lanIp
                environment()["EXTEND_MASK"] = netmask
                environment()["EXTEND_PORT"] = freePort.toString()
                redirectErrorStream(true)
            }
            .start()

        val reader = BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8))
        val writer = OutputStreamWriter(process.outputStream, Charsets.UTF_8)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        val serverEvents = java.util.concurrent.LinkedBlockingQueue<Map<String, Any?>>()
        val readerThread = Thread {
            try {
                while (true) {
                    val line = reader.readLine() ?: break
                    runCatching { MinimalJson.parseObject(line) }
                        .onSuccess { serverEvents.put(it) }
                }
            } catch (_: Throwable) {
            }
        }.apply {
            isDaemon = true
            start()
        }

        fun awaitServerEvent(timeoutSec: Long = 5, predicate: (Map<String, Any?>) -> Boolean): Map<String, Any?> {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSec)
            while (System.nanoTime() < deadline) {
                val remMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()).coerceAtLeast(1)
                val ev = serverEvents.poll(remMs, TimeUnit.MILLISECONDS) ?: break
                if (predicate(ev)) return ev
            }
            throw AssertionError("Timed out waiting for matching Extend LocalServer event")
        }

        fun sendCommand(json: String) {
            writer.write(json)
            writer.write("\n")
            writer.flush()
        }

        try {
            val ready = awaitServerEvent { it["kind"] == "ready" }
            val qrUrl = ready["url"] as String
            val parsed = EndpointParser.parseQrPayload(qrUrl).getOrThrow()
            assertEquals(lanIp, parsed.endpoint.host)
            assertEquals(freePort, parsed.endpoint.port)

            // 1. Wrong pairing code must be rejected with 4003
            val wrongCode = "ZZZZZZZZZZZZZZZZZZZZ"
            val wrongRejected = CountDownLatch(1)
            val wrongSession = SignalingSession(
                scope = scope,
                transport = LanWebSocketClient(),
                endpoint = parsed.endpoint,
                initialPairingCode = wrongCode,
                initialResumeKey = null,
                onEvent = { ev -> if (ev is SignalingEvent.AuthRejected) wrongRejected.countDown() },
                onOffer = { Result.success("") },
            )
            wrongSession.start()
            assertTrue("Wrong code should emit AuthRejected", wrongRejected.await(5, TimeUnit.SECONDS))
            wrongSession.close()

            // 2. Full successful QR pairing + offer/answer + desktop diagnostics subscription/metrics
            val answerSent = CountDownLatch(1)
            val diagSubscribed = CountDownLatch(1)
            var savedResumeKey = ""
            var liveSessionRef: SignalingSession? = null
            val liveSession = SignalingSession(
                scope = scope,
                transport = LanWebSocketClient(),
                endpoint = parsed.endpoint,
                initialPairingCode = parsed.pairingCode,
                initialResumeKey = null,
                onEvent = { ev ->
                    when (ev) {
                        is SignalingEvent.Authenticated -> savedResumeKey = ev.resumeKey
                        SignalingEvent.AnswerSent -> answerSent.countDown()
                        is SignalingEvent.DiagnosticsSubscriptionChanged -> {
                            if (ev.active) diagSubscribed.countDown()
                        }
                        else -> Unit
                    }
                },
                onOffer = { offerSdp ->
                    assertTrue(offerSdp.contains(lanIp))
                    Result.success(
                        listOf(
                            "v=0",
                            "o=- 200 2 IN IP4 127.0.0.1",
                            "s=-",
                            "t=0 0",
                            "m=video 9 UDP/TLS/RTP/SAVPF 96",
                            "c=IN IP4 0.0.0.0",
                            "a=recvonly",
                            "a=candidate:1 1 udp 1 192.168.1.99 12345 typ host",
                            "a=end-of-candidates",
                            "",
                        ).joinToString("\r\n"),
                    )
                },
            )
            liveSessionRef = liveSession
            liveSession.start()

            assertTrue("Expected signed answer to be sent", answerSent.await(5, TimeUnit.SECONDS))
            assertTrue("Expected non-empty resumeKey", savedResumeKey.length == 64)

            // Confirm real LocalServer validated the HMAC signature and SDP invariants!
            val serverSawAnswer = awaitServerEvent { ev ->
                ev["kind"] == "sender" && (ev["signal"] as? Map<*, *>)?.get("type") == "answer"
            }
            @Suppress("UNCHECKED_CAST")
            val answerSignal = serverSawAnswer["signal"] as Map<String, Any?>
            assertTrue((answerSignal["sdp"] as String).contains("a=recvonly"))

            // Trigger real desktop diagnostics subscription and verify signed metrics acceptance
            sendCommand("""{"cmd":"inspect","active":true}""")
            assertTrue("Expected diagnostics subscription", diagSubscribed.await(5, TimeUnit.SECONDS))
            assertTrue(liveSessionRef.sendDesktopDiagnostics("""{"decode":59.9,"shown":59.8,"width":1920,"height":1080,"decoder":"c2.qti.avc.decoder"}"""))

            val serverSawMetrics = awaitServerEvent { ev ->
                ev["kind"] == "sender" && (ev["signal"] as? Map<*, *>)?.get("type") == "metrics"
            }
            @Suppress("UNCHECKED_CAST")
            val metricsSignal = serverSawMetrics["signal"] as Map<String, Any?>
            @Suppress("UNCHECKED_CAST")
            val metricsData = metricsSignal["data"] as Map<String, Any?>
            assertEquals(1920L, metricsData["width"])
            assertEquals(1080L, metricsData["height"])
            assertEquals("c2.qti.avc.decoder", metricsData["decoder"])

            // 3. Drop connection and auto-resume using saved resumeKey (no one-time code needed!)
            liveSession.close()
            awaitServerEvent { ev ->
                ev["kind"] == "sender" && (ev["signal"] as? Map<*, *>)?.get("type") == "leave"
            }

            val resumedAnswerSent = CountDownLatch(1)
            val resumedSession = SignalingSession(
                scope = scope,
                transport = LanWebSocketClient(),
                endpoint = parsed.endpoint,
                initialPairingCode = null,
                initialResumeKey = savedResumeKey,
                onEvent = { ev -> if (ev is SignalingEvent.AnswerSent) resumedAnswerSent.countDown() },
                onOffer = {
                    Result.success("v=0\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\na=recvonly\r\n")
                },
            )
            resumedSession.start()
            assertTrue("Resume with saved key should complete offer/answer", resumedAnswerSent.await(5, TimeUnit.SECONDS))
            resumedSession.close()

            // 4. Server reset revokes previous resumeKey and issues a new code; expiring new code fails with 4003
            sendCommand("""{"cmd":"reset"}""")
            val resetEvent = awaitServerEvent { it["kind"] == "reset" }
            val resetParsed = EndpointParser.parseQrPayload(resetEvent["url"] as String).getOrThrow()

            val revokedRejected = CountDownLatch(1)
            val revokedSession = SignalingSession(
                scope = scope,
                transport = LanWebSocketClient(),
                endpoint = parsed.endpoint,
                initialPairingCode = null,
                initialResumeKey = savedResumeKey,
                onEvent = { ev -> if (ev is SignalingEvent.AuthRejected) revokedRejected.countDown() },
                onOffer = { Result.success("") },
            )
            revokedSession.start()
            assertTrue("Revoked resumeKey must emit AuthRejected", revokedRejected.await(5, TimeUnit.SECONDS))
            revokedSession.close()

            // 5. Expired code must be rejected with 4003 by real LocalServer
            sendCommand("""{"cmd":"expire"}""")
            awaitServerEvent { it["kind"] == "expired" }
            val expiredRejected = CountDownLatch(1)
            val expiredSession = SignalingSession(
                scope = scope,
                transport = LanWebSocketClient(),
                endpoint = resetParsed.endpoint,
                initialPairingCode = resetParsed.pairingCode,
                initialResumeKey = null,
                onEvent = { ev -> if (ev is SignalingEvent.AuthRejected) expiredRejected.countDown() },
                onOffer = { Result.success("") },
            )
            expiredSession.start()
            assertTrue("Expired code must emit AuthRejected", expiredRejected.await(5, TimeUnit.SECONDS))
            expiredSession.close()
        } finally {
            runCatching { sendCommand("""{"cmd":"stop"}""") }
            process.waitFor(3, TimeUnit.SECONDS)
            if (process.isAlive) process.destroyForcibly()
            scope.cancel()
            readerThread.interrupt()
        }
    }

    private fun findExtendNodeRepoRoot(): File? {
        val candidates = listOf(
            File("../../.."),
            File("../../../.."),
            File("../../../../extend"),
            File("d:/codexyo/extend"),
        )
        return candidates
            .map { it.canonicalFile }
            .firstOrNull { dir ->
                File(dir, "app/server.js").isFile && File(dir, "node_modules/ws/package.json").isFile
            }
    }

    private fun findRfc1918Nic(): Pair<String, String>? {
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
        while (interfaces.hasMoreElements()) {
            val nic = interfaces.nextElement()
            if (!nic.isUp || nic.isLoopback) continue
            for (ifaceAddr in nic.interfaceAddresses) {
                val addr = ifaceAddr.address as? Inet4Address ?: continue
                val host = addr.hostAddress ?: continue
                if (!LanAddressValidator.isPrivateIpv4(host)) continue
                val prefix = ifaceAddr.networkPrefixLength.toInt()
                if (prefix !in 8..30) continue
                val maskInt = (-1 shl (32 - prefix))
                val maskStr = "${(maskInt ushr 24) and 0xFF}.${(maskInt ushr 16) and 0xFF}.${(maskInt ushr 8) and 0xFF}.${maskInt and 0xFF}"
                return host to maskStr
            }
        }
        return null
    }
}
