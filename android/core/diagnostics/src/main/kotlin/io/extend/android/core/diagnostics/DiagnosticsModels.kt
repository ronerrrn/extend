package io.extend.android.core.diagnostics

enum class DecoderType {
    HARDWARE,
    SOFTWARE,
    UNKNOWN,
}

data class RawWebRtcStatsSample(
    val inboundId: String,
    val timestampMs: Double,
    val framesDecoded: Long? = null,
    val framesRendered: Long? = null,
    val frameWidth: Int? = null,
    val frameHeight: Int? = null,
    val bytesReceived: Long? = null,
    val totalDecodeTimeSec: Double? = null,
    val jitterSec: Double? = null,
    val jitterBufferDelaySec: Double? = null,
    val jitterBufferEmittedCount: Long? = null,
    val totalInterFrameDelaySec: Double? = null,
    val totalSquaredInterFrameDelaySec2: Double? = null,
    val packetsReceived: Long? = null,
    val packetsLost: Long? = null,
    val framesDropped: Long? = null,
    val renderGaps: Long? = null,
    val downstreamGaps: Long? = null,
    val maxGapMs: Double? = null,
    val eglMs: Double? = null,
    val freezeCount: Long? = null,
    val totalFreezesDurationSec: Double? = null,
    val codecMimeType: String? = null,
    val decoderImplementation: String? = null,
    val powerEfficientDecoder: Boolean? = null,
    val currentRoundTripTimeSec: Double? = null,
)

data class ReceiverDiagnosticsSnapshot(
    val decodeFps: Double? = null,
    val renderFps: Double? = null,
    val width: Int? = null,
    val height: Int? = null,
    val bitrateMbps: Double? = null,
    val codec: String? = null,
    val decoderImplementation: String? = null,
    val decoderType: DecoderType = DecoderType.UNKNOWN,
    val networkRttMs: Double? = null,
    val jitterMs: Double? = null,
    val jitterBufferMs: Double? = null,
    val interFrameVariationMs: Double? = null,
    val packetsLost: Long? = null,
    val packetLossPercent: Double? = null,
    val framesDropped: Long? = null,
    val renderGaps: Long? = null,
    val downstreamGaps: Long? = null,
    val maxGapMs: Double? = null,
    val eglMs: Double? = null,
    val freezeCount: Long? = null,
    val totalFreezeDurationMs: Double? = null,
    val decodeTimeMs: Double? = null,
) {
    val effectiveFps: Double? get() = renderFps

    companion object {
        val EMPTY = ReceiverDiagnosticsSnapshot()
    }
}
