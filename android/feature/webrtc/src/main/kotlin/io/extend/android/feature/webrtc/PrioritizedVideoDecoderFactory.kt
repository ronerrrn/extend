package io.extend.android.feature.webrtc

import android.media.MediaCodecInfo
import android.os.Build
import org.webrtc.EglBase
import org.webrtc.HardwareVideoDecoderFactory
import org.webrtc.Predicate
import org.webrtc.SoftwareVideoDecoderFactory
import org.webrtc.VideoCodecInfo
import org.webrtc.VideoDecoder
import org.webrtc.VideoDecoderFactory

/**
 * VideoDecoderFactory tuned for low-latency screen streaming:
 * 1. On Android 11+ (API 30+), prefers hardware MediaCodec decoders advertising FEATURE_LowLatency
 *    (e.g. `c2.qti.avc.decoder.low_latency`) via shared EGL textures (zero CPU frame copies).
 * 2. Falls back to standard hardware MediaCodec decoders (H.264 prioritized when enabled).
 * 3. Preserves software fallback (VP8/VP9/AV1) so Windows Extend `--software` mode and devices
 *    without hardware H.264 continue to work seamlessly.
 */
internal class PrioritizedVideoDecoderFactory(
    eglContext: EglBase.Context,
    private val preferHardwareH264Provider: () -> Boolean,
) : VideoDecoderFactory {

    private val lowLatencyHardwareFactory: HardwareVideoDecoderFactory? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HardwareVideoDecoderFactory(
                eglContext,
                Predicate { info: MediaCodecInfo -> supportsLowLatencyFeature(info) },
            )
        } else {
            null
        }

    private val hardwareFactory = HardwareVideoDecoderFactory(eglContext)
    private val softwareFactory = SoftwareVideoDecoderFactory()

    override fun createDecoder(codecInfo: VideoCodecInfo): VideoDecoder? {
        val preferHwH264 = preferHardwareH264Provider()
        val isH264 = codecInfo.name.equals("H264", ignoreCase = true)
        if (!isH264 || preferHwH264) {
            lowLatencyHardwareFactory?.createDecoder(codecInfo)?.let { return it }
            hardwareFactory.createDecoder(codecInfo)?.let { return it }
        }
        return softwareFactory.createDecoder(codecInfo)
            ?: lowLatencyHardwareFactory?.createDecoder(codecInfo)
            ?: hardwareFactory.createDecoder(codecInfo)
    }

    override fun getSupportedCodecs(): Array<VideoCodecInfo> {
        val preferHwH264 = preferHardwareH264Provider()
        val lowLatencyCodecs = lowLatencyHardwareFactory?.supportedCodecs?.toList().orEmpty()
        val hwCodecs = hardwareFactory.supportedCodecs.toList()
        val swCodecs = softwareFactory.supportedCodecs.toList()

        val combinedHw = ArrayList<VideoCodecInfo>(lowLatencyCodecs.size + hwCodecs.size)
        for (codec in lowLatencyCodecs + hwCodecs) {
            if (!containsCodec(combinedHw, codec)) combinedHw.add(codec)
        }

        val ordered = ArrayList<VideoCodecInfo>(combinedHw.size + swCodecs.size)
        if (preferHwH264) {
            combinedHw.filter { it.name.equals("H264", ignoreCase = true) }.forEach { ordered.add(it) }
            combinedHw.filterNot { it.name.equals("H264", ignoreCase = true) }.forEach { ordered.add(it) }
        } else {
            ordered.addAll(combinedHw)
        }

        for (sw in swCodecs) {
            if (!containsCodec(ordered, sw)) {
                ordered.add(sw)
            }
        }
        return ordered.toTypedArray()
    }

    private fun containsCodec(list: List<VideoCodecInfo>, candidate: VideoCodecInfo): Boolean =
        list.any { it.name.equals(candidate.name, ignoreCase = true) && it.params == candidate.params }

    private fun supportsLowLatencyFeature(info: MediaCodecInfo): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return runCatching {
            info.supportedTypes.any { mime ->
                mime.startsWith("video/", ignoreCase = true) &&
                    info.getCapabilitiesForType(mime)
                        .isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)
            }
        }.getOrDefault(false)
    }
}
