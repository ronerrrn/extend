package io.extend.android.core.protocol

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Audited, minimal RFC 6455 WebSocket client restricted to literal RFC 1918 LAN IPv4 addresses.
 *
 * Security properties:
 * - Zero DNS lookups: resolves literal IPv4 octets via [InetAddress.getByAddress].
 * - Rejects public IPs, hostnames, link-local, and loopback (except internal unit tests).
 * - Sends explicit `Host` and `Origin` headers matching Extend desktop's strict upgrade checks.
 * - Caps payload sizes at 65,536 bytes (matching app/server.js `maxPayload: 65536`).
 * - Keeps Android's global `cleartextTrafficPermitted="false"` intact for all HTTP stacks.
 */
class LanWebSocketClient internal constructor(
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    private val allowLoopbackForTests: Boolean = false,
) : SignalingTransport {

    constructor(
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    ) : this(
        connectTimeoutMs = connectTimeoutMs,
        readTimeoutMs = readTimeoutMs,
        allowLoopbackForTests = false,
    )

    private val random = SecureRandom()
    private val writeLock = Any()
    private val closed = AtomicBoolean(false)

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var output: OutputStream? = null

    override fun connect(endpoint: ExtendEndpoint, listener: SignalingTransport.Listener) {
        closed.set(false)
        val ipBytes = resolveAllowedIpv4(endpoint.host)
        if (ipBytes == null) {
            listener.onFailure(
                SecurityException("Запрещён нелокальный адрес: ${endpoint.host}"),
            )
            return
        }

        thread(
            start = true,
            isDaemon = true,
            name = "extend-ws-${endpoint.host}:${endpoint.port}",
        ) {
            runConnectionLoop(endpoint, ipBytes, listener)
        }
    }

    override fun sendText(text: String): Boolean {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_PAYLOAD_BYTES) return false
        return sendFrame(OPCODE_TEXT, bytes)
    }

    override fun close(code: Int, reason: String) {
        if (!closed.compareAndSet(false, true)) return
        runCatching {
            val reasonBytes = reason.toByteArray(Charsets.UTF_8)
            val safeReasonLen = minOf(reasonBytes.size, 123)
            val payload = ByteArray(2 + safeReasonLen)
            payload[0] = ((code ushr 8) and 0xFF).toByte()
            payload[1] = (code and 0xFF).toByte()
            if (safeReasonLen > 0) {
                System.arraycopy(reasonBytes, 0, payload, 2, safeReasonLen)
            }
            sendFrameRaw(OPCODE_CLOSE, payload)
        }
        closeSocketQuietly()
    }

    private fun resolveAllowedIpv4(host: String): ByteArray? {
        val rfc1918 = LanAddressValidator.parsePrivateIpv4Bytes(host)
        if (rfc1918 != null) return rfc1918
        if (allowLoopbackForTests && host == "127.0.0.1") {
            return byteArrayOf(127, 0, 0, 1)
        }
        return null
    }

    private fun runConnectionLoop(
        endpoint: ExtendEndpoint,
        ipBytes: ByteArray,
        listener: SignalingTransport.Listener,
    ) {
        var opened = false
        try {
            val address = InetAddress.getByAddress(ipBytes)
            val sock = Socket()
            sock.tcpNoDelay = true
            sock.connect(InetSocketAddress(address, endpoint.port), connectTimeoutMs)
            sock.soTimeout = readTimeoutMs
            socket = sock

            val input = BufferedInputStream(sock.getInputStream(), 8192)
            val out = sock.getOutputStream()
            output = out

            performHandshake(endpoint, input, out)
            if (closed.get()) {
                closeSocketQuietly()
                return
            }

            opened = true
            listener.onOpen()
            readFrames(input, listener)
        } catch (t: Throwable) {
            if (!closed.get()) {
                closed.set(true)
                closeSocketQuietly()
                if (opened) {
                    listener.onFailure(t)
                } else {
                    listener.onFailure(t)
                }
            }
        } finally {
            closeSocketQuietly()
        }
    }

    private fun performHandshake(
        endpoint: ExtendEndpoint,
        input: BufferedInputStream,
        out: OutputStream,
    ) {
        val nonce = ByteArray(16)
        random.nextBytes(nonce)
        val wsKey = Base64.getEncoder().encodeToString(nonce)

        val request = buildString {
            append("GET /signal HTTP/1.1\r\n")
            append("Host: ").append(endpoint.hostPort).append("\r\n")
            append("Origin: ").append(endpoint.origin).append("\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: ").append(wsKey).append("\r\n")
            append("Sec-WebSocket-Version: 13\r\n")
            append("\r\n")
        }
        out.write(request.toByteArray(Charsets.US_ASCII))
        out.flush()

        val statusLine = readAsciiLine(input)
            ?: throw EOFException("Сервер закрыл соединение во время рукопожатия")
        if (!statusLine.startsWith("HTTP/1.1 101 ") && !statusLine.startsWith("HTTP/1.0 101 ")) {
            throw IOException("Отклонено сервером Extend: $statusLine")
        }

        val headers = HashMap<String, String>()
        var count = 0
        while (true) {
            val line = readAsciiLine(input) ?: throw EOFException("Незавершённые HTTP-заголовки")
            if (line.isEmpty()) break
            if (++count > MAX_HEADERS) throw IOException("Слишком много заголовков ответа")
            val sep = line.indexOf(':')
            if (sep > 0) {
                val name = line.substring(0, sep).trim().lowercase()
                val value = line.substring(sep + 1).trim()
                headers[name] = value
            }
        }

        val upgrade = headers["upgrade"]
        val connection = headers["connection"]
        val accept = headers["sec-websocket-accept"]
        val expectedAccept = computeWebSocketAccept(wsKey)

        if (!"websocket".equals(upgrade, ignoreCase = true) ||
            connection == null || !connection.lowercase().contains("upgrade") ||
            accept != expectedAccept
        ) {
            throw IOException("Некорректный WebSocket-ответ сервера")
        }
    }

    private fun readFrames(
        input: BufferedInputStream,
        listener: SignalingTransport.Listener,
    ) {
        var fragmentBuffer: ByteArrayOutputStream? = null

        while (!closed.get()) {
            val b0 = input.read()
            if (b0 == -1) {
                if (closed.compareAndSet(false, true)) {
                    listener.onClosed(1006, "Соединение закрыто сервером")
                }
                return
            }
            val b1 = readByteStrict(input)

            val fin = (b0 and 0x80) != 0
            val rsv = b0 and 0x70
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            var payloadLen = (b1 and 0x7F).toLong()

            if (rsv != 0) throw IOException("Неподдерживаемые расширения WebSocket")
            if (masked) throw IOException("Некорректный маскированный кадр от сервера")

            when (payloadLen) {
                126L -> {
                    val hi = readByteStrict(input)
                    val lo = readByteStrict(input)
                    payloadLen = ((hi shl 8) or lo).toLong()
                }
                127L -> {
                    var len = 0L
                    for (i in 0 until 8) {
                        len = (len shl 8) or readByteStrict(input).toLong()
                    }
                    if (len < 0) throw IOException("Некорректная длина кадра")
                    payloadLen = len
                }
            }

            val isControl = (opcode and 0x08) != 0
            if (isControl && (!fin || payloadLen > 125)) {
                throw IOException("Некорректный управляющий кадр WebSocket")
            }
            if (payloadLen > MAX_PAYLOAD_BYTES) {
                throw IOException("Превышен максимальный размер сообщения WebSocket")
            }

            val payload = ByteArray(payloadLen.toInt())
            readFully(input, payload)

            when (opcode) {
                OPCODE_PING -> {
                    sendFrame(OPCODE_PONG, payload)
                }
                OPCODE_PONG -> {
                    // Heartbeat acknowledged.
                }
                OPCODE_CLOSE -> {
                    val closeCode = if (payload.size >= 2) {
                        ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
                    } else {
                        1005
                    }
                    val closeReason = if (payload.size > 2) {
                        String(payload, 2, payload.size - 2, Charsets.UTF_8)
                    } else {
                        ""
                    }
                    if (closed.compareAndSet(false, true)) {
                        runCatching { sendFrameRaw(OPCODE_CLOSE, payload.copyOf(minOf(payload.size, 2))) }
                        closeSocketQuietly()
                        listener.onClosed(closeCode, closeReason)
                    }
                    return
                }
                OPCODE_TEXT -> {
                    if (fragmentBuffer != null) throw IOException("Незавершённое фрагментированное сообщение")
                    if (fin) {
                        listener.onTextMessage(String(payload, Charsets.UTF_8))
                    } else {
                        fragmentBuffer = ByteArrayOutputStream(payload.size).apply { write(payload) }
                    }
                }
                OPCODE_CONTINUATION -> {
                    val buf = fragmentBuffer ?: throw IOException("Неожиданный кадр продолжения")
                    if (buf.size() + payload.size > MAX_PAYLOAD_BYTES) {
                        throw IOException("Превышен лимит размера фрагментированного сообщения")
                    }
                    buf.write(payload)
                    if (fin) {
                        val text = buf.toString(Charsets.UTF_8.name())
                        fragmentBuffer = null
                        listener.onTextMessage(text)
                    }
                }
                OPCODE_BINARY -> {
                    close(1003, "Binary frames are unsupported")
                    listener.onFailure(IOException("Бинарные сообщения не поддерживаются протоколом"))
                    return
                }
                else -> throw IOException("Неизвестный opcode WebSocket: $opcode")
            }
        }
    }

    private fun sendFrame(opcode: Int, payload: ByteArray): Boolean {
        if (closed.get()) return false
        return try {
            sendFrameRaw(opcode, payload)
            true
        } catch (_: IOException) {
            false
        }
    }

    private fun sendFrameRaw(opcode: Int, payload: ByteArray) {
        val out = output ?: throw IOException("Соединение не установлено")
        val mask = ByteArray(4)
        random.nextBytes(mask)

        val headerLen = when {
            payload.size <= 125 -> 2
            payload.size <= 65535 -> 4
            else -> 10
        }
        val frame = ByteArray(headerLen + 4 + payload.size)
        frame[0] = (0x80 or (opcode and 0x0F)).toByte()

        var offset = 2
        when {
            payload.size <= 125 -> {
                frame[1] = (0x80 or payload.size).toByte()
            }
            payload.size <= 65535 -> {
                frame[1] = (0x80 or 126).toByte()
                frame[2] = ((payload.size ushr 8) and 0xFF).toByte()
                frame[3] = (payload.size and 0xFF).toByte()
                offset = 4
            }
            else -> {
                frame[1] = (0x80 or 127).toByte()
                val len = payload.size.toLong()
                for (i in 0 until 8) {
                    frame[2 + i] = ((len ushr (56 - i * 8)) and 0xFF).toByte()
                }
                offset = 10
            }
        }

        System.arraycopy(mask, 0, frame, offset, 4)
        offset += 4
        for (i in payload.indices) {
            frame[offset + i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
        }

        synchronized(writeLock) {
            out.write(frame)
            out.flush()
        }
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream(128)
        while (true) {
            val ch = input.read()
            if (ch == -1) {
                return if (buf.size() == 0) null else buf.toString(Charsets.US_ASCII.name())
            }
            if (ch == '\n'.code) {
                val bytes = buf.toByteArray()
                val len = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) {
                    bytes.size - 1
                } else {
                    bytes.size
                }
                return String(bytes, 0, len, Charsets.US_ASCII)
            }
            if (buf.size() >= MAX_HEADER_LINE_BYTES) {
                throw IOException("Слишком длинный HTTP-заголовок")
            }
            buf.write(ch)
        }
    }

    private fun readByteStrict(input: BufferedInputStream): Int {
        val value = input.read()
        if (value == -1) throw EOFException("Неожиданный разрыв WebSocket")
        return value
    }

    private fun readFully(input: BufferedInputStream, target: ByteArray) {
        var read = 0
        while (read < target.size) {
            val n = input.read(target, read, target.size - read)
            if (n == -1) throw EOFException("Неожиданный конец кадра WebSocket")
            read += n
        }
    }

    private fun closeSocketQuietly() {
        val s = socket
        socket = null
        output = null
        runCatching { s?.close() }
    }

    companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MS = 6_000
        const val DEFAULT_READ_TIMEOUT_MS = 15_000
        const val MAX_PAYLOAD_BYTES = 65_536
        private const val MAX_HEADERS = 64
        private const val MAX_HEADER_LINE_BYTES = 4096
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        private const val OPCODE_CONTINUATION = 0x0
        private const val OPCODE_TEXT = 0x1
        private const val OPCODE_BINARY = 0x2
        private const val OPCODE_CLOSE = 0x8
        private const val OPCODE_PING = 0x9
        private const val OPCODE_PONG = 0xA

        internal fun computeWebSocketAccept(key: String): String {
            val sha1 = MessageDigest.getInstance("SHA-1")
            val digest = sha1.digest((key + WS_GUID).toByteArray(Charsets.US_ASCII))
            return Base64.getEncoder().encodeToString(digest)
        }
    }
}
