package io.extend.android.feature.webrtc

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import io.extend.android.core.diagnostics.ReceiverDiagnosticsSnapshot
import io.extend.android.core.diagnostics.WebRtcStatsCalculator
import io.extend.android.core.protocol.ExtendEndpoint
import io.extend.android.core.protocol.LanWebSocketClient
import io.extend.android.core.protocol.SignalingEvent
import io.extend.android.core.protocol.SignalingSession
import io.extend.android.core.storage.HistoryStore
import io.extend.android.core.storage.LocalDiagnosticLog
import io.extend.android.core.storage.ScalingMode
import io.extend.android.core.storage.SecureSessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import org.webrtc.SurfaceViewRenderer
import kotlin.math.min

/**
 * Coordinates signaling, native WebRTC decoding, automatic reconnection,
 * Keystore-backed session resume, background suspension, and zero-overhead on-demand diagnostics.
 */
class ExtendSessionController(
    context: Context,
    private val historyStore: HistoryStore,
    private val secureSessionStore: SecureSessionStore,
    private val diagnosticLog: LocalDiagnosticLog,
    preferHardwareH264Provider: () -> Boolean,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _sessionState = MutableStateFlow<DisplaySessionState>(DisplaySessionState.Idle)
    val sessionState: StateFlow<DisplaySessionState> = _sessionState.asStateFlow()

    private val _diagnostics = MutableStateFlow(ReceiverDiagnosticsSnapshot.EMPTY)
    val diagnostics: StateFlow<ReceiverDiagnosticsSnapshot> = _diagnostics.asStateFlow()

    private val localStatsCalculator = WebRtcStatsCalculator()
    private val desktopStatsCalculator = WebRtcStatsCalculator()

    private val engine = ExtendWebRtcEngine(
        context = appContext,
        preferHardwareH264Provider = preferHardwareH264Provider,
        diagnosticLog = diagnosticLog,
        onPeerLinkState = ::handlePeerLinkState,
        onFirstVideoFrame = ::handleFirstVideoFrame,
        onResolutionChanged = ::handleResolutionChanged,
    )

    init {
        secureSessionStore.consumeUncleanSessionExit()?.let { (hostPort, stage) ->
            diagnosticLog.record(
                "RECOVERY",
                "Previous session on $hostPort ended abnormally at stage=$stage",
            )
        }
    }

    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val wifiLock: WifiManager.WifiLock? = createLowLatencyWifiLock(appContext)
    private var networkCallbackRegistered = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            scope.launch {
                val ep = activeEndpoint ?: return@launch
                if (inBackground || activeSession != null || _sessionState.value is DisplaySessionState.Failed) return@launch
                if (activeResumeKey != null || pendingPairingCode != null) {
                    reconnectJob?.cancel()
                    startAttempt(ep)
                }
            }
        }
    }

    @Volatile
    private var activeEndpoint: ExtendEndpoint? = null

    @Volatile
    private var pendingPairingCode: String? = null

    @Volatile
    private var activeResumeKey: String? = null

    @Volatile
    private var activeSession: SignalingSession? = null

    @Volatile
    private var hasStreamedInSession: Boolean = false

    @Volatile
    private var inBackground: Boolean = false

    @Volatile
    private var localDiagnosticsVisible: Boolean = false

    @Volatile
    private var desktopDiagnosticsSubscribed: Boolean = false

    private var reconnectFailures = 0
    private var reconnectJob: Job? = null
    private var watchdogJob: Job? = null
    private var iceDisconnectJob: Job? = null
    private var backgroundSuspendJob: Job? = null
    private var localStatsJob: Job? = null
    private var desktopStatsJob: Job? = null

    fun connectWithCode(endpoint: ExtendEndpoint, pairingCode: String) {
        teardownActiveTransport()
        activeEndpoint = endpoint
        pendingPairingCode = pairingCode
        activeResumeKey = null
        hasStreamedInSession = false
        reconnectFailures = 0
        diagnosticLog.record("SESSION", "Starting new pairing to ${endpoint.hostPort}")
        registerNetworkCallback()
        startAttempt(endpoint)
    }

    fun resumeSavedSession(endpoint: ExtendEndpoint): Boolean {
        val savedKey = secureSessionStore.loadResumeKey(endpoint) ?: return false
        teardownActiveTransport()
        activeEndpoint = endpoint
        pendingPairingCode = null
        activeResumeKey = savedKey
        hasStreamedInSession = false
        reconnectFailures = 0
        diagnosticLog.record("SESSION", "Resuming saved session to ${endpoint.hostPort}")
        registerNetworkCallback()
        startAttempt(endpoint)
        return true
    }

    fun retryConnection() {
        val ep = activeEndpoint ?: return
        if (activeResumeKey == null && pendingPairingCode == null) return
        reconnectFailures = 0
        teardownActiveTransport()
        diagnosticLog.record("SESSION", "Retrying connection to ${ep.hostPort}")
        registerNetworkCallback()
        startAttempt(ep)
    }

    fun disconnect(clearSavedSession: Boolean = true) {
        val ep = activeEndpoint
        unregisterNetworkCallback()
        backgroundSuspendJob?.cancel()
        teardownActiveTransport()
        secureSessionStore.clearSessionInFlight()
        activeEndpoint = null
        pendingPairingCode = null
        activeResumeKey = null
        hasStreamedInSession = false
        reconnectFailures = 0
        desktopDiagnosticsSubscribed = false
        if (clearSavedSession && ep != null) {
            secureSessionStore.clearResumeKey(ep)
            diagnosticLog.record("SESSION", "Disconnected cleanly from ${ep.hostPort}")
        }
        _diagnostics.value = ReceiverDiagnosticsSnapshot.EMPTY
        _sessionState.value = DisplaySessionState.Idle
    }

    private var viewer: SurfaceViewRenderer? = null

    fun bindVideoRenderer(renderer: SurfaceViewRenderer, scalingMode: ScalingMode) {
        viewer = renderer
        engine.bindRenderer(renderer, scalingMode)
    }

    fun updateScalingMode(scalingMode: ScalingMode) {
        engine.updateScalingMode(scalingMode)
    }

    fun unbindVideoRenderer(renderer: SurfaceViewRenderer) {
        if (viewer === renderer) viewer = null
        engine.unbindRenderer(renderer)
    }

    fun setLocalDiagnosticsVisible(visible: Boolean) {
        localDiagnosticsVisible = visible
        updateStatsLoops()
        if (!visible) {
            _diagnostics.value = ReceiverDiagnosticsSnapshot.EMPTY
            localStatsCalculator.reset()
        }
    }

    fun onAppBackgrounded() {
        inBackground = true
        stopStatsLoops()
        releaseWifiLock()
        if (activeEndpoint == null) return
        backgroundSuspendJob?.cancel()
        backgroundSuspendJob = scope.launch {
            // Brief grace window for quick app switches; longer backgrounding releases
            // hardware decoder and Windows capture track cleanly while preserving resumeKey.
            delay(BACKGROUND_SUSPEND_DELAY_MS)
            if (inBackground && activeEndpoint != null) {
                diagnosticLog.record("SESSION", "Suspending transport after background grace window")
                teardownActiveTransport()
                secureSessionStore.clearSessionInFlight()
            }
        }
    }

    fun onAppForegrounded() {
        inBackground = false
        backgroundSuspendJob?.cancel()
        backgroundSuspendJob = null
        val ep = activeEndpoint ?: return
        if (_sessionState.value is DisplaySessionState.Failed) return
        if (activeSession == null && (activeResumeKey != null || pendingPairingCode != null)) {
            reconnectFailures = 0
            startAttempt(ep)
        } else {
            if (activeSession != null) acquireWifiLock()
            updateStatsLoops()
        }
    }

    fun dispose() {
        disconnect(clearSavedSession = false)
        engine.dispose()
        scope.cancel()
    }

    private fun startAttempt(endpoint: ExtendEndpoint) {
        if (inBackground) return
        reconnectJob?.cancel()
        watchdogJob?.cancel()
        iceDisconnectJob?.cancel()
        stopStatsLoops()
        acquireWifiLock()
        desktopDiagnosticsSubscribed = false
        localStatsCalculator.reset()
        desktopStatsCalculator.reset()

        _diagnostics.value = ReceiverDiagnosticsSnapshot.EMPTY
        val currentState = _sessionState.value
        if (hasStreamedInSession && currentState is DisplaySessionState.Streaming) {
            _sessionState.value = currentState.copy(
                reconnecting = true,
                reconnectAttempt = reconnectFailures,
            )
        } else {
            _sessionState.value = DisplaySessionState.Connecting(
                endpoint = endpoint,
                stage = SessionStage.CONNECTING_SOCKET,
                reconnectAttempt = reconnectFailures,
            )
        }

        val transport = LanWebSocketClient(socketProvider = {
            requireNotNull(connectivityManager).openLanSocket(endpoint.host)
        })
        var sessionRef: SignalingSession? = null
        val session = SignalingSession(
            scope = scope + Dispatchers.IO,
            transport = transport,
            endpoint = endpoint,
            initialPairingCode = pendingPairingCode,
            initialResumeKey = activeResumeKey,
            onEvent = { event ->
                val current = sessionRef ?: return@SignalingSession
                scope.launch { handleSignalingEvent(endpoint, current, event) }
            },
            onOffer = { offerSdp ->
                if (activeSession !== sessionRef) Result.failure(IllegalStateException("Сеанс прерван"))
                else engine.negotiateOffer(offerSdp)
            },
        )
        sessionRef = session
        activeSession = session

        watchdogJob = scope.launch {
            delay(CONNECT_WATCHDOG_MS)
            if (activeSession === session) {
                scheduleReconnect(endpoint, "Превышено время ожидания ответа компьютера")
            }
        }

        session.start()
    }

    private fun handleSignalingEvent(
        endpoint: ExtendEndpoint,
        session: SignalingSession,
        event: SignalingEvent,
    ) {
        if (activeSession !== session) return
        when (event) {
            SignalingEvent.SocketOpened -> {
                updateConnectingStage(endpoint, SessionStage.AUTHENTICATING)
            }
            is SignalingEvent.Authenticating -> {
                // In-memory only. A lost "accepted" can follow a consumed code.
                activeResumeKey = event.provisionalKey
                updateConnectingStage(endpoint, SessionStage.AUTHENTICATING)
            }
            is SignalingEvent.Authenticated -> {
                activeResumeKey = event.resumeKey
                pendingPairingCode = null
                // Do NOT persist resumeKey to Keystore until video streaming is actually verified
                // on the first rendered frame, preventing broken sessions from appearing as active.
                diagnosticLog.record("SIGNAL", "Authenticated on ${endpoint.hostPort}; entering WebRTC negotiation")
                updateConnectingStage(endpoint, SessionStage.NEGOTIATING_WEBRTC)
            }
            SignalingEvent.OfferReceived -> {
                secureSessionStore.markSessionInFlight(endpoint, SessionStage.NEGOTIATING_WEBRTC.name)
                historyStore.recordConnection(endpoint)
                diagnosticLog.record("SIGNAL", "Signed WebRTC offer received")
                updateConnectingStage(endpoint, SessionStage.NEGOTIATING_WEBRTC)
            }
            SignalingEvent.AnswerSent -> {
                secureSessionStore.markSessionInFlight(endpoint, SessionStage.WAITING_FIRST_FRAME.name)
                diagnosticLog.record("SIGNAL", "Signed WebRTC answer sent; waiting first frame")
                updateConnectingStage(endpoint, SessionStage.WAITING_FIRST_FRAME)
            }
            is SignalingEvent.DiagnosticsSubscriptionChanged -> {
                desktopDiagnosticsSubscribed = event.active
                desktopStatsCalculator.reset()
                updateStatsLoops()
            }
            is SignalingEvent.AuthRejected -> {
                watchdogJob?.cancel()
                reconnectJob?.cancel()
                iceDisconnectJob?.cancel()
                teardownActiveTransport()
                secureSessionStore.clearSessionInFlight()
                pendingPairingCode = null
                activeResumeKey = null
                secureSessionStore.clearResumeKey(endpoint)
                hasStreamedInSession = false
                diagnosticLog.record("SIGNAL", "Auth rejected (4003) on ${endpoint.hostPort}")
                _sessionState.value = DisplaySessionState.Failed(
                    endpoint = endpoint,
                    failure = SessionFailure(
                        title = "Требуется новый код сопряжения",
                        detail = event.reason,
                        requiresNewCode = true,
                    ),
                )
            }
            is SignalingEvent.Disconnected -> {
                diagnosticLog.record("SIGNAL", "Disconnected recoverable=${event.recoverable}")
                if (!event.recoverable) {
                    teardownActiveTransport()
                    secureSessionStore.clearSessionInFlight()
                    _sessionState.value = DisplaySessionState.Failed(
                        endpoint = endpoint,
                        failure = SessionFailure(
                            title = "Подключение отклонено",
                            detail = event.reason,
                            requiresNewCode = false,
                        ),
                    )
                } else {
                    scheduleReconnect(endpoint, event.reason)
                }
            }
        }
    }

    private fun handlePeerLinkState(state: PeerLinkState) {
        val ep = activeEndpoint ?: return
        when (state) {
            PeerLinkState.CONNECTED -> {
                iceDisconnectJob?.cancel()
                updateStatsLoops()
            }
            PeerLinkState.DISCONNECTED -> {
                iceDisconnectJob?.cancel()
                iceDisconnectJob = scope.launch {
                    delay(ICE_DISCONNECT_GRACE_MS)
                    if (activeEndpoint == ep) {
                        scheduleReconnect(ep, "Потерян видеопоток WebRTC")
                    }
                }
            }
            PeerLinkState.FAILED -> {
                iceDisconnectJob?.cancel()
                scheduleReconnect(ep, "Сбой WebRTC-соединения")
            }
        }
    }

    private fun handleFirstVideoFrame() {
        if (activeSession == null) return
        val ep = activeEndpoint ?: return
        watchdogJob?.cancel()
        iceDisconnectJob?.cancel()
        reconnectFailures = 0
        hasStreamedInSession = true
        // Persist resumeKey only now that WebRTC media decoding and rendering are verified working.
        activeResumeKey?.let { key ->
            scope.launch {
                if (secureSessionStore.saveResumeKey(ep, key)) {
                    // Refresh resumability only after a successful encrypted write.
                    historyStore.recordConnection(ep)
                }
            }
        }
        secureSessionStore.markSessionInFlight(ep, "STREAMING")
        diagnosticLog.record("SESSION", "Streaming active on ${ep.hostPort}")
        val prev = _sessionState.value as? DisplaySessionState.Streaming
        _sessionState.value = DisplaySessionState.Streaming(
            endpoint = ep,
            reconnecting = false,
            reconnectAttempt = 0,
            videoWidth = prev?.videoWidth ?: 0,
            videoHeight = prev?.videoHeight ?: 0,
        )
        updateStatsLoops()
    }

    private fun handleResolutionChanged(width: Int, height: Int) {
        val ep = activeEndpoint ?: return
        historyStore.updateResolution(ep, width, height)
        val current = _sessionState.value
        if (current is DisplaySessionState.Streaming) {
            _sessionState.value = current.copy(videoWidth = width, videoHeight = height)
        }
    }

    private fun scheduleReconnect(endpoint: ExtendEndpoint, reason: String) {
        if (activeEndpoint != endpoint || activeSession == null) return
        teardownActiveTransport()
        if (inBackground) return

        // If we never streamed yet in this session attempt (fresh code or saved session from Home),
        // fail cleanly after a few quick tries so the user sees an informative error.
        if (!hasStreamedInSession && reconnectFailures >= MAX_INITIAL_ATTEMPTS) {
            secureSessionStore.clearSessionInFlight()
            diagnosticLog.record("SESSION", "Initial connection failed after retries")
            _sessionState.value = DisplaySessionState.Failed(
                endpoint = endpoint,
                failure = SessionFailure(
                    title = "Компьютер недоступен",
                    detail = "$reason. Убедитесь, что Extend запущен на ПК и оба устройства находятся в одной локальной сети.",
                    requiresNewCode = false,
                ),
            )
            return
        }

        val backoffMs = min(MAX_BACKOFF_MS, BASE_BACKOFF_MS * (1L shl min(4, reconnectFailures)))
        reconnectFailures++

        val current = _sessionState.value
        if (hasStreamedInSession && current is DisplaySessionState.Streaming) {
            _sessionState.value = current.copy(
                reconnecting = true,
                reconnectAttempt = reconnectFailures,
            )
        } else {
            _sessionState.value = DisplaySessionState.Connecting(
                endpoint = endpoint,
                stage = SessionStage.CONNECTING_SOCKET,
                reconnectAttempt = reconnectFailures,
            )
        }

        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(backoffMs)
            if (activeEndpoint == endpoint && !inBackground) {
                startAttempt(endpoint)
            }
        }
    }

    private fun updateConnectingStage(endpoint: ExtendEndpoint, stage: SessionStage) {
        if (!hasStreamedInSession) {
            _sessionState.value = DisplaySessionState.Connecting(
                endpoint = endpoint,
                stage = stage,
                reconnectAttempt = reconnectFailures,
            )
        }
    }

    private fun updateStatsLoops() {
        if (inBackground || activeSession == null) {
            stopStatsLoops()
            return
        }

        if (localDiagnosticsVisible) {
            if (localStatsJob?.isActive != true) {
                localStatsCalculator.reset()
                localStatsJob = scope.launch {
                    while (isActive && localDiagnosticsVisible && !inBackground) {
                        val session = activeSession ?: break
                        engine.collectStats { sample ->
                            scope.launch {
                                if (sample != null && localDiagnosticsVisible && !inBackground && session === activeSession) {
                                    _diagnostics.value = localStatsCalculator.update(sample)
                                }
                            }
                        }
                        delay(LOCAL_STATS_INTERVAL_MS)
                    }
                }
            }
        } else {
            localStatsJob?.cancel()
            localStatsJob = null
        }

        if (desktopDiagnosticsSubscribed) {
            if (desktopStatsJob?.isActive != true) {
                desktopStatsCalculator.reset()
                desktopStatsJob = scope.launch {
                    while (isActive && desktopDiagnosticsSubscribed && !inBackground) {
                        val session = activeSession ?: break
                        engine.collectStats { sample ->
                            scope.launch {
                                if (sample != null && desktopDiagnosticsSubscribed && !inBackground && activeSession === session) {
                                    val snapshot = desktopStatsCalculator.update(sample)
                                    // Read the activity window on the main thread. The fitted video can be letterboxed.
                                    val window = viewer?.takeIf { it.isAttachedToWindow }?.rootView
                                    val portrait = window?.takeIf { it.width > 0 && it.height > 0 && it.width != it.height }
                                        ?.let { it.height > it.width }
                                    scope.launch(Dispatchers.IO) {
                                        session.sendDesktopDiagnostics(WebRtcStatsCalculator.toDesktopFeedbackJson(snapshot, portrait))
                                    }
                                }
                            }
                        }
                        delay(DESKTOP_STATS_INTERVAL_MS)
                    }
                }
            }
        } else {
            desktopStatsJob?.cancel()
            desktopStatsJob = null
        }
    }

    private fun stopStatsLoops() {
        localStatsJob?.cancel()
        localStatsJob = null
        desktopStatsJob?.cancel()
        desktopStatsJob = null
    }

    private fun teardownActiveTransport() {
        reconnectJob?.cancel()
        reconnectJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        iceDisconnectJob?.cancel()
        iceDisconnectJob = null
        stopStatsLoops()
        releaseWifiLock()
        desktopDiagnosticsSubscribed = false
        val old = activeSession
        activeSession = null
        old?.close()
        engine.closePeerConnection()
    }

    private fun registerNetworkCallback() {
        if (networkCallbackRegistered) return
        val cm = connectivityManager ?: return
        runCatching {
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .build()
            cm.registerNetworkCallback(request, networkCallback)
            networkCallbackRegistered = true
        }
    }

    private fun acquireWifiLock() {
        val lock = wifiLock ?: return
        runCatching {
            if (!lock.isHeld) {
                lock.acquire()
                diagnosticLog.record("WIFI", "Low-latency Wi-Fi lock acquired")
            }
        }
    }

    private fun releaseWifiLock() {
        val lock = wifiLock ?: return
        runCatching {
            if (lock.isHeld) {
                lock.release()
                diagnosticLog.record("WIFI", "Low-latency Wi-Fi lock released")
            }
        }
    }

    private fun unregisterNetworkCallback() {
        if (!networkCallbackRegistered) return
        networkCallbackRegistered = false
        runCatching { connectivityManager?.unregisterNetworkCallback(networkCallback) }
    }

    companion object {
        private const val CONNECT_WATCHDOG_MS = 15_000L
        private const val ICE_DISCONNECT_GRACE_MS = 3_500L
        private const val BACKGROUND_SUSPEND_DELAY_MS = 15_000L
        private const val BASE_BACKOFF_MS = 600L
        private const val MAX_BACKOFF_MS = 8_000L
        private const val MAX_INITIAL_ATTEMPTS = 2
        private const val LOCAL_STATS_INTERVAL_MS = 1_000L
        private const val DESKTOP_STATS_INTERVAL_MS = 2_000L

        @Suppress("DEPRECATION")
        private fun createLowLatencyWifiLock(context: Context): WifiManager.WifiLock? = runCatching {
            val manager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return@runCatching null
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            manager.createWifiLock(mode, "Extend:LowLatency").apply {
                setReferenceCounted(false)
            }
        }.getOrNull()
    }
}
