package io.extend.android.feature.webrtc

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import io.extend.android.core.diagnostics.RawWebRtcStatsSample
import io.extend.android.core.storage.LocalDiagnosticLog
import io.extend.android.core.storage.ScalingMode
import kotlinx.coroutines.CompletableDeferred
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RTCStatsReport
import org.webrtc.RendererCommon
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoTrack
import org.webrtc.audio.AudioDeviceModule
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

enum class PeerLinkState {
    CONNECTED,
    DISCONNECTED,
    FAILED,
}

/**
 * Encapsulates native WebRTC PeerConnection, shared EGL context, hardware video decoding,
 * zero-copy SurfaceViewRenderer binding, and on-demand stats collection.
 *
 * All native PeerConnection lifecycle operations are serialized on a single worker thread
 * to guarantee deterministic teardown and eliminate JNI races.
 */
class ExtendWebRtcEngine(
    context: Context,
    private val preferHardwareH264Provider: () -> Boolean,
    private val diagnosticLog: LocalDiagnosticLog,
    private val onPeerLinkState: (PeerLinkState) -> Unit,
    private val onFirstVideoFrame: () -> Unit,
    private val onResolutionChanged: (Int, Int) -> Unit,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "extend-webrtc-worker").apply { isDaemon = true }
    }

    private val disposed = AtomicBoolean(false)
    private val firstFrameSignaled = AtomicBoolean(false)
    private val peerGeneration = AtomicLong()
    @Volatile private var lastDecodedPtsNs = 0L
    @Volatile private var progress: RenderProgress? = null
    @Volatile private var observingSwaps = false
    @Volatile private var hasInput = false
    @Volatile private var fallbackPending = false
    private val rendererBindingGen = AtomicLong(0L)
    private val sinkLock = Any()

    @Volatile
    private var eglBase: EglBase? = null

    @Volatile
    private var audioDeviceModule: AudioDeviceModule? = null

    @Volatile
    private var factory: PeerConnectionFactory? = null

    @Volatile
    private var peerConnection: PeerConnection? = null

    @Volatile
    private var remoteVideoTrack: VideoTrack? = null

    @Volatile
    private var boundRenderer: SurfaceViewRenderer? = null

    @Volatile
    private var surfaceRateCallback: SurfaceHolder.Callback? = null

    @Volatile
    private var lastWidth: Int = 0

    @Volatile
    private var lastHeight: Int = 0

    private val frameForwardingSink = VideoSink { frame: VideoFrame ->
        synchronized(sinkLock) {
            val renderer = boundRenderer ?: return@VideoSink
            hasInput = true
            val rtpNs = frame.timestampNs.takeIf { it > 0L } ?: lastDecodedPtsNs
            progress?.onFrameInput(rtpNs, System.nanoTime())
            if (!observingSwaps && !firstFrameSignaled.get() && !fallbackPending) {
                val current = progress ?: return@VideoSink
                fallbackPending = true
                // Scale zero requests a single draw notification without a bitmap.
                renderer.addFrameListener({
                    if (progress === current && boundRenderer === renderer) signalFirstFrame(current)
                }, 0f)
            }
            renderer.onFrame(frame)
        }
    }

    private fun signalFirstFrame(current: RenderProgress) {
        if (firstFrameSignaled.compareAndSet(false, true)) {
            mainHandler.post {
                if (!disposed.get() && progress === current) onFirstVideoFrame()
            }
        }
    }

    private fun ensureInitializedOnWorker() {
        if (factory != null) return
        diagnosticLog.record("WEBRTC", "Initializing PeerConnectionFactory and EGL")
        ensureFactoryGlobalsInitialized(appContext, diagnosticLog)

        val egl = EglBase.create()
        eglBase = egl

        val decoderFactory = PrioritizedVideoDecoderFactory(
            eglContext = egl.eglBaseContext,
            preferHardwareH264Provider = preferHardwareH264Provider,
            onDecoderConfigured = { summary ->
                diagnosticLog.record("WEBRTC", "Decoder configured: $summary")
            },
            onOutputTimestampNs = { ptsNs -> lastDecodedPtsNs = ptsNs },
        )
        val codecsSummary = runCatching {
            decoderFactory.supportedCodecs.map { codec ->
                val profile = codec.params["profile-level-id"]
                if (profile != null) "${codec.name}($profile)" else codec.name
            }.distinct().joinToString(",")
        }.getOrDefault("unknown")
        diagnosticLog.record("WEBRTC", "Decoder codecs ready: $codecsSummary")

        // Extend is recvonly video, but PeerConnectionFactory requires an encoder factory reference.
        val encoderFactory = DefaultVideoEncoderFactory(egl.eglBaseContext, false, false)

        // Extend v0.3 is video-only; disable AEC/NS probes and volume logger timer and release explicitly.
        val adm = JavaAudioDeviceModule.builder(appContext)
            .setUseHardwareAcousticEchoCanceler(false)
            .setUseHardwareNoiseSuppressor(false)
            .setEnableVolumeLogger(false)
            .createAudioDeviceModule()
        audioDeviceModule = adm

        factory = PeerConnectionFactory.builder()
            .setOptions(PeerConnectionFactory.Options().apply {
                networkIgnoreMask = PeerConnectionFactory.Options.ADAPTER_TYPE_CELLULAR or
                    PeerConnectionFactory.Options.ADAPTER_TYPE_VPN or PeerConnectionFactory.Options.ADAPTER_TYPE_LOOPBACK
            })
            .setFieldTrials(LOW_LATENCY_FIELD_TRIALS)
            .setAudioDeviceModule(adm)
            .setVideoDecoderFactory(decoderFactory)
            .setVideoEncoderFactory(encoderFactory)
            .createPeerConnectionFactory()
        diagnosticLog.record("WEBRTC", "PeerConnectionFactory initialized")
    }

    suspend fun negotiateOffer(offerSdp: String): Result<String> {
        if (disposed.get()) return Result.failure(IllegalStateException("WebRTC engine disposed"))
        val deferred = CompletableDeferred<Result<String>>()
        worker.execute {
            if (disposed.get()) {
                deferred.complete(Result.failure(IllegalStateException("WebRTC engine disposed")))
                return@execute
            }
            try {
                ensureInitializedOnWorker()
                closePeerConnectionOnWorker()
                firstFrameSignaled.set(false)
                lastDecodedPtsNs = 0L
                progress = RenderProgress()

                val rtcConfig = PeerConnection.RTCConfiguration(emptyList()).apply {
                    sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                    bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
                    rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
                    continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
                    tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED
                    disableIPv6OnWifi = true
                    enableCpuOveruseDetection = false
                    enableDscp = true
                }

                val pc = factory!!.createPeerConnection(rtcConfig, createObserver(peerGeneration.get()))
                    ?: throw IllegalStateException("Не удалось создать WebRTC PeerConnection")
                peerConnection = pc
                diagnosticLog.record("WEBRTC", "PeerConnection created; setting remote offer")

                pc.setRemoteDescription(
                    SimpleSdpObserver(
                        onSetSuccess = {
                            if (peerConnection !== pc || disposed.get()) {
                                deferred.complete(Result.failure(IllegalStateException("Сеанс прерван")))
                                return@SimpleSdpObserver
                            }
                            pc.createAnswer(
                                SimpleSdpObserver(
                                    onCreateSuccess = { answerDesc ->
                                        if (peerConnection !== pc || disposed.get()) {
                                            deferred.complete(
                                                Result.failure(IllegalStateException("Сеанс прерван")),
                                            )
                                            return@SimpleSdpObserver
                                        }
                                        pc.setLocalDescription(
                                            SimpleSdpObserver(
                                                onSetSuccess = {
                                                    diagnosticLog.record("WEBRTC", "Local answer set")
                                                    // Use the candidate-free answer, never query a disposed PC.
                                                    deferred.complete(Result.success(answerDesc.description))
                                                },
                                                onError = { err ->
                                                    diagnosticLog.record("WEBRTC", "setLocalDescription failed")
                                                    deferred.complete(
                                                        Result.failure(IllegalStateException("setLocalDescription: $err")),
                                                    )
                                                },
                                            ),
                                            answerDesc,
                                        )
                                    },
                                    onError = { err ->
                                        diagnosticLog.record("WEBRTC", "createAnswer failed")
                                        deferred.complete(
                                            Result.failure(IllegalStateException("createAnswer: $err")),
                                        )
                                    },
                                ),
                                MediaConstraints(),
                            )
                        },
                        onError = { err ->
                            diagnosticLog.record("WEBRTC", "setRemoteDescription failed")
                            deferred.complete(
                                Result.failure(IllegalStateException("setRemoteDescription: $err")),
                            )
                        },
                    ),
                    SessionDescription(SessionDescription.Type.OFFER, offerSdp),
                )
            } catch (t: Throwable) {
                diagnosticLog.record("WEBRTC", "Offer negotiation failed", t)
                deferred.complete(Result.failure(t))
            }
        }
        return deferred.await()
    }

    fun bindRenderer(renderer: SurfaceViewRenderer, scalingMode: ScalingMode) {
        if (disposed.get()) return
        val expectedGen = rendererBindingGen.incrementAndGet()
        worker.execute {
            if (disposed.get() || rendererBindingGen.get() != expectedGen) return@execute
            try {
                ensureInitializedOnWorker()
            } catch (t: Throwable) {
                diagnosticLog.record("WEBRTC", "Engine init failed during bindRenderer", t)
                return@execute
            }
            val eglContext = eglBase?.eglBaseContext ?: return@execute
            val previous = synchronized(sinkLock) {
                if (boundRenderer === renderer) {
                    applyScalingMode(renderer, scalingMode)
                    return@execute
                }
                val old = boundRenderer
                boundRenderer = null
                old
            }

            if (previous != null) {
                remoteVideoTrack?.let { track -> runCatching { track.removeSink(frameForwardingSink) } }
                val prevCb = surfaceRateCallback
                surfaceRateCallback = null
                mainHandler.post {
                    if (prevCb != null) runCatching { previous.holder.removeCallback(prevCb) }
                    runCatching { previous.clearImage() }
                    runCatching { previous.release() }
                }
            }

            mainHandler.post {
                if (disposed.get() || rendererBindingGen.get() != expectedGen) return@post
                val initialized = runCatching {
                    renderer.init(
                        eglContext,
                        object : RendererCommon.RendererEvents {
                            override fun onFirstFrameRendered() = Unit

                            override fun onFrameResolutionChanged(
                                videoWidth: Int,
                                videoHeight: Int,
                                rotation: Int,
                            ) {
                                val effectiveW = if (rotation == 90 || rotation == 270) videoHeight else videoWidth
                                val effectiveH = if (rotation == 90 || rotation == 270) videoWidth else videoHeight
                                if (effectiveW > 0 && effectiveH > 0 &&
                                    (effectiveW != lastWidth || effectiveH != lastHeight)
                                ) {
                                    lastWidth = effectiveW
                                    lastHeight = effectiveH
                                    diagnosticLog.record("WEBRTC", "Video resolution ${effectiveW}x${effectiveH}")
                                    val current = progress
                                    mainHandler.post {
                                        if (current != null && current === progress) onResolutionChanged(effectiveW, effectiveH)
                                    }
                                }
                            }
                        },
                    )
                    observingSwaps = runCatching {
                        renderDelegate(renderer).addRenderListener { timeNs ->
                            val current = progress
                            if (current != null && hasInput && boundRenderer === renderer) {
                                current.submitted(timeNs)
                                signalFirstFrame(current)
                            }
                        }
                    }.isSuccess
                    if (!observingSwaps) {
                        diagnosticLog.record("WEBRTC", "EGL counters unavailable")
                    }
                    renderer.setMirror(false)
                    renderer.setEnableHardwareScaler(true)
                    renderer.disableFpsReduction()
                    attachSurfaceFrameRateHint(renderer)
                    applyScalingModeDirect(renderer, scalingMode)
                }.onFailure { err ->
                    diagnosticLog.record("WEBRTC", "SurfaceViewRenderer init failed", err)
                }.isSuccess

                if (initialized && !disposed.get() && rendererBindingGen.get() == expectedGen) {
                    worker.execute {
                        if (disposed.get() || rendererBindingGen.get() != expectedGen) {
                            mainHandler.post {
                                runCatching { renderer.clearImage() }
                                runCatching { renderer.release() }
                            }
                            return@execute
                        }
                        synchronized(sinkLock) {
                            fallbackPending = false
                            boundRenderer = renderer
                        }
                        remoteVideoTrack?.let { track ->
                            runCatching { track.addSink(frameForwardingSink) }
                        }
                    }
                } else if (initialized) {
                    runCatching { renderer.clearImage() }
                    runCatching { renderer.release() }
                }
            }
        }
    }

    fun updateScalingMode(scalingMode: ScalingMode) {
        val renderer = synchronized(sinkLock) { boundRenderer } ?: return
        applyScalingMode(renderer, scalingMode)
    }

    fun unbindRenderer(renderer: SurfaceViewRenderer) {
        if (disposed.get()) return
        rendererBindingGen.incrementAndGet()
        worker.execute {
            val shouldRelease = synchronized(sinkLock) {
                if (boundRenderer === renderer) {
                    boundRenderer = null
                    true
                } else {
                    false
                }
            }
            if (!shouldRelease) return@execute
            remoteVideoTrack?.let { track ->
                runCatching { track.removeSink(frameForwardingSink) }
            }
            val prevCb = surfaceRateCallback
            surfaceRateCallback = null
            mainHandler.post {
                if (prevCb != null) runCatching { renderer.holder.removeCallback(prevCb) }
                runCatching { renderer.clearImage() }
                runCatching { renderer.release() }
            }
        }
    }

    fun collectStats(callback: (RawWebRtcStatsSample?) -> Unit) {
        if (disposed.get()) {
            callback(null)
            return
        }
        worker.execute {
            val pc = peerConnection
            if (pc == null || disposed.get()) {
                callback(null)
                return@execute
            }
            try {
                pc.getStats { report: RTCStatsReport ->
                    if (peerConnection === pc) callback(extractStatsSample(report, progress.takeIf { observingSwaps }))
                    else callback(null)
                }
            } catch (_: Throwable) {
                callback(null)
            }
        }
    }

    fun closePeerConnection() {
        if (disposed.get()) return
        worker.execute { closePeerConnectionOnWorker() }
    }

    fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        rendererBindingGen.incrementAndGet()
        worker.execute {
            closePeerConnectionOnWorker()
            val renderer = synchronized(sinkLock) {
                val old = boundRenderer
                boundRenderer = null
                old
            }
            if (renderer != null) {
                val prevCb = surfaceRateCallback
                surfaceRateCallback = null
                mainHandler.post {
                    if (prevCb != null) runCatching { renderer.holder.removeCallback(prevCb) }
                    runCatching { renderer.clearImage() }
                    runCatching { renderer.release() }
                }
            }
            runCatching { factory?.dispose() }
            factory = null
            runCatching { audioDeviceModule?.release() }
            audioDeviceModule = null
            runCatching { eglBase?.release() }
            eglBase = null
            worker.shutdown()
        }
    }

    private fun closePeerConnectionOnWorker() {
        peerGeneration.incrementAndGet()
        progress = null
        hasInput = false
        fallbackPending = false
        val track = remoteVideoTrack
        remoteVideoTrack = null
        if (track != null) {
            runCatching { track.removeSink(frameForwardingSink) }
        }
        val pc = peerConnection
        peerConnection = null
        if (pc != null) {
            runCatching { pc.close() }
            runCatching { pc.dispose() }
        }
        firstFrameSignaled.set(false)
        lastWidth = 0
        lastHeight = 0
    }

    private fun attachSurfaceFrameRateHint(renderer: SurfaceViewRenderer) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val callback = object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                applySurfaceFrameRate(holder.surface)
            }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                applySurfaceFrameRate(holder.surface)
            }
            override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
        }
        surfaceRateCallback = callback
        renderer.holder.addCallback(callback)
        val currentSurface = renderer.holder.surface
        if (currentSurface != null && currentSurface.isValid) {
            applySurfaceFrameRate(currentSurface)
        }
    }

    private fun applySurfaceFrameRate(surface: Surface?) {
        if (surface == null || !surface.isValid || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                surface.setFrameRate(
                    60f,
                    Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
                    Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS,
                )
            } else {
                surface.setFrameRate(60f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
            }
        }
    }

    private fun applyScalingMode(renderer: SurfaceViewRenderer, scalingMode: ScalingMode) {
        mainHandler.post { applyScalingModeDirect(renderer, scalingMode) }
    }

    private fun applyScalingModeDirect(renderer: SurfaceViewRenderer, scalingMode: ScalingMode) {
        val type = when (scalingMode) {
            ScalingMode.FIT -> RendererCommon.ScalingType.SCALE_ASPECT_FIT
            ScalingMode.FILL -> RendererCommon.ScalingType.SCALE_ASPECT_FILL
        }
        renderer.setScalingType(type)
        renderer.requestLayout()
    }

    private fun createObserver(generation: Long): PeerConnection.Observer = object : PeerConnection.Observer {
        override fun onSignalingChange(newState: PeerConnection.SignalingState?) = Unit
        override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
            if (newState != null) {
                diagnosticLog.record("ICE", "state=$newState")
            }
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) = Unit
        override fun onIceCandidate(candidate: IceCandidate?) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
        override fun onAddStream(stream: MediaStream?) = Unit
        override fun onRemoveStream(stream: MediaStream?) = Unit
        override fun onDataChannel(dataChannel: DataChannel?) = Unit
        override fun onRenegotiationNeeded() = Unit

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
            if (newState != null) {
                diagnosticLog.record("PC", "connectionState=$newState")
            }
            mainHandler.post {
                if (generation != peerGeneration.get() || disposed.get()) return@post
                when (newState) {
                    PeerConnection.PeerConnectionState.CONNECTED -> onPeerLinkState(PeerLinkState.CONNECTED)
                    PeerConnection.PeerConnectionState.DISCONNECTED -> onPeerLinkState(PeerLinkState.DISCONNECTED)
                    PeerConnection.PeerConnectionState.FAILED -> onPeerLinkState(PeerLinkState.FAILED)
                    else -> Unit
                }
            }
        }

        override fun onTrack(transceiver: RtpTransceiver?) {
            if (disposed.get() || generation != peerGeneration.get()) return
            val receiver = transceiver?.receiver ?: return
            val track = receiver.track() as? VideoTrack ?: return
            diagnosticLog.record("WEBRTC", "Remote video track attached")
            worker.execute {
                if (disposed.get() || generation != peerGeneration.get()) return@execute
                remoteVideoTrack?.let { old -> runCatching { old.removeSink(frameForwardingSink) } }
                if (runCatching { track.setEnabled(true) }.isFailure) return@execute
                remoteVideoTrack = track
                val hasRenderer = synchronized(sinkLock) { boundRenderer != null }
                if (hasRenderer) {
                    runCatching { track.addSink(frameForwardingSink) }
                }
            }
        }
    }

    private fun extractStatsSample(report: RTCStatsReport, rendered: RenderProgress?): RawWebRtcStatsSample? {
        val statsMap = report.statsMap
        val inbound = statsMap.values.firstOrNull { stat ->
            stat.type == "inbound-rtp" &&
                (stat.members["kind"] == "video" || stat.members["mediaType"] == "video")
        } ?: return null

        val m = inbound.members
        val codecId = m["codecId"] as? String
        val codecMime = codecId?.let { statsMap[it]?.members?.get("mimeType") as? String }

        val transportId = m["transportId"] as? String
        val selectedPairId = transportId?.let { statsMap[it]?.members?.get("selectedCandidatePairId") as? String }
        val pair = selectedPairId?.let { statsMap[it] } ?: statsMap.values.firstOrNull { stat ->
            stat.type == "candidate-pair" &&
                stat.members["state"] == "succeeded" &&
                stat.members["nominated"] == true
        }

        val timestampMs = inbound.timestampUs / 1000.0
        return RawWebRtcStatsSample(
            inboundId = inbound.id,
            timestampMs = timestampMs,
            framesDecoded = asLong(m["framesDecoded"]),
            framesRendered = rendered?.shown,
            renderGaps = rendered?.gapsOver50Ms,
            downstreamGaps = rendered?.downstreamGapsOver50Ms,
            maxGapMs = rendered?.maxGapMs,
            eglMs = rendered?.avgEglMs,
            frameWidth = asInt(m["frameWidth"]) ?: lastWidth.takeIf { it > 0 },
            frameHeight = asInt(m["frameHeight"]) ?: lastHeight.takeIf { it > 0 },
            bytesReceived = asLong(m["bytesReceived"]),
            totalDecodeTimeSec = asDouble(m["totalDecodeTime"]),
            jitterSec = asDouble(m["jitter"]),
            jitterBufferDelaySec = asDouble(m["jitterBufferDelay"]),
            jitterBufferEmittedCount = asLong(m["jitterBufferEmittedCount"]),
            totalInterFrameDelaySec = asDouble(m["totalInterFrameDelay"]),
            totalSquaredInterFrameDelaySec2 = asDouble(m["totalSquaredInterFrameDelay"]),
            packetsReceived = asLong(m["packetsReceived"]),
            packetsLost = asLong(m["packetsLost"]),
            framesDropped = asLong(m["framesDropped"]),
            freezeCount = asLong(m["freezeCount"]),
            totalFreezesDurationSec = asDouble(m["totalFreezesDuration"]),
            codecMimeType = codecMime,
            decoderImplementation = m["decoderImplementation"] as? String,
            powerEfficientDecoder = m["powerEfficientDecoder"] as? Boolean,
            currentRoundTripTimeSec = pair?.members?.get("currentRoundTripTime")?.let(::asDouble),
        )
    }

    private fun asLong(value: Any?): Long? = when (value) {
        is Number -> value.toLong()
        else -> null
    }

    private fun asInt(value: Any?): Int? = when (value) {
        is Number -> value.toInt()
        else -> null
    }

    private fun asDouble(value: Any?): Double? = when (value) {
        is Number -> value.toDouble()
        else -> null
    }

    private class SimpleSdpObserver(
        private val onCreateSuccess: ((SessionDescription) -> Unit)? = null,
        private val onSetSuccess: (() -> Unit)? = null,
        private val onError: (String) -> Unit,
    ) : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription?) {
            if (desc != null) onCreateSuccess?.invoke(desc)
            else onError("Empty SessionDescription")
        }

        override fun onSetSuccess() {
            onSetSuccess?.invoke()
        }

        override fun onCreateFailure(error: String?) {
            onError(error ?: "SDP create failed")
        }

        override fun onSetFailure(error: String?) {
            onError(error ?: "SDP set failed")
        }
    }

    companion object {
        // Verified present in WebRTC M150 native binary (libjingle_peerconnection_so.so).
        // ForcePlayoutDelay(0, 0) activates ZeroPlayoutDelay even when the sender does not
        // emit the RTP playout-delay header extension; 8 ms min_pacing (WebRTC default) adds
        // 0 ms at 60 FPS while preventing back-to-back texture drops in AndroidVideoDecoder.
        private const val LOW_LATENCY_FIELD_TRIALS =
            "WebRTC-ForcePlayoutDelay/min_ms:0,max_ms:0/" +
                "WebRTC-ZeroPlayoutDelay/min_pacing:8ms,max_decode_queue_size:3/"

        private val globalsInitialized = AtomicBoolean(false)

        private fun ensureFactoryGlobalsInitialized(context: Context, log: LocalDiagnosticLog) {
            if (!globalsInitialized.compareAndSet(false, true)) return
            try {
                val options = PeerConnectionFactory.InitializationOptions.builder(context)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions()
                PeerConnectionFactory.initialize(options)
            } catch (t: Throwable) {
                globalsInitialized.set(false)
                log.record("WEBRTC", "PeerConnectionFactory.initialize failed", t)
                throw t
            }
        }
    }
}
