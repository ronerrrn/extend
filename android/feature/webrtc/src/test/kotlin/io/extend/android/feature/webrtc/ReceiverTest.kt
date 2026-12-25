package io.extend.android.feature.webrtc

import org.junit.Assert.*
import org.junit.Test
import org.webrtc.EglRenderer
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
    }
}
