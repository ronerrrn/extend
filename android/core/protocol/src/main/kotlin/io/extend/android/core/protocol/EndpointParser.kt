package io.extend.android.core.protocol

import java.net.URI

data class ExtendEndpoint(
    val host: String,
    val port: Int = EndpointParser.DEFAULT_PORT,
) {
    val hostPort: String get() = "$host:$port"
    val origin: String get() = "http://$host:$port"
    val signalUrl: String get() = "ws://$host:$port/signal"
}

data class PairingQrPayload(
    val endpoint: ExtendEndpoint,
    val pairingCode: String,
)

enum class EndpointErrorCode {
    EMPTY_ADDRESS,
    INVALID_URL,
    NON_PRIVATE_IP,
    INVALID_PORT,
    INVALID_PAIRING_CODE,
}

class EndpointParseException(
    val code: EndpointErrorCode,
    message: String,
) : IllegalArgumentException(message)

object PairingCode {
    const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    const val LENGTH = 20

    private val allowedChars = ALPHABET.toSet()

    fun normalize(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            if (!ch.isWhitespace() && ch != '-') {
                append(ch.uppercaseChar())
            }
        }
    }

    fun isValid(raw: String): Boolean {
        val normalized = normalize(raw)
        if (normalized.length != LENGTH) return false
        return normalized.all { it in allowedChars }
    }

    fun formatGrouped(raw: String): String {
        val normalized = normalize(raw)
        if (normalized.isEmpty()) return ""
        return normalized.chunked(4).joinToString(" ")
    }
}

object LanAddressValidator {
    /**
     * Parses a strict dotted-quad IPv4 literal and returns its 4 bytes ONLY if it belongs
     * to RFC 1918 private LAN space (10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16).
     * Rejects hostnames, public IPs, loopback, link-local, and malformed literals.
     */
    fun parsePrivateIpv4Bytes(host: String): ByteArray? {
        val octets = parseIpv4Bytes(host) ?: return null
        return if (isRfc1918(octets)) octets else null
    }

    fun isPrivateIpv4(host: String): Boolean = parsePrivateIpv4Bytes(host) != null

    internal fun parseIpv4Bytes(host: String): ByteArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3) return null
            if (part.length > 1 && part[0] == '0') return null
            var value = 0
            for (ch in part) {
                if (ch !in '0'..'9') return null
                value = value * 10 + (ch - '0')
            }
            if (value !in 0..255) return null
            bytes[i] = value.toByte()
        }
        return bytes
    }

    private fun isRfc1918(bytes: ByteArray): Boolean {
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        return when {
            b0 == 10 -> true
            b0 == 192 && b1 == 168 -> true
            b0 == 172 && b1 in 16..31 -> true
            else -> false
        }
    }
}

object EndpointParser {
    const val DEFAULT_PORT = 8787

    fun parseQrPayload(raw: String): Result<PairingQrPayload> = runCatching {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            throw EndpointParseException(EndpointErrorCode.INVALID_URL, "Пустой QR-код")
        }
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            throw EndpointParseException(EndpointErrorCode.INVALID_URL, "Неверный формат QR-кода Extend")
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "ws") {
            throw EndpointParseException(EndpointErrorCode.INVALID_URL, "Ожидается локальная ссылка Extend")
        }
        val path = uri.rawPath.orEmpty()
        if (path.isNotEmpty() && path != "/") {
            throw EndpointParseException(EndpointErrorCode.INVALID_URL, "Неподдерживаемый путь в QR-коде")
        }
        if (!uri.rawQuery.isNullOrEmpty() || !uri.rawUserInfo.isNullOrEmpty()) {
            throw EndpointParseException(EndpointErrorCode.INVALID_URL, "Некорректные параметры в QR-коде")
        }
        val host = uri.host?.trim().orEmpty()
        if (!LanAddressValidator.isPrivateIpv4(host)) {
            throw EndpointParseException(
                EndpointErrorCode.NON_PRIVATE_IP,
                "Разрешены только локальные IPv4-адреса (10.x, 172.16–31.x, 192.168.x)",
            )
        }
        val port = if (uri.port == -1) DEFAULT_PORT else uri.port
        if (port !in 1..65535) {
            throw EndpointParseException(EndpointErrorCode.INVALID_PORT, "Порт вне допустимого диапазона")
        }
        val fragment = uri.rawFragment.orEmpty()
        val normalizedCode = PairingCode.normalize(fragment)
        if (!PairingCode.isValid(normalizedCode)) {
            throw EndpointParseException(
                EndpointErrorCode.INVALID_PAIRING_CODE,
                "В QR-коде отсутствует корректный 20-символьный код сопряжения",
            )
        }
        PairingQrPayload(
            endpoint = ExtendEndpoint(host = host, port = port),
            pairingCode = normalizedCode,
        )
    }

    fun parseEndpointOnly(addressInput: String): Result<ExtendEndpoint> = runCatching {
        val trimmed = addressInput.trim()
        if (trimmed.isEmpty()) {
            throw EndpointParseException(EndpointErrorCode.EMPTY_ADDRESS, "Введите IP-адрес компьютера")
        }

        val normalized = if ("://" in trimmed) trimmed else "http://$trimmed"
        val uri = try {
            URI(normalized)
        } catch (_: Exception) {
            throw EndpointParseException(EndpointErrorCode.INVALID_URL, "Некорректный адрес компьютера")
        }

        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "ws") {
            throw EndpointParseException(EndpointErrorCode.INVALID_URL, "Поддерживается только локальный адрес Extend")
        }
        if (!uri.rawUserInfo.isNullOrEmpty() || !uri.rawQuery.isNullOrEmpty()) {
            throw EndpointParseException(EndpointErrorCode.INVALID_URL, "Укажите только IP-адрес и порт")
        }
        val path = uri.rawPath.orEmpty()
        if (path.isNotEmpty() && path != "/") {
            throw EndpointParseException(EndpointErrorCode.INVALID_URL, "Укажите только IP-адрес и порт")
        }

        val host = uri.host?.trim().orEmpty()
        if (!LanAddressValidator.isPrivateIpv4(host)) {
            throw EndpointParseException(
                EndpointErrorCode.NON_PRIVATE_IP,
                "Укажите локальный IPv4-адрес компьютера в вашей сети (например, 192.168.1.42)",
            )
        }

        val port = if (uri.port == -1) DEFAULT_PORT else uri.port
        if (port !in 1..65535) {
            throw EndpointParseException(EndpointErrorCode.INVALID_PORT, "Порт должен быть в диапазоне 1–65535")
        }

        ExtendEndpoint(host = host, port = port)
    }

    fun parseManualInput(addressInput: String, codeInput: String): Result<PairingQrPayload> = runCatching {
        val endpoint = parseEndpointOnly(addressInput).getOrThrow()
        val normalizedCode = PairingCode.normalize(codeInput)
        if (!PairingCode.isValid(normalizedCode)) {
            throw EndpointParseException(
                EndpointErrorCode.INVALID_PAIRING_CODE,
                "Проверьте 20 символов кода сопряжения из окна Extend",
            )
        }
        PairingQrPayload(endpoint = endpoint, pairingCode = normalizedCode)
    }
}
