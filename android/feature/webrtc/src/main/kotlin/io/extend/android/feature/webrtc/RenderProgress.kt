package io.extend.android.feature.webrtc

import org.webrtc.EglRenderer
import org.webrtc.SurfaceViewRenderer
import java.util.concurrent.atomic.AtomicLong

// In the pinned M150 AAR the persistent RenderListener runs just after
// swapBuffers. SurfaceViewRenderer only exposes bitmap listeners publicly.
// The existing JNI keep rules preserve this field. Do not copy pixels or
// report sink inputs as displayed frames if the SDK changes.
internal fun renderDelegate(view: SurfaceViewRenderer): EglRenderer =
    SurfaceViewRenderer::class.java.getDeclaredField("eglRenderer").let {
        it.isAccessible = true
        it.get(view) as EglRenderer
    }

internal class RenderProgress {
    private val stateLock = Any()
    private val frames = AtomicLong()
    private val gaps = AtomicLong()
    private val downstreamGaps = AtomicLong()
    private val eglWaitSumNs = AtomicLong()
    private val eglWaitCount = AtomicLong()
    private var previousInputRtpNs = 0L
    private var lastInputArrivalNs = 0L
    private var maxInputRtpGapSinceSwapNs = 0L
    @Volatile private var recentMaxGapNs = 0L
    private var bucketStartNs = 0L
    private var bucketMaxGapNs = 0L
    private var previousNs = 0L

    val shown get() = frames.get()
    val gapsOver50Ms get() = gaps.get()
    val downstreamGapsOver50Ms get() = downstreamGaps.get()

    // Called right before SurfaceViewRenderer.onFrame() to compare upstream RTP cadence
    // against wall-clock EGL swap gaps and distinguish static content from receiver stalls.
    fun onFrameInput(rtpTimestampNs: Long, arrivalNs: Long) {
        synchronized(stateLock) {
            if (rtpTimestampNs > 0L) {
                if (previousInputRtpNs > 0L && rtpTimestampNs >= previousInputRtpNs) {
                    val rtpDelta = rtpTimestampNs - previousInputRtpNs
                    if (rtpDelta > maxInputRtpGapSinceSwapNs) maxInputRtpGapSinceSwapNs = rtpDelta
                }
                previousInputRtpNs = rtpTimestampNs
            }
            lastInputArrivalNs = arrivalNs
        }
    }

    // Called on the EGL render thread, once per surface submission.
    fun submitted(nowNs: Long) {
        var rtpDelta = 0L
        var arrived = 0L
        synchronized(stateLock) {
            rtpDelta = maxInputRtpGapSinceSwapNs
            arrived = lastInputArrivalNs
            maxInputRtpGapSinceSwapNs = 0L
        }
        val waitNs = if (arrived > 0L && nowNs >= arrived) nowNs - arrived else -1L
        val prev = previousNs
        if (prev > 0L && nowNs > prev) {
            val gapNs = nowNs - prev
            if (bucketStartNs == 0L) {
                bucketStartNs = nowNs
                bucketMaxGapNs = gapNs
                recentMaxGapNs = gapNs
            } else if (nowNs - bucketStartNs >= BUCKET_WINDOW_NS) {
                recentMaxGapNs = bucketMaxGapNs
                bucketStartNs = nowNs
                bucketMaxGapNs = gapNs
            } else {
                if (gapNs > bucketMaxGapNs) bucketMaxGapNs = gapNs
                if (bucketMaxGapNs > recentMaxGapNs) recentMaxGapNs = bucketMaxGapNs
            }
            if (gapNs > GAP_THRESHOLD_NS) {
                gaps.incrementAndGet()
                // If source frames were produced at active cadence (<= 45 ms), the >50 ms swap gap
                // is a real downstream stall rather than a static screen pause.
                if (rtpDelta in 1L..ACTIVE_RTP_DELTA_NS) {
                    downstreamGaps.incrementAndGet()
                }
            }
        }
        if (waitNs in 0L until 1_000_000_000L) {
            eglWaitSumNs.addAndGet(waitNs)
            eglWaitCount.incrementAndGet()
        }
        previousNs = nowNs
        frames.incrementAndGet()
    }

    val maxGapMs: Double?
        get() = recentMaxGapNs.takeIf { it > 0L }?.let { it / 1_000_000.0 }

    val avgEglMs: Double?
        get() {
            val count = eglWaitCount.get()
            val sum = eglWaitSumNs.get()
            return if (count > 0L && sum >= 0L) sum / (count * 1_000_000.0) else null
        }

    companion object {
        private const val GAP_THRESHOLD_NS = 50_000_000L
        private const val ACTIVE_RTP_DELTA_NS = 45_000_000L
        private const val BUCKET_WINDOW_NS = 2_000_000_000L
    }
}
