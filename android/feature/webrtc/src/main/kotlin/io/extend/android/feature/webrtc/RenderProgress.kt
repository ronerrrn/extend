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
    private val frames = AtomicLong()
    private val gaps = AtomicLong()
    private var previousNs = 0L

    val shown get() = frames.get()
    val gapsOver50Ms get() = gaps.get()

    // Called on the EGL render thread, once per surface submission.
    fun submitted(nowNs: Long) {
        if (previousNs > 0 && nowNs - previousNs > 50_000_000L) gaps.incrementAndGet()
        previousNs = nowNs
        frames.incrementAndGet()
    }
}
