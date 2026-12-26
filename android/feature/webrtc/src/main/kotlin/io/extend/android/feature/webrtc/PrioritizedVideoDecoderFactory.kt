package io.extend.android.feature.webrtc

import org.webrtc.EglBase
import org.webrtc.LowLatencyHardwareDecoderFactory
import org.webrtc.PlatformSoftwareVideoDecoderFactory
import org.webrtc.SoftwareVideoDecoderFactory
import org.webrtc.VideoCodecInfo
import org.webrtc.VideoDecoder
import org.webrtc.VideoDecoderFactory
import org.webrtc.VideoDecoderFallback

// The bundled native software factory need not contain AVC. Android's software
// MediaCodec implementation is exposed by a separate WebRTC factory.
internal class PrioritizedVideoDecoderFactory(
    private val preferHardwareH264Provider: () -> Boolean,
    private val hardware: VideoDecoderFactory,
    private val platform: VideoDecoderFactory,
    private val software: VideoDecoderFactory,
    private val lowLatency: VideoDecoderFactory? = null,
) : VideoDecoderFactory {
    constructor(
        eglContext: EglBase.Context,
        preferHardwareH264Provider: () -> Boolean,
        onDecoderConfigured: ((String) -> Unit)? = null,
        onOutputTimestampNs: ((Long) -> Unit)? = null,
    ) : this(
        preferHardwareH264Provider,
        LowLatencyHardwareDecoderFactory(eglContext, onDecoderConfigured, onOutputTimestampNs),
        BaselineCompatibleDecoderFactory(PlatformSoftwareVideoDecoderFactory(eglContext)),
        SoftwareVideoDecoderFactory(),
        null,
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

// Android's platform software H.264 decoder (c2.android.avc.decoder) supports Baseline 42001f
// as well as Constrained Baseline 42e01f, allowing Windows NVENC even when SW Android decode is chosen.
private class BaselineCompatibleDecoderFactory(
    private val delegate: VideoDecoderFactory,
) : VideoDecoderFactory {
    override fun createDecoder(codecInfo: VideoCodecInfo): VideoDecoder? = delegate.createDecoder(codecInfo)

    override fun getSupportedCodecs(): Array<VideoCodecInfo> {
        val base = try { delegate.supportedCodecs.toList() } catch (_: RuntimeException) { return emptyArray() }
        val hasH264 = base.any { it.name.equals("H264", ignoreCase = true) }
        val hasBaseline = base.any {
            it.name.equals("H264", ignoreCase = true) && it.params["profile-level-id"]?.startsWith("4200", true) == true
        }
        if (!hasH264 || hasBaseline) return base.toTypedArray()
        val baseline = VideoCodecInfo("H264", LowLatencyHardwareDecoderFactory.h264Params("42001f"), emptyList())
        return (listOf(baseline) + base).toTypedArray()
    }
}
