package io.extend.android.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.extend.android.core.storage.AppPreferences
import io.extend.android.core.storage.OrientationPreference
import io.extend.android.core.storage.ScalingMode
import io.extend.android.core.storage.ThemePreference
import io.extend.android.ui.components.BackIcon
import io.extend.android.ui.theme.ExtendTheme

@Composable
fun SettingsScreen(
    preferences: AppPreferences,
    diagnosticLogLinesProvider: () -> List<String>,
    diagnosticLogTextProvider: () -> String,
    onThemeChange: (ThemePreference) -> Unit,
    onScalingChange: (ScalingMode) -> Unit,
    onOrientationChange: (OrientationPreference) -> Unit,
    onDiagnosticsOnStartChange: (Boolean) -> Unit,
    onKeepScreenAwakeChange: (Boolean) -> Unit,
    onPreferHardwareH264Change: (Boolean) -> Unit,
    onClearHistory: () -> Unit,
    onClearSessionKeys: () -> Unit,
    onClearDiagnosticLog: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = ExtendTheme.palette
    val context = LocalContext.current
    var clearedBanner by remember { mutableStateOf<String?>(null) }
    var diagLines by remember { mutableStateOf(diagnosticLogLinesProvider()) }
    var diagNotice by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                onClick = onBack,
                color = palette.surface,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    BackIcon(tint = palette.inkPrimary, size = 19.dp)
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = "Настройки",
                style = MaterialTheme.typography.headlineSmall,
                color = palette.inkPrimary,
            )
        }

        HorizontalDivider(thickness = 1.dp, color = palette.border)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "theme") {
                SettingsGroup(title = "Оформление") {
                    SegmentedSelector(
                        options = listOf(
                            ThemePreference.SYSTEM to "Системная",
                            ThemePreference.LIGHT to "Светлая",
                            ThemePreference.DARK to "Тёмная",
                        ),
                        selected = preferences.theme,
                        onSelect = onThemeChange,
                    )
                }
            }

            item(key = "display") {
                SettingsGroup(title = "Виртуальный монитор") {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Ориентация по умолчанию",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.inkPrimary,
                            )
                            SegmentedSelector(
                                options = listOf(
                                    OrientationPreference.AUTO to "Авто",
                                    OrientationPreference.LANDSCAPE to "Альбомная",
                                    OrientationPreference.PORTRAIT to "Книжная",
                                ),
                                selected = preferences.defaultOrientation,
                                onSelect = onOrientationChange,
                            )
                        }

                        HorizontalDivider(thickness = 1.dp, color = palette.border)

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Масштабирование по умолчанию",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.inkPrimary,
                            )
                            SegmentedSelector(
                                options = listOf(
                                    ScalingMode.FIT to "Вписать (без обрезки)",
                                    ScalingMode.FILL to "Заполнить экран",
                                ),
                                selected = preferences.defaultScaling,
                                onSelect = onScalingChange,
                            )
                        }

                        HorizontalDivider(thickness = 1.dp, color = palette.border)

                        ToggleRow(
                            title = "Приоритет аппаратного H.264",
                            subtitle = "Если выключено, сначала пробуем программный H.264. При наличии обоих декодеров второй служит резервом. Для следующего подключения.",
                            checked = preferences.preferHardwareH264,
                            onCheckedChange = onPreferHardwareH264Change,
                        )

                        HorizontalDivider(thickness = 1.dp, color = palette.border)

                        ToggleRow(
                            title = "Не выключать экран",
                            subtitle = "Удерживать подсветку активной во время трансляции рабочего стола.",
                            checked = preferences.keepScreenAwake,
                            onCheckedChange = onKeepScreenAwakeChange,
                        )

                        HorizontalDivider(thickness = 1.dp, color = palette.border)

                        ToggleRow(
                            title = "Открывать диагностику при запуске",
                            subtitle = "Статистика собирается при открытой панели на телефоне или ПК.",
                            checked = preferences.showDiagnosticsOnStart,
                            onCheckedChange = onDiagnosticsOnStartChange,
                        )
                    }
                }
            }

            item(key = "security") {
                SettingsGroup(title = "Безопасность и данные") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "Одноразовые коды сопряжения никогда не записываются на диск. Ключ восстановления текущего сеанса защищён Android Keystore (AES-256-GCM) и сохраняется для повторного подключения. Удалите запись истории или сбросьте ключи, чтобы забыть сопряжение. Приложение не отправляет аналитику и не обращается к внешним серверам.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary,
                        )

                        if (clearedBanner != null) {
                            Surface(
                                color = palette.surfaceSubtle,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, palette.border),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = clearedBanner.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.inkPrimary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                onClearSessionKeys()
                                clearedBanner = "Ключи восстановления сеансов удалены из Android Keystore."
                            },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, palette.borderStrong),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.inkPrimary),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Сбросить ключи активных сеансов")
                        }

                        OutlinedButton(
                            onClick = {
                                onClearHistory()
                                clearedBanner = "История подключений очищена."
                            },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, palette.borderStrong),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.inkPrimary),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Очистить историю подключений")
                        }
                    }
                }
            }

            item(key = "error_diagnostics") {
                SettingsGroup(title = "Локальный журнал диагностики") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Хранится только на устройстве. Одноразовые коды, ключи сеанса и параметры SDP автоматически исключаются.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary,
                        )

                        Surface(
                            color = palette.background,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, palette.border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 72.dp, max = 180.dp),
                        ) {
                            val scrollState = rememberScrollState()
                            val contentText = if (diagLines.isEmpty()) {
                                "Записей пока нет."
                            } else {
                                diagLines.joinToString("\n")
                            }
                            Text(
                                text = contentText,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                ),
                                color = if (diagLines.isEmpty()) palette.inkMuted else palette.inkSecondary,
                                modifier = Modifier
                                    .verticalScroll(scrollState)
                                    .padding(10.dp),
                            )
                        }

                        if (diagNotice != null) {
                            Text(
                                text = diagNotice.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.inkPrimary,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val text = diagnosticLogTextProvider()
                                    if (text.isNotBlank()) {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("Extend diagnostics", text))
                                        diagNotice = "Журнал скопирован в буфер обмена."
                                    } else {
                                        diagNotice = "Журнал пуст."
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, palette.borderStrong),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.inkPrimary),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Скопировать")
                            }

                            OutlinedButton(
                                onClick = {
                                    onClearDiagnosticLog()
                                    diagLines = emptyList()
                                    diagNotice = "Локальный журнал очищен."
                                },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, palette.borderStrong),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.inkPrimary),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Очистить")
                            }
                        }
                    }
                }
            }

            item(key = "licenses") {
                SettingsGroup(title = "О приложении и лицензии") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Extend Android ${io.extend.android.BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.titleSmall,
                            color = palette.inkPrimary,
                        )
                        Text(
                            text = "Открытые компоненты сборки:",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.inkSecondary,
                        )
                        LicenseLine("WebRTC Android SDK (io.github.webrtc-sdk, M150)", "BSD-3-Clause")
                        LicenseLine("Jetpack Compose, Material 3, AndroidX, CameraX", "Apache-2.0")
                        LicenseLine("Kotlin Standard Library & Coroutines", "Apache-2.0")
                        LicenseLine("ZXing Core (локальное декодирование QR)", "Apache-2.0")
                    }
                }
            }

            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun SettingsGroup(
    title: String,
    content: @Composable () -> Unit,
) {
    val palette = ExtendTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = palette.inkMuted,
        )
        Surface(
            color = palette.surface,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(modifier = Modifier.padding(16.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun <T> SegmentedSelector(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    val palette = ExtendTheme.palette
    Surface(
        color = palette.surfaceSubtle,
        shape = RoundedCornerShape(9.dp),
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            for ((value, label) in options) {
                val active = value == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (active) palette.accentFill else palette.surfaceSubtle)
                        .clickable { onSelect(value) }
                        .padding(vertical = 9.dp, horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = if (active) palette.accentContent else palette.inkSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = ExtendTheme.palette
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = palette.inkPrimary,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = palette.inkSecondary,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.accentContent,
                checkedTrackColor = palette.accentFill,
                uncheckedThumbColor = palette.inkSecondary,
                uncheckedTrackColor = palette.surfaceSubtle,
                uncheckedBorderColor = palette.borderStrong,
            ),
        )
    }
}

@Composable
private fun LicenseLine(name: String, license: String) {
    val palette = ExtendTheme.palette
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.bodySmall,
            color = palette.inkPrimary,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = license,
            style = MaterialTheme.typography.labelSmall,
            color = palette.inkMuted,
        )
    }
}
