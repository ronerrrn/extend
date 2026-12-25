package io.extend.android.ui.viewer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.extend.android.core.diagnostics.DecoderType
import io.extend.android.core.diagnostics.ReceiverDiagnosticsSnapshot
import io.extend.android.ui.components.DisconnectIcon
import java.util.Locale

@Composable
fun DiagnosticsHudCard(
    stats: ReceiverDiagnosticsSnapshot,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val labelStyle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        color = Color(0xFF9E9E9E),
    )
    val valueStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum",
        color = Color(0xFFFAFAFA),
    )

    Surface(
        color = Color(0xDB0C0C0C),
        contentColor = Color(0xFFFAFAFA),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, Color(0x33FFFFFF)),
        modifier = modifier.widthIn(min = 248.dp, max = 312.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            // Header with live headline numbers
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = formatRate(stats.effectiveFps, " FPS"),
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                            color = Color(0xFFFAFAFA),
                        ),
                    )
                    Text(
                        text = formatResolution(stats.width, stats.height),
                        style = valueStyle.copy(color = Color(0xFFC8C8C8)),
                    )
                }

                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    DisconnectIcon(tint = Color(0xFFA0A0A0), size = 13.dp)
                }
            }

            HorizontalDivider(thickness = 1.dp, color = Color(0x22FFFFFF))

            StatRow(
                label = "Декод / Вывод",
                value = "${formatNum(stats.decodeFps, 1)} / ${formatNum(stats.renderFps, 1)} FPS",
                labelStyle = labelStyle,
                valueStyle = valueStyle,
            )
            StatRow(
                label = "Битрейт",
                value = formatRate(stats.bitrateMbps, " Мбит/с", digits = 2),
                labelStyle = labelStyle,
                valueStyle = valueStyle,
            )
            StatRow(
                label = "Кодек / Тип",
                value = formatCodecAndType(stats.codec, stats.decoderType),
                labelStyle = labelStyle,
                valueStyle = valueStyle,
            )
            if (!stats.decoderImplementation.isNullOrBlank()) {
                StatRow(
                    label = "Декодер",
                    value = stats.decoderImplementation.orEmpty(),
                    labelStyle = labelStyle,
                    valueStyle = valueStyle,
                )
            }
            StatRow(
                label = "Время декодирования",
                value = formatRate(stats.decodeTimeMs, " мс"),
                labelStyle = labelStyle,
                valueStyle = valueStyle,
            )
            StatRow(
                label = "Сетевой RTT",
                value = formatRate(stats.networkRttMs, " мс"),
                labelStyle = labelStyle,
                valueStyle = valueStyle,
            )
            StatRow(
                label = "Джиттер / Буфер",
                value = "${formatRate(stats.jitterMs, " мс")} / ${formatRate(stats.jitterBufferMs, " мс")}",
                labelStyle = labelStyle,
                valueStyle = valueStyle,
            )
            StatRow(
                label = "Потери пакетов",
                value = formatPacketLoss(stats.packetsLost, stats.packetLossPercent),
                labelStyle = labelStyle,
                valueStyle = valueStyle,
            )
            StatRow(
                label = "Пропуски / паузы >50 мс",
                value = "${stats.framesDropped ?: "—"} / ${stats.renderGaps ?: "—"}",
                labelStyle = labelStyle,
                valueStyle = valueStyle,
            )
            StatRow(
                label = "Фризы",
                value = formatFreezes(stats.freezeCount, stats.totalFreezeDurationMs),
                labelStyle = labelStyle,
                valueStyle = valueStyle,
            )

            Spacer(modifier = Modifier.height(1.dp))
            Text(
                text = "RTT отражает только сетевой обмен, не полную задержку изображения.",
                style = TextStyle(
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    color = Color(0xFF7D7D7D),
                ),
            )
        }
    }
}

@Composable
private fun StatRow(
    label: String,
    value: String,
    labelStyle: TextStyle,
    valueStyle: TextStyle,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = labelStyle,
            maxLines = 1,
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = value,
            style = valueStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatNum(value: Double?, digits: Int = 1): String =
    if (value == null || !value.isFinite()) "—" else String.format(Locale.US, "%.${digits}f", value)

private fun formatRate(value: Double?, unit: String, digits: Int = 1): String =
    if (value == null || !value.isFinite()) "—" else "${String.format(Locale.US, "%.${digits}f", value)}$unit"

private fun formatResolution(width: Int?, height: Int?): String =
    if (width != null && height != null && width > 0 && height > 0) "$width × $height" else "—"

private fun formatCodecAndType(codec: String?, type: DecoderType): String {
    val typeLabel = when (type) {
        DecoderType.HARDWARE -> "Аппаратный"
        DecoderType.SOFTWARE -> "Программный"
        DecoderType.UNKNOWN -> null
    }
    return when {
        codec != null && typeLabel != null -> "$codec · $typeLabel"
        codec != null -> codec
        typeLabel != null -> typeLabel
        else -> "—"
    }
}

private fun formatPacketLoss(lost: Long?, percent: Double?): String = when {
    lost == null && percent == null -> "—"
    lost != null && percent != null -> "$lost (${String.format(Locale.US, "%.2f", percent)}%)"
    lost != null -> lost.toString()
    else -> "${String.format(Locale.US, "%.2f", percent)}%"
}

private fun formatFreezes(count: Long?, durationMs: Double?): String = when {
    count == null && durationMs == null -> "—"
    count != null && durationMs != null -> "$count (${String.format(Locale.US, "%.0f", durationMs)} мс)"
    count != null -> count.toString()
    else -> "${String.format(Locale.US, "%.0f", durationMs)} мс"
}
