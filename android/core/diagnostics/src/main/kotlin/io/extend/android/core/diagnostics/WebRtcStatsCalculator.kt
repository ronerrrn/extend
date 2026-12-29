package io.extend.android.core.diagnostics

import io.extend.android.core.protocol.MinimalJson
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Interval-based receiver statistics calculator matching Extend desktop's app/metrics.js semantics.
 * Missing or reset counters remain null rather than emitting fabricated zeros.
 */
class WebRtcStatsCalculator {
    private var previous: RawWebRtcStatsSample? = null

    fun reset() {
        previous = null
    }

    fun update(current: RawWebRtcStatsSample): ReceiverDiagnosticsSnapshot {
        val prev = previous
        previous = current

        val sameStream = prev != null && prev.inboundId == current.inboundId
        val dtMs = if (sameStream) diffDouble(current.timestampMs, prev!!.timestampMs) else null

        val decodeFps = if (sameStream && dtMs != null && dtMs > 0.0) {
            diffLong(current.framesDecoded, prev!!.framesDecoded)?.let { it * 1000.0 / dtMs }
        } else {
            null
        }

        val renderFps = if (sameStream && dtMs != null && dtMs > 0.0) {
            diffLong(current.framesRendered, prev!!.framesRendered)?.let { it * 1000.0 / dtMs }
        } else {
            null
        }

        val bitrateMbps = if (sameStream && dtMs != null && dtMs > 0.0) {
            diffLong(current.bytesReceived, prev!!.bytesReceived)?.let { it * 0.008 / dtMs }
        } else {
            null
        }

        val decodedDelta = if (sameStream) diffLong(current.framesDecoded, prev!!.framesDecoded) else null
        val decodeTimeMs = if (sameStream && decodedDelta != null && decodedDelta > 0L) {
            diffDouble(current.totalDecodeTimeSec, prev!!.totalDecodeTimeSec)?.let { it * 1000.0 / decodedDelta }
        } else {
            null
        }

        val emittedDelta = if (sameStream) {
            diffLong(current.jitterBufferEmittedCount, prev!!.jitterBufferEmittedCount)
        } else {
            null
        }
        val jitterBufferMs = if (sameStream && emittedDelta != null && emittedDelta > 0L) {
            diffDouble(current.jitterBufferDelaySec, prev!!.jitterBufferDelaySec)?.let { it * 1000.0 / emittedDelta }
        } else {
            null
        }

        val interFrameVariationMs = if (sameStream && decodedDelta != null && decodedDelta > 1L) {
            val meanMs = diffDouble(current.totalInterFrameDelaySec, prev!!.totalInterFrameDelaySec)
                ?.let { it * 1000.0 / decodedDelta }
            val meanSqMs2 = diffDouble(
                current.totalSquaredInterFrameDelaySec2,
                prev.totalSquaredInterFrameDelaySec2,
            )?.let { it * 1_000_000.0 / decodedDelta }
            if (meanMs != null && meanSqMs2 != null) {
                sqrt(max(0.0, meanSqMs2 - meanMs * meanMs))
            } else {
                null
            }
        } else {
            null
        }

        val packetLossPercent = if (sameStream) {
            val rxDelta = diffLong(current.packetsReceived, prev!!.packetsReceived)
            val lostDelta = diffLong(current.packetsLost, prev.packetsLost)
            if (rxDelta != null && lostDelta != null && (rxDelta + lostDelta) > 0L) {
                lostDelta * 100.0 / (rxDelta + lostDelta)
            } else {
                null
            }
        } else {
            null
        }

        val codecShort = current.codecMimeType
            ?.substringAfter('/', missingDelimiterValue = current.codecMimeType)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        val decoderName = current.decoderImplementation
            ?.trim()
            ?.take(128)
            ?.takeIf { it.isNotEmpty() }

        val validWidth = current.frameWidth?.takeIf { it > 0 }
        val validHeight = current.frameHeight?.takeIf { it > 0 }

        return ReceiverDiagnosticsSnapshot(
            decodeFps = finiteOrNull(decodeFps),
            renderFps = finiteOrNull(renderFps),
            width = validWidth,
            height = validHeight,
            bitrateMbps = finiteOrNull(bitrateMbps),
            codec = codecShort,
            decoderImplementation = decoderName,
            decoderType = classifyDecoder(decoderName, current.powerEfficientDecoder),
            networkRttMs = finiteOrNull(current.currentRoundTripTimeSec?.let { it * 1000.0 }),
            jitterMs = finiteOrNull(current.jitterSec?.let { it * 1000.0 }),
            jitterBufferMs = finiteOrNull(jitterBufferMs),
            interFrameVariationMs = finiteOrNull(interFrameVariationMs),
            packetsLost = current.packetsLost?.takeIf { it >= 0L },
            packetLossPercent = finiteOrNull(packetLossPercent),
            renderGaps = current.renderGaps,
            downstreamGaps = current.downstreamGaps,
            maxGapMs = finiteOrNull(current.maxGapMs),
            eglMs = finiteOrNull(current.eglMs),
            framesDropped = current.framesDropped?.takeIf { it >= 0L },
            freezeCount = current.freezeCount?.takeIf { it >= 0L },
            totalFreezeDurationMs = finiteOrNull(current.totalFreezesDurationSec?.let { it * 1000.0 }),
            decodeTimeMs = finiteOrNull(decodeTimeMs),
        )
    }

    companion object {
        private val softwareHints = listOf(
            "c2.android",
            "omx.google",
            "libvpx",
            "openh264",
            "ffmpeg",
            "dav1d",
            "gav1",
            "software",
            "swdecoder",
        )

        private val hardwareHints = listOf(
            "mediacodec",
            "externaldecoder",
            "hardware",
            "c2.qti",
            "c2.exynos",
            "c2.mtk",
            "c2.sec",
            "c2.nvidia",
            "c2.hisilicon",
            "c2.unisoc",
            "c2.amlogic",
            "c2.rk",
            "omx.qcom",
            "omx.exynos",
            "omx.mtk",
            "omx.sec",
            "omx.nvidia",
            "omx.hisi",
        )

        fun classifyDecoder(
            decoderImplementation: String?,
            powerEfficientDecoder: Boolean?,
        ): DecoderType {
            val lower = decoderImplementation?.lowercase().orEmpty()
            if (lower.isNotEmpty()) {
                if (softwareHints.any { it in lower }) return DecoderType.SOFTWARE
                if (hardwareHints.any { it in lower }) return DecoderType.HARDWARE
            }
            return when (powerEfficientDecoder) {
                true -> DecoderType.HARDWARE
                false -> DecoderType.SOFTWARE
                null -> DecoderType.UNKNOWN
            }
        }

        /**
         * Serializes a snapshot into the bounded JSON object accepted by Extend desktop's app/feedback.js.
         */
        fun toDesktopFeedbackJson(snapshot: ReceiverDiagnosticsSnapshot, portrait: Boolean? = null): String {
            val fields = ArrayList<Pair<String, Any?>>(14)
            snapshot.decodeFps?.let { fields.add("decode" to round2(it)) }
            snapshot.renderFps?.let { fields.add("shown" to round2(it)) }
            snapshot.width?.let { fields.add("width" to it) }
            snapshot.height?.let { fields.add("height" to it) }
            snapshot.decodeTimeMs?.let { fields.add("decodeMs" to round2(it)) }
            snapshot.jitterMs?.let { fields.add("jitterMs" to round2(it)) }
            snapshot.jitterBufferMs?.let { fields.add("bufferMs" to round2(it)) }
            snapshot.interFrameVariationMs?.let { fields.add("variationMs" to round2(it)) }
            snapshot.packetsLost?.let { fields.add("lost" to it) }
            snapshot.packetLossPercent?.let { fields.add("loss" to round2(it)) }
            snapshot.renderGaps?.let { fields.add("renderGaps" to it) }
            snapshot.downstreamGaps?.let { fields.add("downstreamGaps" to it) }
            snapshot.maxGapMs?.let { fields.add("maxGapMs" to round2(it)) }
            snapshot.eglMs?.let { fields.add("eglMs" to round2(it)) }
            snapshot.framesDropped?.let { fields.add("dropped" to it) }
            snapshot.freezeCount?.let { fields.add("freezes" to it) }
            snapshot.totalFreezeDurationMs?.let { fields.add("freezeMs" to round2(it)) }
            snapshot.codec?.let { fields.add("codec" to it) }
            when (snapshot.decoderType) {
                DecoderType.HARDWARE -> fields.add("hw" to 1)
                DecoderType.SOFTWARE -> fields.add("hw" to 0)
                DecoderType.UNKNOWN -> Unit
            }
            snapshot.decoderImplementation?.let { fields.add("decoder" to it.take(128)) }
            portrait?.let { fields.add("viewerPortrait" to if (it) 1 else 0) }
            return MinimalJson.writeObject(fields)
        }

        private fun diffLong(now: Long?, before: Long?): Long? {
            if (now == null || before == null || now < before) return null
            return now - before
        }

        private fun diffDouble(now: Double?, before: Double?): Double? {
            if (now == null || before == null || !now.isFinite() || !before.isFinite() || now < before) {
                return null
            }
            return now - before
        }

        private fun finiteOrNull(value: Double?): Double? =
            if (value != null && value.isFinite() && value >= 0.0) value else null

        private fun round2(value: Double): Double = kotlin.math.round(value * 100.0) / 100.0
    }
}
