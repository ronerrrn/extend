package io.extend.android.ui.viewer

import android.graphics.Color as AndroidColor
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.extend.android.core.diagnostics.ReceiverDiagnosticsSnapshot
import io.extend.android.core.storage.OrientationPreference
import io.extend.android.core.storage.ScalingMode
import io.extend.android.ui.components.DiagnosticsIcon
import io.extend.android.ui.components.DisconnectIcon
import io.extend.android.ui.components.RotateScreenIcon
import io.extend.android.ui.components.ScaleModeIcon
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import org.webrtc.SurfaceViewRenderer

/**
 * Full-screen native WebRTC video viewport.
 *
 * Performance invariant:
 * [VideoSurfaceLayer] does NOT read control-bar or diagnostics state, ensuring zero Compose
 * recompositions during active 60 FPS video streaming when overlays are hidden.
 */
@Composable
fun VirtualDisplayViewport(
    scalingMode: ScalingMode,
    orientation: OrientationPreference,
    diagnosticsVisible: Boolean,
    reconnecting: Boolean,
    reconnectAttempt: Int,
    controlsVisible: Boolean,
    onControlsVisibilityChange: (Boolean) -> Unit,
    diagnosticsFlow: StateFlow<ReceiverDiagnosticsSnapshot>,
    onBindRenderer: (SurfaceViewRenderer, ScalingMode) -> Unit,
    onUpdateScaling: (ScalingMode) -> Unit,
    onUnbindRenderer: (SurfaceViewRenderer) -> Unit,
    onCycleOrientation: () -> Unit,
    onToggleScaling: () -> Unit,
    onToggleDiagnostics: () -> Unit,
    onDisconnect: () -> Unit,
    showOverlays: Boolean,
    modifier: Modifier = Modifier,
) {
    var interactionCounter by remember { mutableIntStateOf(0) }

    // Auto-hide controls after 4 seconds of inactivity so nothing stays over the desktop.
    LaunchedEffect(controlsVisible, interactionCounter, showOverlays) {
        if (controlsVisible && showOverlays) {
            delay(4_000L)
            onControlsVisibilityChange(false)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        // Isolated native video layer — zero observation of HUD or toolbar state.
        VideoSurfaceLayer(
            scalingMode = scalingMode,
            onBindRenderer = onBindRenderer,
            onUpdateScaling = onUpdateScaling,
            onUnbindRenderer = onUnbindRenderer,
            modifier = Modifier.fillMaxSize(),
        )

        if (showOverlays) {
            // Transparent tap detector (no ripple flash over desktop content).
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = {
                                interactionCounter++
                                onControlsVisibilityChange(!controlsVisible)
                            },
                        )
                    },
            )

            // Isolated diagnostics HUD collector — only subscribes when explicitly enabled.
            if (diagnosticsVisible) {
                DiagnosticsHudHost(
                    diagnosticsFlow = diagnosticsFlow,
                    onClose = onToggleDiagnostics,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(14.dp),
                )
            }

            // Subtle reconnecting indicator only during transient drops.
            AnimatedVisibility(
                visible = reconnecting,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(180)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(top = 14.dp),
            ) {
                ReconnectingPill(
                    attempt = reconnectAttempt,
                    onCancel = onDisconnect,
                )
            }

            // Compact hideable bottom monochrome control dock.
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(tween(180)) + slideInVertically(tween(200)) { it / 2 },
                exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 16.dp, vertical = 16.dp),
            ) {
                CompactControlDock(
                    orientation = orientation,
                    scalingMode = scalingMode,
                    diagnosticsVisible = diagnosticsVisible,
                    onCycleOrientation = {
                        interactionCounter++
                        onCycleOrientation()
                    },
                    onToggleScaling = {
                        interactionCounter++
                        onToggleScaling()
                    },
                    onToggleDiagnostics = {
                        interactionCounter++
                        onToggleDiagnostics()
                    },
                    onDisconnect = onDisconnect,
                )
            }
        }
    }
}

@Composable
private fun VideoSurfaceLayer(
    scalingMode: ScalingMode,
    onBindRenderer: (SurfaceViewRenderer, ScalingMode) -> Unit,
    onUpdateScaling: (ScalingMode) -> Unit,
    onUnbindRenderer: (SurfaceViewRenderer) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val renderer = remember(context) {
        SurfaceViewRenderer(context).apply {
            setZOrderMediaOverlay(false)
        }
    }
    // Host SurfaceViewRenderer inside a FrameLayout with WRAP_CONTENT + Gravity.CENTER so
    // VideoLayoutMeasure receives MeasureSpec.AT_MOST and SCALE_ASPECT_FIT preserves the
    // exact desktop aspect ratio without cropping on ultra-wide (e.g. 20:9) screens.
    val container = remember(context, renderer) {
        FrameLayout(context).apply {
            setBackgroundColor(AndroidColor.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            addView(
                renderer,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                ),
            )
        }
    }

    DisposableEffect(renderer) {
        onBindRenderer(renderer, scalingMode)
        onDispose {
            onUnbindRenderer(renderer)
        }
    }

    LaunchedEffect(renderer, scalingMode) {
        onUpdateScaling(scalingMode)
    }

    AndroidView(
        factory = { container },
        modifier = modifier,
    )
}

@Composable
private fun DiagnosticsHudHost(
    diagnosticsFlow: StateFlow<ReceiverDiagnosticsSnapshot>,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot by diagnosticsFlow.collectAsStateWithLifecycle()
    DiagnosticsHudCard(
        stats = snapshot,
        onClose = onClose,
        modifier = modifier,
    )
}

@Composable
private fun ReconnectingPill(
    attempt: Int,
    onCancel: () -> Unit,
) {
    Surface(
        color = Color(0xE0101010),
        contentColor = Color(0xFFFAFAFA),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, Color(0x38FFFFFF)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFFAFAFA)),
            )
            Text(
                text = if (attempt > 1) "Переподключение (#$attempt)…" else "Восстановление связи…",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = Color(0xFFFAFAFA),
            )
            Text(
                text = "Отменить",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFB8B8B8),
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onCancel)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun CompactControlDock(
    orientation: OrientationPreference,
    scalingMode: ScalingMode,
    diagnosticsVisible: Boolean,
    onCycleOrientation: () -> Unit,
    onToggleScaling: () -> Unit,
    onToggleDiagnostics: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val orientationLabel = when (orientation) {
        OrientationPreference.AUTO -> "Авто"
        OrientationPreference.LANDSCAPE -> "Альб."
        OrientationPreference.PORTRAIT -> "Книж."
    }
    val scalingLabel = when (scalingMode) {
        ScalingMode.FIT -> "Вписать"
        ScalingMode.FILL -> "Заполн."
    }

    Surface(
        color = Color(0xE6101010),
        contentColor = Color(0xFFFAFAFA),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, Color(0x33FFFFFF)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DockActionButton(
                label = orientationLabel,
                active = orientation != OrientationPreference.AUTO,
                onClick = onCycleOrientation,
            ) { tint ->
                RotateScreenIcon(tint = tint, size = 17.dp)
            }

            DockActionButton(
                label = scalingLabel,
                active = scalingMode == ScalingMode.FILL,
                onClick = onToggleScaling,
            ) { tint ->
                ScaleModeIcon(tint = tint, isFill = scalingMode == ScalingMode.FILL, size = 17.dp)
            }

            DockActionButton(
                label = "Стат.",
                active = diagnosticsVisible,
                onClick = onToggleDiagnostics,
            ) { tint ->
                DiagnosticsIcon(tint = tint, size = 17.dp)
            }

            Spacer(modifier = Modifier.width(2.dp))

            // High-contrast inverted disconnect action
            Surface(
                onClick = onDisconnect,
                color = Color(0xFFFAFAFA),
                contentColor = Color(0xFF0A0A0A),
                shape = RoundedCornerShape(8.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DisconnectIcon(tint = Color(0xFF0A0A0A), size = 15.dp)
                    Text(
                        text = "Отключить",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF0A0A0A),
                    )
                }
            }
        }
    }
}

@Composable
private fun DockActionButton(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit,
) {
    val bg = if (active) Color(0x2EFFFFFF) else Color.Transparent
    val fg = if (active) Color(0xFFFAFAFA) else Color(0xFFD0D0D0)

    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        icon(fg)
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
        )
    }
}
