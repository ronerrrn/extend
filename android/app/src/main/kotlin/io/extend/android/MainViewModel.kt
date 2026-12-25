package io.extend.android

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.extend.android.core.diagnostics.ReceiverDiagnosticsSnapshot
import io.extend.android.core.protocol.ExtendEndpoint
import io.extend.android.core.protocol.PairingQrPayload
import io.extend.android.core.storage.AppPreferences
import io.extend.android.core.storage.AppPreferencesStore
import io.extend.android.core.storage.ConnectionHistoryEntry
import io.extend.android.core.storage.HistoryStore
import io.extend.android.core.storage.LocalDiagnosticLog
import io.extend.android.core.storage.OrientationPreference
import io.extend.android.core.storage.ScalingMode
import io.extend.android.core.storage.SecureSessionStore
import io.extend.android.core.storage.ThemePreference
import io.extend.android.feature.webrtc.DisplaySessionState
import io.extend.android.feature.webrtc.ExtendSessionController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import org.webrtc.SurfaceViewRenderer

sealed interface AppRoute {
    data object Home : AppRoute
    data object QrScanner : AppRoute
    data object Settings : AppRoute
    data object Session : AppRoute
}

data class ManualConnectPrompt(
    val visible: Boolean = false,
    val prefillAddress: String = "",
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val historyStore = HistoryStore(application)
    private val secureSessionStore = SecureSessionStore(application)
    private val preferencesStore = AppPreferencesStore(application)
    private val diagnosticLog: LocalDiagnosticLog =
        (application as? ExtendApplication)?.diagnosticLog ?: LocalDiagnosticLog(application)

    private val sessionController = ExtendSessionController(
        context = application,
        historyStore = historyStore,
        secureSessionStore = secureSessionStore,
        diagnosticLog = diagnosticLog,
        preferHardwareH264Provider = { preferencesStore.preferences.value.preferHardwareH264 },
    )

    val preferences: StateFlow<AppPreferences> = preferencesStore.preferences
    val history: StateFlow<List<ConnectionHistoryEntry>> = historyStore.entries
    val sessionState: StateFlow<DisplaySessionState> = sessionController.sessionState
    val diagnostics: StateFlow<ReceiverDiagnosticsSnapshot> = sessionController.diagnostics

    private val _route = MutableStateFlow<AppRoute>(AppRoute.Home)
    val route: StateFlow<AppRoute> = _route.asStateFlow()

    private val _manualPrompt = MutableStateFlow(ManualConnectPrompt())
    val manualPrompt: StateFlow<ManualConnectPrompt> = _manualPrompt.asStateFlow()

    private val _resumableIds = MutableStateFlow<Set<String>>(emptySet())
    val resumableIds: StateFlow<Set<String>> = _resumableIds.asStateFlow()

    private val _viewerScaling = MutableStateFlow(preferencesStore.preferences.value.defaultScaling)
    val viewerScaling: StateFlow<ScalingMode> = _viewerScaling.asStateFlow()

    private val _viewerOrientation = MutableStateFlow(preferencesStore.preferences.value.defaultOrientation)
    val viewerOrientation: StateFlow<OrientationPreference> = _viewerOrientation.asStateFlow()

    private val _viewerDiagnosticsVisible = MutableStateFlow(false)
    val viewerDiagnosticsVisible: StateFlow<Boolean> = _viewerDiagnosticsVisible.asStateFlow()

    private val _viewerControlsVisible = MutableStateFlow(false)
    val viewerControlsVisible: StateFlow<Boolean> = _viewerControlsVisible.asStateFlow()

    init {
        historyStore.entries
            .onEach { refreshResumableIds(it) }
            .launchIn(viewModelScope)

        sessionController.sessionState
            .onEach { state ->
                if (state is DisplaySessionState.Streaming ||
                    state is DisplaySessionState.Failed ||
                    state is DisplaySessionState.Idle
                ) {
                    refreshResumableIds(historyStore.entries.value)
                }
            }
            .launchIn(viewModelScope)
    }

    fun openQrScanner() {
        _manualPrompt.value = ManualConnectPrompt(visible = false)
        _route.value = AppRoute.QrScanner
    }

    fun openSettings() {
        _route.value = AppRoute.Settings
    }

    fun openManualConnect(prefillAddress: String = "") {
        _route.value = AppRoute.Home
        _manualPrompt.value = ManualConnectPrompt(visible = true, prefillAddress = prefillAddress)
    }

    fun dismissManualConnect() {
        _manualPrompt.value = ManualConnectPrompt(visible = false)
    }

    fun navigateHome() {
        if (_route.value == AppRoute.Session) {
            disconnectSession()
        } else {
            _route.value = AppRoute.Home
        }
    }

    fun connectWithPayload(payload: PairingQrPayload) {
        _manualPrompt.value = ManualConnectPrompt(visible = false)
        prepareViewerDefaults()
        _route.value = AppRoute.Session
        sessionController.connectWithCode(payload.endpoint, payload.pairingCode)
    }

    fun onHistoryEntryClicked(entry: ConnectionHistoryEntry, canResume: Boolean) {
        if (canResume) {
            prepareViewerDefaults()
            val started = sessionController.resumeSavedSession(entry.endpoint)
            if (started) {
                _route.value = AppRoute.Session
                return
            }
            refreshResumableIds(historyStore.entries.value)
        }
        openManualConnect(prefillAddress = entry.endpoint.hostPort)
    }

    fun retryCurrentSession() {
        sessionController.retryConnection()
    }

    fun enterNewCodeForCurrentEndpoint() {
        val current = sessionState.value
        val hostPort = when (current) {
            is DisplaySessionState.Connecting -> current.endpoint.hostPort
            is DisplaySessionState.Streaming -> current.endpoint.hostPort
            is DisplaySessionState.Failed -> current.endpoint.hostPort
            DisplaySessionState.Idle -> ""
        }
        disconnectSession()
        openManualConnect(prefillAddress = hostPort)
    }

    fun scanNewQrForSession() {
        disconnectSession()
        openQrScanner()
    }

    fun disconnectSession() {
        sessionController.setLocalDiagnosticsVisible(false)
        _viewerDiagnosticsVisible.value = false
        _viewerControlsVisible.value = false
        sessionController.disconnect(clearSavedSession = false)
        refreshResumableIds(historyStore.entries.value)
        _route.value = AppRoute.Home
    }

    fun bindVideoRenderer(renderer: SurfaceViewRenderer, scalingMode: ScalingMode) {
        sessionController.bindVideoRenderer(renderer, scalingMode)
    }

    fun updateVideoScaling(scalingMode: ScalingMode) {
        sessionController.updateScalingMode(scalingMode)
    }

    fun unbindVideoRenderer(renderer: SurfaceViewRenderer) {
        sessionController.unbindVideoRenderer(renderer)
    }

    fun setViewerControlsVisible(visible: Boolean) {
        _viewerControlsVisible.value = visible
    }

    fun toggleViewerScaling() {
        val next = when (_viewerScaling.value) {
            ScalingMode.FIT -> ScalingMode.FILL
            ScalingMode.FILL -> ScalingMode.FIT
        }
        _viewerScaling.value = next
    }

    fun cycleViewerOrientation() {
        val next = when (_viewerOrientation.value) {
            OrientationPreference.AUTO -> OrientationPreference.LANDSCAPE
            OrientationPreference.LANDSCAPE -> OrientationPreference.PORTRAIT
            OrientationPreference.PORTRAIT -> OrientationPreference.AUTO
        }
        _viewerOrientation.value = next
    }

    fun toggleViewerDiagnostics() {
        val next = !_viewerDiagnosticsVisible.value
        _viewerDiagnosticsVisible.value = next
        sessionController.setLocalDiagnosticsVisible(next)
    }

    fun deleteHistoryEntry(endpoint: ExtendEndpoint) {
        secureSessionStore.clearResumeKey(endpoint)
        historyStore.remove(endpoint)
        refreshResumableIds(historyStore.entries.value)
    }

    fun clearHistory() {
        secureSessionStore.clearAll()
        historyStore.clearAll()
        refreshResumableIds(emptyList())
    }

    fun clearSavedSessionKeys() {
        secureSessionStore.clearAll()
        refreshResumableIds(historyStore.entries.value)
    }

    fun readDiagnosticLogLines(): List<String> = diagnosticLog.readRecentLines(maxLines = 40)

    fun readDiagnosticLogText(): String = diagnosticLog.readAsText()

    fun clearDiagnosticLog() {
        diagnosticLog.clear()
    }

    fun setTheme(theme: ThemePreference) = preferencesStore.setTheme(theme)
    fun setDefaultScaling(scaling: ScalingMode) = preferencesStore.setDefaultScaling(scaling)
    fun setDefaultOrientation(orientation: OrientationPreference) =
        preferencesStore.setDefaultOrientation(orientation)
    fun setShowDiagnosticsOnStart(enabled: Boolean) =
        preferencesStore.setShowDiagnosticsOnStart(enabled)
    fun setKeepScreenAwake(enabled: Boolean) = preferencesStore.setKeepScreenAwake(enabled)
    fun setPreferHardwareH264(enabled: Boolean) = preferencesStore.setPreferHardwareH264(enabled)

    fun onAppForegrounded() {
        sessionController.onAppForegrounded()
    }

    fun onAppBackgrounded() {
        sessionController.onAppBackgrounded()
    }

    private fun prepareViewerDefaults() {
        val prefs = preferencesStore.preferences.value
        _viewerScaling.value = prefs.defaultScaling
        _viewerOrientation.value = prefs.defaultOrientation
        _viewerControlsVisible.value = false
        _viewerDiagnosticsVisible.value = prefs.showDiagnosticsOnStart
        sessionController.setLocalDiagnosticsVisible(prefs.showDiagnosticsOnStart)
    }

    private fun refreshResumableIds(entries: List<ConnectionHistoryEntry>) {
        _resumableIds.value = entries
            .filter { secureSessionStore.hasResumeKey(it.endpoint) }
            .mapTo(HashSet()) { it.id }
    }

    override fun onCleared() {
        super.onCleared()
        sessionController.dispose()
    }
}
