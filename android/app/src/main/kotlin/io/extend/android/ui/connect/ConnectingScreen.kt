package io.extend.android.ui.connect

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.extend.android.core.protocol.ExtendEndpoint
import io.extend.android.ui.components.ExtendLogoMark
import io.extend.android.ui.theme.ExtendTheme

enum class ConnectionPhase {
    CONNECTING_SOCKET,
    AUTHENTICATING,
    NEGOTIATING_WEBRTC,
    WAITING_FIRST_FRAME,
}

data class ConnectionErrorInfo(
    val title: String,
    val detail: String,
    val requiresNewCode: Boolean,
)

@Composable
fun ConnectingScreen(
    endpoint: ExtendEndpoint,
    phase: ConnectionPhase,
    reconnectingAttempt: Int,
    error: ConnectionErrorInfo?,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onEnterNewCode: () -> Unit,
    onScanNewQr: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = ExtendTheme.palette

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 24.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Top Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ExtendLogoMark(
                    tint = palette.inkPrimary,
                    cutoutFill = palette.background,
                    size = 24.dp,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Extend",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.inkPrimary,
                )
            }

            Surface(
                color = palette.surface,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, palette.border),
            ) {
                Text(
                    text = endpoint.hostPort,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.inkSecondary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }

        // Center Stage: animated state transitions
        AnimatedContent(
            targetState = error,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
            label = "connecting_content",
        ) { currentError ->
            if (currentError != null) {
                ErrorCard(
                    error = currentError,
                    onRetry = onRetry,
                    onEnterNewCode = onEnterNewCode,
                    onScanNewQr = onScanNewQr,
                )
            } else {
                ProgressStepper(
                    phase = phase,
                    reconnectingAttempt = reconnectingAttempt,
                )
            }
        }

        // Bottom Cancel Action
        OutlinedButton(
            onClick = onCancel,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, palette.borderStrong),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = palette.surface,
                contentColor = palette.inkPrimary,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
        ) {
            Text(
                text = if (error != null) "На главный экран" else "Отменить подключение",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun ProgressStepper(
    phase: ConnectionPhase,
    reconnectingAttempt: Int,
) {
    val palette = ExtendTheme.palette
    val pulseTransition = rememberInfiniteTransition(label = "step_pulse")
    val activeAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(750),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "dot_alpha",
    )

    val steps = listOf(
        ConnectionPhase.CONNECTING_SOCKET to "Подключение к компьютеру",
        ConnectionPhase.AUTHENTICATING to "Проверка сопряжения HMAC-SHA256",
        ConnectionPhase.NEGOTIATING_WEBRTC to "Согласование WebRTC (DTLS-SRTP)",
        ConnectionPhase.WAITING_FIRST_FRAME to "Запуск аппаратного декодера",
    )

    val activeIndex = phase.ordinal

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = if (reconnectingAttempt > 0) {
                    "Восстановление связи…"
                } else {
                    "Подключение…"
                },
                style = MaterialTheme.typography.headlineMedium,
                color = palette.inkPrimary,
            )
            Text(
                text = if (reconnectingAttempt > 0) {
                    "Попытка #$reconnectingAttempt. Проверьте, что ПК и телефон остаются в одной сети."
                } else {
                    "Устанавливается прямое локальное соединение без внешних серверов."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = palette.inkSecondary,
            )
        }

        Surface(
            color = palette.surface,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                steps.forEachIndexed { index, (_, label) ->
                    val completed = index < activeIndex
                    val active = index == activeIndex
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .alpha(if (active) activeAlpha else 1f)
                                .background(
                                    when {
                                        completed -> palette.inkPrimary
                                        active -> palette.inkPrimary
                                        else -> palette.borderStrong
                                    },
                                ),
                        )
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            color = when {
                                active -> palette.inkPrimary
                                completed -> palette.inkSecondary
                                else -> palette.inkMuted
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ErrorCard(
    error: ConnectionErrorInfo,
    onRetry: () -> Unit,
    onEnterNewCode: () -> Unit,
    onScanNewQr: () -> Unit,
) {
    val palette = ExtendTheme.palette

    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, palette.borderStrong),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = error.title,
                style = MaterialTheme.typography.headlineSmall,
                color = palette.inkPrimary,
            )
            Text(
                text = error.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.inkSecondary,
            )

            Spacer(modifier = Modifier.height(6.dp))

            if (error.requiresNewCode) {
                Button(
                    onClick = onScanNewQr,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accentFill,
                        contentColor = palette.accentContent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text("Сканировать новый QR-код")
                }

                OutlinedButton(
                    onClick = onEnterNewCode,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, palette.borderStrong),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.inkPrimary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                ) {
                    Text("Ввести новый код вручную")
                }
            } else {
                Button(
                    onClick = onRetry,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accentFill,
                        contentColor = palette.accentContent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text("Повторить подключение")
                }
            }
        }
    }
}
