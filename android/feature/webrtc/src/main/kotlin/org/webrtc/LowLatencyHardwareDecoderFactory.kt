package org.webrtc

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaCrypto
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer

/**
 * Hardware [VideoDecoderFactory] in package `org.webrtc` that:
 * 1. Prioritizes API 30+ `FEATURE_LowLatency` hardware decoders (e.g. `c2.qti.avc.decoder.low_latency`).
 * 2. Advertises hardware-supported H.264 profiles (`42001f`, `4d001f`, `640c1f`, `640032`, `42e01f`)
 *    so Windows MediaFoundation/NVENC hardware encoding negotiates directly instead of falling back
 *    to software OpenH264 (`42e01f`).
 * 3. Configures MediaCodec with low-latency format keys (`KEY_LOW_LATENCY`, `KEY_PRIORITY`,
 *    bounded `KEY_OPERATING_RATE`, and vendor low-latency hints) with safe progressive fallback.
 */
class LowLatencyHardwareDecoderFactory(
    private val sharedContext: EglBase.Context?,
    private val onDecoderConfigured: ((String) -> Unit)? = null,
    private val onOutputTimestampNs: ((Long) -> Unit)? = null,
) : VideoDecoderFactory {

    override fun createDecoder(codecInfo: VideoCodecInfo): VideoDecoder? {
        val mimeType = runCatching { VideoCodecMimeType.valueOf(codecInfo.name) }.getOrNull() ?: return null
        val info = findBestHardwareCodec(mimeType) ?: return null
        val caps = runCatching { info.getCapabilitiesForType(mimeType.mimeType()) }.getOrNull() ?: return null
        val colorFormat = MediaCodecUtils.selectColorFormat(MediaCodecUtils.DECODER_COLOR_FORMATS, caps) ?: return null
        val supportsLowLatency = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            runCatching { caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency) }.getOrDefault(false)
        val maxFps = runCatching { caps.videoCapabilities?.supportedFrameRates?.upper }.getOrNull()
        val wrapperFactory = MediaCodecWrapperFactory { name ->
            LowLatencyMediaCodecWrapper(
                codec = MediaCodec.createByCodecName(name),
                codecName = name,
                mime = mimeType.mimeType(),
                supportsLowLatency = supportsLowLatency,
                maxSupportedFps = maxFps,
                onConfigured = onDecoderConfigured,
                onOutputTimestampNs = onOutputTimestampNs,
            )
        }
        return AndroidVideoDecoder(wrapperFactory, info.name, mimeType, colorFormat, sharedContext)
    }

    override fun getSupportedCodecs(): Array<VideoCodecInfo> {
        val result = ArrayList<VideoCodecInfo>()
        for (mimeType in SUPPORTED_TYPES) {
            val info = findBestHardwareCodec(mimeType) ?: continue
            val caps = runCatching { info.getCapabilitiesForType(mimeType.mimeType()) }.getOrNull() ?: continue
            if (mimeType == VideoCodecMimeType.H264) {
                val profiles = caps.profileLevels?.map { it.profile }?.toSet().orEmpty()
                for (profileLevelId in buildH264ProfileLevelIds(profiles)) {
                    result.add(VideoCodecInfo(mimeType.name, h264Params(profileLevelId), emptyList()))
                }
            } else {
                result.add(VideoCodecInfo(mimeType.name, MediaCodecUtils.getCodecProperties(mimeType, false), emptyList()))
            }
        }
        return result.toTypedArray()
    }

    private fun findBestHardwareCodec(mimeType: VideoCodecMimeType): MediaCodecInfo? {
        val infos = runCatching { MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos }.getOrNull() ?: return null
        var fallback: MediaCodecInfo? = null
        for (info in infos) {
            if (info == null || info.isEncoder) continue
            if (!MediaCodecUtils.codecSupportsType(info, mimeType)) continue
            if (!MediaCodecUtils.isHardwareAccelerated(info)) continue
            val caps = runCatching { info.getCapabilitiesForType(mimeType.mimeType()) }.getOrNull() ?: continue
            if (MediaCodecUtils.selectColorFormat(MediaCodecUtils.DECODER_COLOR_FORMATS, caps) == null) continue
            // Never pick secure-playback-required decoders for non-DRM WebRTC streams.
            val secureRequired = runCatching {
                caps.isFeatureRequired(MediaCodecInfo.CodecCapabilities.FEATURE_SecurePlayback)
            }.getOrDefault(false)
            if (secureRequired) continue

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val lowLatency = runCatching {
                    caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)
                }.getOrDefault(false)
                if (lowLatency) return info
            }
            if (fallback == null) fallback = info
        }
        return fallback
    }

    private class LowLatencyMediaCodecWrapper(
        private val codec: MediaCodec,
        private val codecName: String,
        private val mime: String,
        private val supportsLowLatency: Boolean,
        private val maxSupportedFps: Int?,
        private val onConfigured: ((String) -> Unit)?,
        private val onOutputTimestampNs: ((Long) -> Unit)?,
    ) : MediaCodecWrapper {

        override fun configure(format: MediaFormat, surface: Surface?, crypto: MediaCrypto?, flags: Int) {
            val fullKeys = buildLowLatencyFormatKeys(
                codecName = codecName,
                supportsLowLatency = supportsLowLatency,
                maxSupportedFps = maxSupportedFps,
                sdkInt = Build.VERSION.SDK_INT,
            )
            val standardKeys = buildStandardLowLatencyFormatKeys(
                supportsLowLatency = supportsLowLatency,
                sdkInt = Build.VERSION.SDK_INT,
            )
            val attempts = listOf(
                "full" to fullKeys,
                "standard" to standardKeys,
                "bare" to emptyMap(),
            ).distinctBy { it.second }

            var lastError: RuntimeException? = null
            for ((tier, keys) in attempts) {
                val candidate = if (keys.isEmpty()) format else copyBaseFormat(format).apply {
                    for ((k, v) in keys) setInteger(k, v)
                }
                try {
                    codec.configure(candidate, surface, crypto, flags)
                    val summary = "$codecName [$tier: ${keys.entries.joinToString(",") { "${it.key}=${it.value}" }}]"
                    Log.i(TAG, "Configured $summary")
                    onConfigured?.invoke(summary)
                    return
                } catch (e: RuntimeException) {
                    lastError = e
                    Log.w(TAG, "configure($codecName, tier=$tier) failed: ${e.message}")
                    runCatching { codec.reset() }
                }
            }
            throw lastError ?: IllegalStateException("MediaCodec.configure failed for $codecName")
        }

        private fun copyBaseFormat(src: MediaFormat): MediaFormat {
            val m = if (src.containsKey(MediaFormat.KEY_MIME)) src.getString(MediaFormat.KEY_MIME) ?: mime else mime
            val w = src.getInteger(MediaFormat.KEY_WIDTH)
            val h = src.getInteger(MediaFormat.KEY_HEIGHT)
            val copy = MediaFormat.createVideoFormat(m, w, h)
            if (src.containsKey(MediaFormat.KEY_COLOR_FORMAT)) {
                copy.setInteger(MediaFormat.KEY_COLOR_FORMAT, src.getInteger(MediaFormat.KEY_COLOR_FORMAT))
            }
            return copy
        }

        override fun start() = codec.start()
        override fun flush() = codec.flush()
        override fun stop() = codec.stop()
        override fun release() = codec.release()
        override fun dequeueInputBuffer(timeoutUs: Long): Int = codec.dequeueInputBuffer(timeoutUs)
        override fun queueInputBuffer(
            inputBufferIndex: Int,
            offset: Int,
            size: Int,
            presentationTimeUs: Long,
            flags: Int,
        ) = codec.queueInputBuffer(inputBufferIndex, offset, size, presentationTimeUs, flags)

        override fun dequeueOutputBuffer(info: MediaCodec.BufferInfo, timeoutUs: Long): Int {
            val rc = codec.dequeueOutputBuffer(info, timeoutUs)
            if (rc >= 0 && info.presentationTimeUs > 0L) {
                // Under WebRTC ZeroPlayoutDelay, VideoFrame.timestampNs is reset to 0 on the
                // render sink; capture the MediaCodec presentation timestamp (RTP capture time)
                // here so RenderProgress still separates static pauses from downstream stalls.
                onOutputTimestampNs?.invoke(info.presentationTimeUs * 1000L)
            }
            return rc
        }

        override fun releaseOutputBuffer(index: Int, render: Boolean) = codec.releaseOutputBuffer(index, render)
        override fun getInputFormat(): MediaFormat = codec.inputFormat
        override fun getOutputFormat(): MediaFormat = codec.outputFormat
        override fun getOutputFormat(index: Int): MediaFormat = codec.getOutputFormat(index)
        override fun getInputBuffer(index: Int): ByteBuffer? = codec.getInputBuffer(index)
        override fun getOutputBuffer(index: Int): ByteBuffer? = codec.getOutputBuffer(index)
        override fun createInputSurface(): Surface = codec.createInputSurface()
        override fun setParameters(params: Bundle) = codec.setParameters(params)
        override fun getCodecInfo(): MediaCodecInfo = codec.codecInfo
    }

    companion object {
        private const val TAG = "ExtendLowLatencyDec"
        private const val AVC_PROFILE_BASELINE = 1
        private const val AVC_PROFILE_MAIN = 2
        private const val AVC_PROFILE_HIGH = 8
        private const val AVC_PROFILE_CONSTRAINED_BASELINE = 0x10000
        private const val AVC_PROFILE_CONSTRAINED_HIGH = 0x80000
        private const val TARGET_FRAME_RATE_FPS = 60
        private const val TARGET_OPERATING_RATE_FPS = 480

        private val SUPPORTED_TYPES = arrayOf(
            VideoCodecMimeType.H264,
            VideoCodecMimeType.VP8,
            VideoCodecMimeType.VP9,
            VideoCodecMimeType.AV1,
            VideoCodecMimeType.H265,
        )

        fun h264Params(profileLevelId: String): Map<String, String> = mapOf(
            "level-asymmetry-allowed" to "1",
            "packetization-mode" to "1",
            "profile-level-id" to profileLevelId,
        )

        /**
         * Returns H.264 SDP profile-level-ids supported by a decoder's [profileLevels] set,
         * prioritizing Baseline (`42001f`) for zero-reorder Windows MFT/NVENC hardware encode,
         * followed by Main (`4d001f`), High (`640c1f`, `640032`), and Constrained Baseline (`42e01f`).
         */
        fun buildH264ProfileLevelIds(supportedProfiles: Set<Int>): List<String> {
            val ids = ArrayList<String>(5)
            if (supportedProfiles.isEmpty() || AVC_PROFILE_BASELINE in supportedProfiles) {
                ids.add("42001f")
            }
            if (AVC_PROFILE_MAIN in supportedProfiles) {
                ids.add("4d001f")
            }
            if (AVC_PROFILE_CONSTRAINED_HIGH in supportedProfiles || AVC_PROFILE_HIGH in supportedProfiles) {
                ids.add("640c1f")
            }
            if (AVC_PROFILE_HIGH in supportedProfiles) {
                ids.add("640032")
            }
            if (supportedProfiles.isEmpty() ||
                AVC_PROFILE_CONSTRAINED_BASELINE in supportedProfiles ||
                AVC_PROFILE_BASELINE in supportedProfiles
            ) {
                ids.add("42e01f")
            }
            if (ids.isEmpty()) ids.add("42e01f")
            return ids
        }

        fun buildStandardLowLatencyFormatKeys(
            supportsLowLatency: Boolean,
            sdkInt: Int,
        ): Map<String, Int> {
            val keys = LinkedHashMap<String, Int>()
            keys["priority"] = 0
            if (sdkInt >= Build.VERSION_CODES.R && supportsLowLatency) {
                keys["low-latency"] = 1
            }
            return keys
        }

        fun buildLowLatencyFormatKeys(
            codecName: String,
            supportsLowLatency: Boolean,
            maxSupportedFps: Int?,
            sdkInt: Int,
        ): Map<String, Int> {
            val keys = LinkedHashMap(buildStandardLowLatencyFormatKeys(supportsLowLatency, sdkInt))
            keys["frame-rate"] = TARGET_FRAME_RATE_FPS
            val opRate = when {
                maxSupportedFps != null && maxSupportedFps >= 60 -> minOf(maxSupportedFps, TARGET_OPERATING_RATE_FPS)
                else -> null
            }
            if (opRate != null) {
                keys["operating-rate"] = opRate
            }
            val lower = codecName.lowercase()
            when {
                lower.startsWith("c2.qti.") || lower.startsWith("omx.qcom.") -> {
                    keys["vendor.qti-ext-dec-low-latency.enable"] = 1
                    keys["vendor.qti-ext-dec-picture-order.enable"] = 1
                }
                lower.startsWith("c2.exynos.") || lower.startsWith("omx.exynos.") -> {
                    keys["vendor.rtc-ext-dec-low-latency.enable"] = 1
                }
                lower.startsWith("c2.mtk.") || lower.startsWith("omx.mtk.") -> {
                    keys["vdec-lowlatency"] = 1
                }
                lower.startsWith("c2.hisi.") || lower.startsWith("omx.hisi.") -> {
                    keys["vendor.hisi-ext-low-latency-video-dec.video-scene-for-low-latency-req"] = 1
                }
            }
            return keys
        }
    }
}
