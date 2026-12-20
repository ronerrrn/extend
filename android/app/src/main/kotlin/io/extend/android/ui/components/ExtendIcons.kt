package io.extend.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Faithful monochrome geometric Extend mark matching the Windows desktop app SVG:
 * a desktop monitor overlapped by a secondary handheld display.
 */
@Composable
fun ExtendLogoMark(
    tint: Color,
    cutoutFill: Color,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
) {
    Canvas(modifier = modifier.size(width = size * 1.13f, height = size)) {
        val sx = this.size.width / 35f
        val sy = this.size.height / 31f
        val stroke = Stroke(
            width = 2.15f * minOf(sx, sy),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )

        // Monitor frame
        drawRoundRect(
            color = tint,
            topLeft = Offset(2f * sx, 3f * sy),
            size = Size(23f * sx, 17f * sy),
            cornerRadius = CornerRadius(3f * sx, 3f * sy),
            style = stroke,
        )
        // Stand
        drawLine(
            color = tint,
            start = Offset(7f * sx, 25f * sy),
            end = Offset(20f * sx, 25f * sy),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(13f * sx, 20f * sy),
            end = Offset(13f * sx, 25f * sy),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
        )

        // Overlapping phone cutout fill + outline
        drawRoundRect(
            color = cutoutFill,
            topLeft = Offset(20f * sx, 10f * sy),
            size = Size(13f * sx, 18f * sy),
            cornerRadius = CornerRadius(3f * sx, 3f * sy),
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(20f * sx, 10f * sy),
            size = Size(13f * sx, 18f * sy),
            cornerRadius = CornerRadius(3f * sx, 3f * sy),
            style = stroke,
        )
        // Phone home bar
        drawLine(
            color = tint,
            start = Offset(25f * sx, 24f * sy),
            end = Offset(28f * sx, 24f * sy),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
fun QrCodeIcon(tint: Color, modifier: Modifier = Modifier, size: Dp = 20.dp) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val stroke = Stroke(width = 1.9f * u, cap = StrokeCap.Square, join = StrokeJoin.Miter)
        // Top-left square
        drawRect(tint, Offset(3f * u, 3f * u), Size(7f * u, 7f * u), style = stroke)
        // Top-right square
        drawRect(tint, Offset(14f * u, 3f * u), Size(7f * u, 7f * u), style = stroke)
        // Bottom-left square
        drawRect(tint, Offset(3f * u, 14f * u), Size(7f * u, 7f * u), style = stroke)
        // Bottom-right pattern
        drawRect(tint, Offset(14f * u, 14f * u), Size(3f * u, 3f * u))
        drawRect(tint, Offset(18.5f * u, 14f * u), Size(2.5f * u, 2.5f * u))
        drawRect(tint, Offset(14f * u, 18.5f * u), Size(2.5f * u, 2.5f * u))
        drawRect(tint, Offset(18f * u, 18f * u), Size(3f * u, 3f * u))
    }
}

@Composable
fun ManualConnectIcon(tint: Color, modifier: Modifier = Modifier, size: Dp = 20.dp) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val stroke = Stroke(width = 1.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = tint,
            topLeft = Offset(2.5f * u, 5f * u),
            size = Size(19f * u, 14f * u),
            cornerRadius = CornerRadius(2.5f * u, 2.5f * u),
            style = stroke,
        )
        // Terminal/IP prompt ">_"
        val chevron = Path().apply {
            moveTo(6.5f * u, 9.5f * u)
            lineTo(9.5f * u, 12f * u)
            lineTo(6.5f * u, 14.5f * u)
        }
        drawPath(chevron, tint, style = stroke)
        drawLine(tint, Offset(11.5f * u, 14.5f * u), Offset(16.5f * u, 14.5f * u), stroke.width, StrokeCap.Round)
    }
}

@Composable
fun SettingsIcon(tint: Color, modifier: Modifier = Modifier, size: Dp = 20.dp) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val sw = 1.8f * u
        // Minimal 3-slider icon (crisper than jagged gears)
        drawLine(tint, Offset(3f * u, 6f * u), Offset(21f * u, 6f * u), sw, StrokeCap.Round)
        drawCircle(tint, radius = 2.4f * u, center = Offset(9f * u, 6f * u))

        drawLine(tint, Offset(3f * u, 12f * u), Offset(21f * u, 12f * u), sw, StrokeCap.Round)
        drawCircle(tint, radius = 2.4f * u, center = Offset(15.5f * u, 12f * u))

        drawLine(tint, Offset(3f * u, 18f * u), Offset(21f * u, 18f * u), sw, StrokeCap.Round)
        drawCircle(tint, radius = 2.4f * u, center = Offset(10.5f * u, 18f * u))
    }
}

@Composable
fun BackIcon(tint: Color, modifier: Modifier = Modifier, size: Dp = 20.dp) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val stroke = Stroke(width = 1.9f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path().apply {
            moveTo(15f * u, 5.5f * u)
            lineTo(8.5f * u, 12f * u)
            lineTo(15f * u, 18.5f * u)
        }
        drawPath(path, tint, style = stroke)
    }
}

@Composable
fun DisconnectIcon(tint: Color, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val stroke = Stroke(width = 2f * u, cap = StrokeCap.Round)
        drawLine(tint, Offset(6f * u, 6f * u), Offset(18f * u, 18f * u), stroke.width, StrokeCap.Round)
        drawLine(tint, Offset(18f * u, 6f * u), Offset(6f * u, 18f * u), stroke.width, StrokeCap.Round)
    }
}

@Composable
fun RotateScreenIcon(tint: Color, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val stroke = Stroke(width = 1.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = tint,
            topLeft = Offset(3f * u, 6f * u),
            size = Size(13f * u, 15f * u),
            cornerRadius = CornerRadius(2f * u, 2f * u),
            style = stroke,
        )
        val arc = Path().apply {
            moveTo(16f * u, 3.5f * u)
            lineTo(20.5f * u, 3.5f * u)
            lineTo(20.5f * u, 8f * u)
        }
        drawPath(arc, tint, style = stroke)
        drawLine(tint, Offset(15.5f * u, 8.5f * u), Offset(20.2f * u, 3.8f * u), stroke.width, StrokeCap.Round)
    }
}

@Composable
fun ScaleModeIcon(tint: Color, isFill: Boolean, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val stroke = Stroke(width = 1.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = tint,
            topLeft = Offset(2.5f * u, 4.5f * u),
            size = Size(19f * u, 15f * u),
            cornerRadius = CornerRadius(2f * u, 2f * u),
            style = stroke,
        )
        if (isFill) {
            drawRoundRect(
                color = tint.copy(alpha = 0.28f),
                topLeft = Offset(5f * u, 7f * u),
                size = Size(14f * u, 10f * u),
                cornerRadius = CornerRadius(1f * u, 1f * u),
            )
        } else {
            drawRoundRect(
                color = tint,
                topLeft = Offset(6.5f * u, 8f * u),
                size = Size(11f * u, 8f * u),
                cornerRadius = CornerRadius(1f * u, 1f * u),
                style = stroke,
            )
        }
    }
}

@Composable
fun DiagnosticsIcon(tint: Color, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val stroke = Stroke(width = 1.9f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val pulse = Path().apply {
            moveTo(2.5f * u, 12.5f * u)
            lineTo(6.5f * u, 12.5f * u)
            lineTo(9.5f * u, 5.5f * u)
            lineTo(13.5f * u, 18.5f * u)
            lineTo(16.5f * u, 12.5f * u)
            lineTo(21.5f * u, 12.5f * u)
        }
        drawPath(pulse, tint, style = stroke)
    }
}

@Composable
fun TrashIcon(tint: Color, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    Canvas(modifier = modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val stroke = Stroke(width = 1.7f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawLine(tint, Offset(4.5f * u, 6.5f * u), Offset(19.5f * u, 6.5f * u), stroke.width, StrokeCap.Round)
        drawLine(tint, Offset(9.5f * u, 3.8f * u), Offset(14.5f * u, 3.8f * u), stroke.width, StrokeCap.Round)
        val bin = Path().apply {
            moveTo(6.5f * u, 6.5f * u)
            lineTo(7.5f * u, 19.5f * u)
            lineTo(16.5f * u, 19.5f * u)
            lineTo(17.5f * u, 6.5f * u)
        }
        drawPath(bin, tint, style = stroke)
    }
}
