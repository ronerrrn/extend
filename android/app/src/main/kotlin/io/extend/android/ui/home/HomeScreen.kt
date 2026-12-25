package io.extend.android.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.extend.android.core.protocol.ExtendEndpoint
import io.extend.android.core.storage.ConnectionHistoryEntry
import io.extend.android.ui.components.ExtendLogoMark
import io.extend.android.ui.components.ManualConnectIcon
import io.extend.android.ui.components.QrCodeIcon
import io.extend.android.ui.components.SettingsIcon
import io.extend.android.ui.components.TrashIcon
import io.extend.android.ui.theme.ExtendTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    history: List<ConnectionHistoryEntry>,
    resumableEndpointIds: Set<String>,
    onScanQrClick: () -> Unit,
    onManualConnectClick: () -> Unit,
    onHistoryEntryClick: (ConnectionHistoryEntry, Boolean) -> Unit,
    onDeleteHistoryEntry: (ExtendEndpoint) -> Unit,
    onClearHistory: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = ExtendTheme.palette

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        // Top Brand Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ExtendLogoMark(
                    tint = palette.inkPrimary,
                    cutoutFill = palette.background,
                    size = 28.dp,
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Extend",
                    style = MaterialTheme.typography.headlineSmall,
                    color = palette.inkPrimary,
                    letterSpacing = (-0.7).sp,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    color = palette.surfaceSubtle,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, palette.border),
                ) {
                    Text(
                        text = io.extend.android.BuildConfig.VERSION_NAME,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.inkSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            Surface(
                onClick = onSettingsClick,
                color = palette.surface,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.size(42.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    SettingsIcon(tint = palette.inkPrimary, size = 19.dp)
                }
            }
        }

        HorizontalDivider(thickness = 1.dp, color = palette.border)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // Hero & Primary Connection Actions
            item(key = "hero") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Второй монитор Windows",
                        style = MaterialTheme.typography.displaySmall,
                        color = palette.inkPrimary,
                    )
                    Text(
                        text = "Нативный WebRTC-клиент с аппаратным декодированием. Подключите телефон к той же локальной сети, что и ПК.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.inkSecondary,
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Button(
                        onClick = onScanQrClick,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accentFill,
                            contentColor = palette.accentContent,
                        ),
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                    ) {
                        QrCodeIcon(tint = palette.accentContent, size = 20.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Сканировать QR-код",
                            style = MaterialTheme.typography.labelLarge,
                            fontSize = 15.sp,
                        )
                    }

                    OutlinedButton(
                        onClick = onManualConnectClick,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, palette.borderStrong),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = palette.surface,
                            contentColor = palette.inkPrimary,
                        ),
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                    ) {
                        ManualConnectIcon(tint = palette.inkPrimary, size = 19.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Подключиться вручную",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // Recent Connections History (zero pairing codes stored)
            item(key = "history_section") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "История подключений",
                            style = MaterialTheme.typography.titleMedium,
                            color = palette.inkPrimary,
                        )
                        AnimatedVisibility(visible = history.isNotEmpty()) {
                            TextButton(
                                onClick = onClearHistory,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = "Очистить",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.inkSecondary,
                                )
                            }
                        }
                    }

                    if (history.isEmpty()) {
                        Surface(
                            color = palette.surface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, palette.border),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "Недавних компьютеров пока нет",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.inkPrimary,
                                )
                                Text(
                                    text = "После успешного подключения здесь сохранятся только локальный адрес и последнее разрешение. Одноразовые коды сопряжения никогда не сохраняются.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.inkSecondary,
                                )
                            }
                        }
                    } else {
                        Surface(
                            color = palette.surface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, palette.border),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column {
                                history.forEachIndexed { index, entry ->
                                    val canResume = entry.id in resumableEndpointIds
                                    HistoryRow(
                                        entry = entry,
                                        canResume = canResume,
                                        onClick = { onHistoryEntryClick(entry, canResume) },
                                        onDelete = { onDeleteHistoryEntry(entry.endpoint) },
                                    )
                                    if (index < history.lastIndex) {
                                        HorizontalDivider(thickness = 1.dp, color = palette.border)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Quiet Technical Footer
            item(key = "footer") {
                Surface(
                    color = palette.surfaceSubtle,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Только локальная сеть · DTLS-SRTP · Без телеметрии",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(
    entry: ConnectionHistoryEntry,
    canResume: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = ExtendTheme.palette
    val formattedDate = remember(entry.lastConnectedAtMs) {
        SimpleDateFormat("d MMM, HH:mm", Locale.forLanguageTag("ru")).format(Date(entry.lastConnectedAtMs))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "${entry.host}:${entry.port}",
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontFeatureSettings = "tnum",
                    ),
                    color = palette.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (canResume) {
                    Surface(
                        color = palette.accentFill,
                        shape = RoundedCornerShape(5.dp),
                    ) {
                        Text(
                            text = "Сеанс",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accentContent,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            val meta = buildString {
                if (!entry.lastResolution.isNullOrBlank()) {
                    append(entry.lastResolution)
                    append("  ·  ")
                }
                append(formattedDate)
                if (!canResume) {
                    append("  ·  нужен код")
                }
            }
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = palette.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onDelete),
            contentAlignment = Alignment.Center,
        ) {
            TrashIcon(tint = palette.inkMuted, size = 17.dp)
        }
    }
}
