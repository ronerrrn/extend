package io.extend.android.feature.webrtc

import io.extend.android.core.protocol.ExtendEndpoint

enum class SessionStage {
    CONNECTING_SOCKET,
    AUTHENTICATING,
    NEGOTIATING_WEBRTC,
    WAITING_FIRST_FRAME,
}

data class SessionFailure(
    val title: String,
    val detail: String,
    val requiresNewCode: Boolean,
)

sealed interface DisplaySessionState {
    data object Idle : DisplaySessionState

    data class Connecting(
        val endpoint: ExtendEndpoint,
        val stage: SessionStage,
        val reconnectAttempt: Int = 0,
    ) : DisplaySessionState

    data class Streaming(
        val endpoint: ExtendEndpoint,
        val reconnecting: Boolean = false,
        val reconnectAttempt: Int = 0,
        val videoWidth: Int = 0,
        val videoHeight: Int = 0,
    ) : DisplaySessionState

    data class Failed(
        val endpoint: ExtendEndpoint,
        val failure: SessionFailure,
    ) : DisplaySessionState
}
