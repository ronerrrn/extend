package io.extend.android.core.diagnostics

import io.extend.android.core.protocol.MinimalJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebRtcStatsCalculatorTest {
    @Test
    fun orientationDescribesViewerWindowAndRemainsOptional() {
        val sample = WebRtcStatsCalculator().update(RawWebRtcStatsSample("a", 0.0, frameWidth = 1920, frameHeight = 1080))
        fun feedback(portrait: Boolean?) = MinimalJson.parseObject(WebRtcStatsCalculator.toDesktopFeedbackJson(sample, portrait))
        assertTrue("viewerPortrait" !in feedback(null))
        assertEquals(1L, feedback(true)["viewerPortrait"])
        assertEquals(0L, feedback(false)["viewerPortrait"])
    }

    @Test
    fun missingOutputIsNeverReplacedByDecodeFps() {
        val calc = WebRtcStatsCalculator()
        calc.update(RawWebRtcStatsSample("a", 0.0, framesDecoded = 0))
        val unknown = calc.update(RawWebRtcStatsSample("a", 1000.0, framesDecoded = 50))
        assertEquals(50.0, unknown.decodeFps!!, 0.01)
        assertNull(unknown.effectiveFps)
        calc.update(RawWebRtcStatsSample("a", 2000.0, 100, 40))
        val stalled = calc.update(RawWebRtcStatsSample("a", 3000.0, 150, 40, renderGaps = 3))
        assertEquals(0.0, stalled.renderFps!!, 0.01)
        val data = MinimalJson.parseObject(WebRtcStatsCalculator.toDesktopFeedbackJson(stalled))
        assertEquals(3L, data["renderGaps"])
    }

    @Test
    fun computesIntervalRatiosAndResetsSafelyOnStreamChange() {
        val calc = WebRtcStatsCalculator()

        val first = calc.update(
            RawWebRtcStatsSample(
                inboundId = "RTCInboundRTPVideoStream_1",
                timestampMs = 1000.0,
                framesDecoded = 100,
                framesRendered = 99,
                frameWidth = 1920,
                frameHeight = 1080,
                bytesReceived = 1_000_000,
                totalDecodeTimeSec = 0.250,
                jitterSec = 0.002,
                jitterBufferDelaySec = 0.800,
                jitterBufferEmittedCount = 100,
                totalInterFrameDelaySec = 1.66,
                totalSquaredInterFrameDelaySec2 = 0.028,
                packetsReceived = 1000,
                packetsLost = 2,
                framesDropped = 1,
                freezeCount = 0,
                totalFreezesDurationSec = 0.0,
                codecMimeType = "video/H264",
                decoderImplementation = "c2.qti.avc.decoder",
                powerEfficientDecoder = true,
                currentRoundTripTimeSec = 0.0042,
            ),
        )

        // First sample must not fabricate interval rates
        assertNull(first.decodeFps)
        assertNull(first.renderFps)
        assertNull(first.bitrateMbps)
        assertNull(first.decodeTimeMs)
        assertNull(first.packetLossPercent)
        // Instantaneous and cumulative fields are available immediately
        assertEquals(1920, first.width)
        assertEquals(1080, first.height)
        assertEquals("H264", first.codec)
        assertEquals(DecoderType.HARDWARE, first.decoderType)
        assertEquals(4.2, first.networkRttMs!!, 0.01)
        assertEquals(2.0, first.jitterMs!!, 0.01)

        val second = calc.update(
            RawWebRtcStatsSample(
                inboundId = "RTCInboundRTPVideoStream_1",
                timestampMs = 3000.0, // +2000ms
                framesDecoded = 220, // +120 frames => 60 FPS
                framesRendered = 219, // +120 frames => 60 FPS
                frameWidth = 1920,
                frameHeight = 1080,
                bytesReceived = 4_000_000, // +3,000,000 bytes in 2s => 12.0 Mbps
                totalDecodeTimeSec = 0.490, // +0.240s / 120 frames => 2.0 ms/frame
                jitterSec = 0.0015,
                jitterBufferDelaySec = 1.880, // +1.080s / 120 frames => 9.0 ms
                jitterBufferEmittedCount = 220,
                totalInterFrameDelaySec = 3.66, // +2.0s / 120 => 16.667ms mean
                totalSquaredInterFrameDelaySec2 = 0.062, // +0.034s^2 / 120 => 283.33ms^2
                packetsReceived = 2990, // +1990 packets
                packetsLost = 12, // +10 lost => 10 / 2000 = 0.5%
                framesDropped = 2,
                freezeCount = 1,
                totalFreezesDurationSec = 0.215,
                codecMimeType = "video/H264",
                decoderImplementation = "c2.qti.avc.decoder",
                powerEfficientDecoder = true,
                currentRoundTripTimeSec = 0.003,
            ),
        )

        assertEquals(60.0, second.decodeFps!!, 0.01)
        assertEquals(60.0, second.renderFps!!, 0.01)
        assertEquals(12.0, second.bitrateMbps!!, 0.01)
        assertEquals(2.0, second.decodeTimeMs!!, 0.01)
        assertEquals(9.0, second.jitterBufferMs!!, 0.01)
        assertEquals(0.5, second.packetLossPercent!!, 0.01)
        assertEquals(1L, second.freezeCount)
        assertEquals(215.0, second.totalFreezeDurationMs!!, 0.01)
        assertTrue(second.interFrameVariationMs!! in 2.0..3.0)

        // Desktop feedback JSON matches app/feedback.js bounded schema
        val feedbackJson = WebRtcStatsCalculator.toDesktopFeedbackJson(second)
        assertTrue(feedbackJson.length <= 1500)
        val parsed = MinimalJson.parseObject(feedbackJson)
        assertEquals(60.0, (parsed["decode"] as Number).toDouble(), 0.01)
        assertEquals(60.0, (parsed["shown"] as Number).toDouble(), 0.01)
        assertEquals(1920L, parsed["width"])
        assertEquals(1080L, parsed["height"])
        assertEquals("c2.qti.avc.decoder", parsed["decoder"])

        // New stream id must invalidate interval calculations instead of emitting negative values
        val afterReconnect = calc.update(
            RawWebRtcStatsSample(
                inboundId = "RTCInboundRTPVideoStream_2",
                timestampMs = 4000.0,
                framesDecoded = 5,
                framesRendered = 5,
                bytesReceived = 50_000,
                codecMimeType = "video/VP8",
                decoderImplementation = "libvpx",
                powerEfficientDecoder = false,
            ),
        )
        assertNull(afterReconnect.decodeFps)
        assertNull(afterReconnect.bitrateMbps)
        assertEquals(DecoderType.SOFTWARE, afterReconnect.decoderType)
    }

    @Test
    fun handlesMissingNegativeNonFiniteAndOversizedDecoderSafely() {
        val calc = WebRtcStatsCalculator()
        val longDecoder = "c2.qti.avc.decoder." + "x".repeat(200)

        calc.update(
            RawWebRtcStatsSample(
                inboundId = "s1",
                timestampMs = 5000.0,
                framesDecoded = 50,
                framesRendered = 50,
                bytesReceived = 500_000,
                totalDecodeTimeSec = 0.2,
                jitterSec = Double.NaN,
                currentRoundTripTimeSec = Double.POSITIVE_INFINITY,
                decoderImplementation = longDecoder,
            ),
        )

        // Decreasing timestamp or counters must yield null interval ratios rather than negative values
        val regressed = calc.update(
            RawWebRtcStatsSample(
                inboundId = "s1",
                timestampMs = 5000.0, // dt = 0
                framesDecoded = 40, // decreased
                framesRendered = 40,
                bytesReceived = 400_000,
                totalDecodeTimeSec = 0.1,
                jitterSec = -0.5,
                packetsLost = -3,
                framesDropped = -1,
                freezeCount = -2,
                totalFreezesDurationSec = Double.NaN,
                decoderImplementation = longDecoder,
            ),
        )

        assertNull(regressed.decodeFps)
        assertNull(regressed.renderFps)
        assertNull(regressed.bitrateMbps)
        assertNull(regressed.decodeTimeMs)
        assertNull(regressed.jitterMs)
        assertNull(regressed.packetsLost)
        assertNull(regressed.framesDropped)
        assertNull(regressed.freezeCount)
        assertNull(regressed.totalFreezeDurationMs)
        assertEquals(128, regressed.decoderImplementation!!.length)
        assertEquals(DecoderType.HARDWARE, regressed.decoderType)

        val json = WebRtcStatsCalculator.toDesktopFeedbackJson(regressed)
        assertTrue(json.length <= 1500)
    }

    @Test
    fun classifiesHardwareAndSoftwareDecodersAccurately() {
        assertEquals(DecoderType.HARDWARE, WebRtcStatsCalculator.classifyDecoder("c2.qti.avc.decoder", null))
        assertEquals(DecoderType.HARDWARE, WebRtcStatsCalculator.classifyDecoder("c2.exynos.h264.decoder", null))
        assertEquals(DecoderType.HARDWARE, WebRtcStatsCalculator.classifyDecoder("OMX.MTK.VIDEO.DECODER.AVC", null))
        assertEquals(DecoderType.SOFTWARE, WebRtcStatsCalculator.classifyDecoder("c2.android.avc.decoder", true))
        assertEquals(DecoderType.SOFTWARE, WebRtcStatsCalculator.classifyDecoder("OMX.google.h264.decoder", null))
        assertEquals(DecoderType.SOFTWARE, WebRtcStatsCalculator.classifyDecoder("libvpx", null))
        assertEquals(DecoderType.UNKNOWN, WebRtcStatsCalculator.classifyDecoder(null, null))
    }
}
