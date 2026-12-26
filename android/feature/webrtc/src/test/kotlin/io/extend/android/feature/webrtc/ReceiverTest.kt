package io.extend.android.feature.webrtc

import org.junit.Assert.*
import org.junit.Test
import org.webrtc.EglRenderer
import org.webrtc.LowLatencyHardwareDecoderFactory
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoCodecInfo
import org.webrtc.VideoDecoder
import org.webrtc.VideoDecoderFactory
import org.webrtc.VideoDecoderFallback
import java.lang.reflect.Proxy

class ReceiverTest {
    @Test fun wifiWithoutInternetBeatsDefaultCellularVpnAndWrongSubnet() {
        val wifi = LanLink("wifi", "192.168.3.8", 24, wifi = true)
        val links = listOf(
            wifi.copy(network = "mobile", cellular = true, isDefault = true),
            wifi.copy(network = "vpn", vpn = true, prefix = 28),
            wifi.copy(network = "other", address = "192.168.4.3"),
            wifi.copy(network = "no route", prefix = 0),
        )
        assertNull(selectLan("192.168.3.7", links))
        assertEquals("wifi", selectLan("192.168.3.7", links + wifi))
        assertNull(selectLan("8.8.8.8", links + wifi))
        val cable = LanLink("wired", "192.168.3.9", 28, ethernet = true)
        assertEquals("wired", selectLan("192.168.3.7", listOf(wifi, cable)))
        assertEquals("wifi", selectLan("192.168.3.17", listOf(cable, wifi)))
    }

    private val avc = VideoCodecInfo("H264", mapOf("profile-level-id" to "42e01f"), emptyList())
    private val vp8 = VideoCodecInfo("VP8", emptyMap(), emptyList())

    private class Factory(private vararg val codecs: VideoCodecInfo) : VideoDecoderFactory {
        val decoder = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(VideoDecoder::class.java)) { _, _, _ ->
            error("Must not decode in JVM tests")
        } as VideoDecoder
        override fun getSupportedCodecs() = codecs.toList().toTypedArray()
        override fun createDecoder(codec: VideoCodecInfo) = decoder.takeIf { codec in codecs }
    }

    @Test fun h264PreferenceControlsPrimaryAndRuntimeFallback() {
        var enabled = true
        val hardware = Factory(avc)
        val fast = Factory(avc)
        val platform = Factory(avc)
        val native = Factory(vp8)
        val factory = PrioritizedVideoDecoderFactory({ enabled }, hardware, platform, native, fast)
        fun checkOrder(primary: VideoDecoder, backup: VideoDecoder) {
            val wrapper = factory.createDecoder(avc) as VideoDecoderFallback
            fun field(name: String) = wrapper.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(wrapper)
            assertSame(primary, field("primary"))
            assertSame(backup, field("fallback"))
        }
        checkOrder(fast.decoder, platform.decoder)
        enabled = false
        checkOrder(platform.decoder, fast.decoder)
        assertSame(native.decoder, factory.createDecoder(vp8))
        assertEquals(2, factory.supportedCodecs.size)
        assertSame(platform.decoder, PrioritizedVideoDecoderFactory({ true }, Factory(), platform, native).createDecoder(avc))
        assertSame(hardware.decoder, PrioritizedVideoDecoderFactory({ false }, hardware, Factory(), native).createDecoder(avc))
        assertNull(PrioritizedVideoDecoderFactory({ false }, Factory(), Factory(), native).createDecoder(avc))
    }

    @Test fun pinnedRendererAndSubmissionCounter() {
        val field = SurfaceViewRenderer::class.java.getDeclaredField("eglRenderer")
        assertTrue(EglRenderer::class.java.isAssignableFrom(field.type))
        val progress = RenderProgress()
        assertEquals(0L, progress.shown)
        listOf(1L, 50_000_001L, 101_000_001L).forEach(progress::submitted)
        assertEquals(3L, progress.shown)
        assertEquals(1L, progress.gapsOver50Ms)
        assertEquals(0L, progress.downstreamGapsOver50Ms)
    }

    @Test fun renderProgressDistinguishesStaticPausesFromDownstreamStalls() {
        val progress = RenderProgress()
        // Active 60 FPS stream: RTP delta is 16.6 ms, wall gap is 62 ms -> downstream stall.
        progress.onFrameInput(rtpTimestampNs = 1_000_000_000L, arrivalNs = 10_000_000L)
        progress.submitted(12_000_000L)
        progress.onFrameInput(rtpTimestampNs = 1_016_666_667L, arrivalNs = 70_000_000L)
        progress.submitted(74_000_000L)
        assertEquals(1L, progress.gapsOver50Ms)
        assertEquals(1L, progress.downstreamGapsOver50Ms)
        assertEquals(62.0, progress.maxGapMs!!, 0.1)

        // Static desktop pause: RTP delta is 900 ms, wall gap is 900 ms -> NOT a downstream stall.
        progress.onFrameInput(rtpTimestampNs = 1_916_666_667L, arrivalNs = 970_000_000L)
        progress.submitted(974_000_000L)
        assertEquals(2L, progress.gapsOver50Ms)
        assertEquals(1L, progress.downstreamGapsOver50Ms)

        // Static pause followed immediately by a second active frame before EGL swap must
        // still classify as static (max RTP delta since last swap is 600 ms > 45 ms).
        progress.onFrameInput(rtpTimestampNs = 2_516_666_667L, arrivalNs = 1_570_000_000L)
        progress.onFrameInput(rtpTimestampNs = 2_533_333_334L, arrivalNs = 1_572_000_000L)
        progress.submitted(1_575_000_000L)
        assertEquals(3L, progress.gapsOver50Ms)
        assertEquals(1L, progress.downstreamGapsOver50Ms)
    }

    @Test fun lowLatencyDecoderAdvertisesHardwareH264ProfilesAndVendorKeys() {
        val profiles = LowLatencyHardwareDecoderFactory.buildH264ProfileLevelIds(
            setOf(1, 2, 8, 0x10000, 0x80000),
        )
        assertEquals(listOf("42001f", "4d001f", "640c1f", "640032", "42e01f"), profiles)

        val qtiKeys = LowLatencyHardwareDecoderFactory.buildLowLatencyFormatKeys(
            codecName = "c2.qti.avc.decoder.low_latency",
            supportsLowLatency = true,
            maxSupportedFps = 960,
            sdkInt = 33,
        )
        assertEquals(0, qtiKeys["priority"])
        assertEquals(1, qtiKeys["low-latency"])
        assertEquals(60, qtiKeys["frame-rate"])
        assertEquals(480, qtiKeys["operating-rate"])
        assertEquals(1, qtiKeys["vendor.qti-ext-dec-low-latency.enable"])
        assertEquals(1, qtiKeys["vendor.qti-ext-dec-picture-order.enable"])

        val oldKeys = LowLatencyHardwareDecoderFactory.buildLowLatencyFormatKeys(
            codecName = "c2.exynos.h264.decoder",
            supportsLowLatency = false,
            maxSupportedFps = null,
            sdkInt = 29,
        )
        assertEquals(0, oldKeys["priority"])
        assertEquals(60, oldKeys["frame-rate"])
        assertNull(oldKeys["low-latency"])
        assertNull(oldKeys["operating-rate"])
        assertEquals(1, oldKeys["vendor.rtc-ext-dec-low-latency.enable"])
    }
}
