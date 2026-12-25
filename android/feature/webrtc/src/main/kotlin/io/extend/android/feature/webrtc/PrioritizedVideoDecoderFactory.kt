package io.extend.android.feature.webrtc

import android.media.MediaCodecInfo
import android.os.Build
import org.webrtc.EglBase
import org.webrtc.HardwareVideoDecoderFactory
import org.webrtc.Predicate
import org.webrtc.PlatformSoftwareVideoDecoderFactory
import org.webrtc.VideoDecoderFallback
import org.webrtc.SoftwareVideoDecoderFactory
import org.webrtc.VideoCodecInfo
import org.webrtc.VideoDecoder
import org.webrtc.VideoDecoderFactory

// The bundled native software factory need not contain AVC. Android's software
// MediaCodec implementation is exposed by a separate WebRTC factory.
internal class PrioritizedVideoDecoderFactory(
    private val preferHardwareH264Provider: () -> Boolean,
    private val hardware: VideoDecoderFactory,
    private val platform: VideoDecoderFactory,
    private val software: VideoDecoderFactory,
    private val lowLatency: VideoDecoderFactory? = null,
) : VideoDecoderFactory {
    constructor(eglContext: EglBase.Context, preferHardwareH264Provider: () -> Boolean) : this(
        preferHardwareH264Provider,
        HardwareVideoDecoderFactory(eglContext),
        PlatformSoftwareVideoDecoderFactory(eglContext),
        SoftwareVideoDecoderFactory(),
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HardwareVideoDecoderFactory(
                eglContext,
                Predicate { info: MediaCodecInfo ->
                    kotlin.runCatching {
                        info.getCapabilitiesForType("video/avc")
                            .isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)
                    }.getOrDefault(false)
                },
            )
        } else null,
    )

    private fun VideoDecoderFactory.tryCreate(codec: VideoCodecInfo) =
        try { createDecoder(codec) } catch (_: RuntimeException) { null }

    override fun createDecoder(codecInfo: VideoCodecInfo): VideoDecoder? {
        val avc = codecInfo.name.equals("H264", ignoreCase = true)
        val hw = (if (avc) lowLatency?.tryCreate(codecInfo) else null) ?: hardware.tryCreate(codecInfo)
        val sw = if (avc) {
            platform.tryCreate(codecInfo) ?: software.tryCreate(codecInfo)
        } else {
            software.tryCreate(codecInfo) ?: platform.tryCreate(codecInfo)
        }
        // A non-null hardware decoder can still fail during initDecode or decode.
        // M150's wrapper takes (fallback, primary), in that order.
        if (hw == null || sw == null) return hw ?: sw
        return if (avc && !preferHardwareH264Provider()) VideoDecoderFallback(hw, sw)
        else VideoDecoderFallback(sw, hw)
    }

    override fun getSupportedCodecs(): Array<VideoCodecInfo> {
        val preferHw = preferHardwareH264Provider()
        val factories = if (preferHw) listOfNotNull(lowLatency, hardware, platform, software)
            else listOfNotNull(platform, software, lowLatency, hardware)
        val codecs = factories.flatMap {
            try { it.supportedCodecs.toList() } catch (_: RuntimeException) { emptyList() }
        }.distinctBy { it.name.lowercase() to it.params }
        return codecs.sortedByDescending { preferHw && it.name.equals("H264", true) }.toTypedArray()
    }
}
