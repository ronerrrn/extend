package io.extend.android.core.protocol

/**
 * Transport abstraction for Extend signaling.
 * v0.3 provides [LanWebSocketClient] for RFC 1918 LAN WebSockets.
 * Future versions can plug in USB / ADB-forwarded transports without changing [SignalingSession].
 */
interface SignalingTransport {
    interface Listener {
        fun onOpen()
        fun onTextMessage(text: String)
        fun onClosed(code: Int, reason: String)
        fun onFailure(error: Throwable)
    }

    fun connect(endpoint: ExtendEndpoint, listener: Listener)
    fun sendText(text: String): Boolean
    fun close(code: Int = NORMAL_CLOSURE, reason: String = "")

    companion object {
        const val NORMAL_CLOSURE = 1000
        const val AUTH_REJECTED_CLOSURE = 4003
    }
}

/**
 * Extension point for future local network auto-discovery (e.g., NSD / mDNS).
 * Intentionally unimplemented in v0.3.
 */
data class DiscoveredHost(
    val name: String,
    val endpoint: ExtendEndpoint,
)

interface HostDiscoveryProvider {
    fun isSupported(): Boolean = false
}

/**
 * Extension points for future bidirectional features:
 * touch/multitouch input, Windows display rotation negotiation, and audio playback.
 * Intentionally unimplemented in v0.3 to keep the media path minimal and compatible with Extend 0.2.
 */
sealed interface RemoteControlCapability {
    data object TouchInput : RemoteControlCapability
    data object MultitouchGestures : RemoteControlCapability
    data object AutoDisplayRotation : RemoteControlCapability
    data object AudioStream : RemoteControlCapability
}

interface RemoteInputSink {
    val supportedCapabilities: Set<RemoteControlCapability> get() = emptySet()
}
