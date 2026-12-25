package io.extend.android

import android.Manifest
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.extend.android.core.storage.OrientationPreference
import io.extend.android.core.storage.ThemePreference
import io.extend.android.feature.qr.QrScannerScreen
import io.extend.android.feature.webrtc.DisplaySessionState
import io.extend.android.feature.webrtc.SessionStage
import io.extend.android.ui.connect.ConnectingScreen
import io.extend.android.ui.connect.ConnectionErrorInfo
import io.extend.android.ui.connect.ConnectionPhase
import io.extend.android.ui.home.HomeScreen
import io.extend.android.ui.home.ManualConnectSheet
import io.extend.android.ui.settings.SettingsScreen
import io.extend.android.ui.theme.ExtendTheme
import io.extend.android.ui.viewer.VirtualDisplayViewport

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        configureDisplayCutout()

        setContent {
            val prefs by viewModel.preferences.collectAsStateWithLifecycle()
            val route by viewModel.route.collectAsStateWithLifecycle()
            val sessionState by viewModel.sessionState.collectAsStateWithLifecycle()
            val viewerOrientation by viewModel.viewerOrientation.collectAsStateWithLifecycle()

            val systemDark = isSystemInDarkTheme()
            val isDarkTheme = when (prefs.theme) {
                ThemePreference.SYSTEM -> systemDark
                ThemePreference.LIGHT -> false
                ThemePreference.DARK -> true
            }
            val isStreaming = route == AppRoute.Session && sessionState is DisplaySessionState.Streaming
            val isSessionActive = route == AppRoute.Session &&
                (sessionState is DisplaySessionState.Connecting || sessionState is DisplaySessionState.Streaming)

            // Sync status/navigation bar contrast with monochrome theme.
            LaunchedEffect(isDarkTheme, isStreaming, route) {
                val forceDarkBars = isDarkTheme || isStreaming || route == AppRoute.QrScanner
                enableEdgeToEdge(
                    statusBarStyle = if (forceDarkBars) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                    },
                    navigationBarStyle = if (forceDarkBars) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                    },
                )
            }

            // Immersive full-screen mode without system bars during live streaming.
            LaunchedEffect(isStreaming) {
                setImmersiveFullscreen(isStreaming)
            }

            // Keep screen awake ONLY while actively connecting or streaming.
            LaunchedEffect(isSessionActive, prefs.keepScreenAwake) {
                setKeepScreenAwake(isSessionActive && prefs.keepScreenAwake)
            }

            // Orientation control only during active display viewing.
            LaunchedEffect(route, viewerOrientation) {
                requestedOrientation = if (route == AppRoute.Session) {
                    when (viewerOrientation) {
                        OrientationPreference.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        OrientationPreference.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        OrientationPreference.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                    }
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }

            ExtendTheme(preference = prefs.theme) {
                ExtendAppRoot(
                    activity = this,
                    viewModel = viewModel,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onAppForegrounded()
    }

    override fun onStop() {
        super.onStop()
        viewModel.onAppBackgrounded()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus &&
            viewModel.route.value == AppRoute.Session &&
            viewModel.sessionState.value is DisplaySessionState.Streaming
        ) {
            setImmersiveFullscreen(true)
        }
    }

    private fun configureDisplayCutout() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            window.attributes = lp
        }
    }

    private fun setImmersiveFullscreen(enabled: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (enabled) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun setKeepScreenAwake(keepOn: Boolean) {
        if (keepOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

@Composable
private fun ExtendAppRoot(
    activity: ComponentActivity,
    viewModel: MainViewModel,
) {
    val route by viewModel.route.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val resumableIds by viewModel.resumableIds.collectAsStateWithLifecycle()
    val manualPrompt by viewModel.manualPrompt.collectAsStateWithLifecycle()
    val sessionState by viewModel.sessionState.collectAsStateWithLifecycle()
    val viewerScaling by viewModel.viewerScaling.collectAsStateWithLifecycle()
    val viewerOrientation by viewModel.viewerOrientation.collectAsStateWithLifecycle()
    val viewerDiagnosticsVisible by viewModel.viewerDiagnosticsVisible.collectAsStateWithLifecycle()
    val viewerControlsVisible by viewModel.viewerControlsVisible.collectAsStateWithLifecycle()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
    }

    // Ask before scanning/typing a secret, so a denied permission cannot
    // consume a code or leave one saved in Activity state.
    var pendingLanAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val lanPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = pendingLanAction
        pendingLanAction = null
        if (granted) action?.invoke()
        else android.widget.Toast.makeText(
            activity, "Разрешите доступ к локальной сети для подключения к ПК", android.widget.Toast.LENGTH_LONG,
        ).show()
    }
    fun withLan(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 37 &&
            ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingLanAction = action
            lanPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        } else action()
    }

    BackHandler(enabled = route != AppRoute.Home) {
        when (route) {
            AppRoute.QrScanner, AppRoute.Settings -> viewModel.navigateHome()
            AppRoute.Session -> {
                if (sessionState is DisplaySessionState.Streaming) {
                    if (viewerControlsVisible) {
                        viewModel.disconnectSession()
                    } else {
                        viewModel.setViewerControlsVisible(true)
                    }
                } else {
                    viewModel.disconnectSession()
                }
            }
            AppRoute.Home -> Unit
        }
    }

    when (route) {
        AppRoute.Home -> {
            HomeScreen(
                history = history,
                resumableEndpointIds = resumableIds,
                onScanQrClick = {
                    withLan {
                        val granted = ContextCompat.checkSelfPermission(
                            activity,
                            Manifest.permission.CAMERA,
                        ) == PackageManager.PERMISSION_GRANTED
                        hasCameraPermission = granted
                        viewModel.openQrScanner()
                        if (!granted) cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                },
                onManualConnectClick = { withLan { viewModel.openManualConnect() } },
                onHistoryEntryClick = { entry, resume -> withLan { viewModel.onHistoryEntryClicked(entry, resume) } },
                onDeleteHistoryEntry = viewModel::deleteHistoryEntry,
                onClearHistory = viewModel::clearHistory,
                onSettingsClick = viewModel::openSettings,
            )

            if (manualPrompt.visible) {
                ManualConnectSheet(
                    initialAddress = manualPrompt.prefillAddress,
                    onConnect = viewModel::connectWithPayload,
                    onDismiss = viewModel::dismissManualConnect,
                )
            }
        }

        AppRoute.QrScanner -> {
            DisposableEffect(Unit) {
                hasCameraPermission = ContextCompat.checkSelfPermission(
                    activity,
                    Manifest.permission.CAMERA,
                ) == PackageManager.PERMISSION_GRANTED
                onDispose { }
            }
            QrScannerScreen(
                hasCameraPermission = hasCameraPermission,
                onRequestPermission = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) },
                onPayloadDetected = viewModel::connectWithPayload,
                onSwitchToManual = { viewModel.openManualConnect() },
                onClose = viewModel::navigateHome,
            )
        }

        AppRoute.Settings -> {
            SettingsScreen(
                preferences = prefs,
                diagnosticLogLinesProvider = viewModel::readDiagnosticLogLines,
                diagnosticLogTextProvider = viewModel::readDiagnosticLogText,
                onThemeChange = viewModel::setTheme,
                onScalingChange = viewModel::setDefaultScaling,
                onOrientationChange = viewModel::setDefaultOrientation,
                onDiagnosticsOnStartChange = viewModel::setShowDiagnosticsOnStart,
                onKeepScreenAwakeChange = viewModel::setKeepScreenAwake,
                onPreferHardwareH264Change = viewModel::setPreferHardwareH264,
                onClearHistory = viewModel::clearHistory,
                onClearSessionKeys = viewModel::clearSavedSessionKeys,
                onClearDiagnosticLog = viewModel::clearDiagnosticLog,
                onBack = viewModel::navigateHome,
            )
        }

        AppRoute.Session -> {
            Box(modifier = Modifier.fillMaxSize()) {
                val mountSurface = when (val s = sessionState) {
                    is DisplaySessionState.Streaming -> true
                    is DisplaySessionState.Connecting ->
                        s.stage == SessionStage.NEGOTIATING_WEBRTC ||
                            s.stage == SessionStage.WAITING_FIRST_FRAME
                    else -> false
                }
                val streamingState = sessionState as? DisplaySessionState.Streaming

                if (mountSurface) {
                    VirtualDisplayViewport(
                        scalingMode = viewerScaling,
                        orientation = viewerOrientation,
                        diagnosticsVisible = viewerDiagnosticsVisible,
                        reconnecting = streamingState?.reconnecting == true,
                        reconnectAttempt = streamingState?.reconnectAttempt ?: 0,
                        controlsVisible = viewerControlsVisible,
                        onControlsVisibilityChange = viewModel::setViewerControlsVisible,
                        diagnosticsFlow = viewModel.diagnostics,
                        onBindRenderer = viewModel::bindVideoRenderer,
                        onUpdateScaling = viewModel::updateVideoScaling,
                        onUnbindRenderer = viewModel::unbindVideoRenderer,
                        onCycleOrientation = viewModel::cycleViewerOrientation,
                        onToggleScaling = viewModel::toggleViewerScaling,
                        onToggleDiagnostics = viewModel::toggleViewerDiagnostics,
                        onDisconnect = viewModel::disconnectSession,
                        showOverlays = streamingState != null,
                    )
                }

                // Connecting / Error overlay sits cleanly over SurfaceView until first frame renders.
                AnimatedVisibility(
                    visible = streamingState == null && sessionState != DisplaySessionState.Idle,
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(240)),
                ) {
                    when (val state = sessionState) {
                        is DisplaySessionState.Connecting -> {
                            ConnectingScreen(
                                endpoint = state.endpoint,
                                phase = state.stage.toUiPhase(),
                                reconnectingAttempt = state.reconnectAttempt,
                                error = null,
                                onCancel = viewModel::disconnectSession,
                                onRetry = viewModel::retryCurrentSession,
                                onEnterNewCode = viewModel::enterNewCodeForCurrentEndpoint,
                                onScanNewQr = viewModel::scanNewQrForSession,
                            )
                        }
                        is DisplaySessionState.Failed -> {
                            ConnectingScreen(
                                endpoint = state.endpoint,
                                phase = ConnectionPhase.CONNECTING_SOCKET,
                                reconnectingAttempt = 0,
                                error = ConnectionErrorInfo(
                                    title = state.failure.title,
                                    detail = state.failure.detail,
                                    requiresNewCode = state.failure.requiresNewCode,
                                ),
                                onCancel = viewModel::disconnectSession,
                                onRetry = viewModel::retryCurrentSession,
                                onEnterNewCode = viewModel::enterNewCodeForCurrentEndpoint,
                                onScanNewQr = viewModel::scanNewQrForSession,
                            )
                        }
                        else -> Unit
                    }
                }
            }
        }
    }
}

private fun SessionStage.toUiPhase(): ConnectionPhase = when (this) {
    SessionStage.CONNECTING_SOCKET -> ConnectionPhase.CONNECTING_SOCKET
    SessionStage.AUTHENTICATING -> ConnectionPhase.AUTHENTICATING
    SessionStage.NEGOTIATING_WEBRTC -> ConnectionPhase.NEGOTIATING_WEBRTC
    SessionStage.WAITING_FIRST_FRAME -> ConnectionPhase.WAITING_FIRST_FRAME
}
