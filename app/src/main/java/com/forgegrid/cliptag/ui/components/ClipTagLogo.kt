package com.forgegrid.cliptag.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.forgegrid.cliptag.ui.theme.ClipTagAmber
import com.forgegrid.cliptag.ui.theme.ClipTagIndigo

/**
 * Exact Compose Canvas rendering of the ClipTag app icon (rounded indigo squircle,
 * tilted white tag with hole punch, and rounded amber play triangle).
 */
@Composable
fun ClipTagLogoBadge(
    modifier: Modifier = Modifier,
    size: Dp = 88.dp,
    cornerRadiusFraction: Float = 0.24f
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val s = minOf(w, h) / 108f

        // Indigo rounded squircle background
        drawRoundRect(
            color = ClipTagIndigo,
            size = this.size,
            cornerRadius = CornerRadius(this.size.width * cornerRadiusFraction, this.size.height * cornerRadiusFraction)
        )

        // Tilted white rounded tag with circular hole punch (evenOdd fill)
        val tagPath = Path().apply {
            fillType = PathFillType.EvenOdd
            moveTo(26.5f * s, 21f * s)
            lineTo(52.5f * s, 21f * s)
            quadraticTo(56.5f * s, 21f * s, 59.5f * s, 24f * s)
            lineTo(86.5f * s, 51f * s)
            quadraticTo(91f * s, 55.5f * s, 86.5f * s, 60f * s)
            lineTo(63f * s, 83.5f * s)
            quadraticTo(58.5f * s, 88f * s, 54f * s, 83.5f * s)
            lineTo(24f * s, 53.5f * s)
            quadraticTo(21f * s, 50.5f * s, 21f * s, 46.5f * s)
            lineTo(21f * s, 26.5f * s)
            quadraticTo(21f * s, 21f * s, 26.5f * s, 21f * s)
            close()
        }
        drawPath(path = tagPath, color = Color.White)

        // Hole punch in #4F4CF5
        drawCircle(
            color = ClipTagIndigo,
            radius = 6.2f * s,
            center = Offset(35.8f * s, 35.8f * s)
        )

        // Rounded amber play triangle inside tag
        val playPath = Path().apply {
            moveTo(47.2f * s, 46.5f * s)
            quadraticTo(45.8f * s, 43.2f * s, 49.2f * s, 44.6f * s)
            lineTo(69.8f * s, 53.2f * s)
            quadraticTo(73.1f * s, 54.6f * s, 70.6f * s, 57.1f * s)
            lineTo(52.2f * s, 71.2f * s)
            quadraticTo(49.2f * s, 73.4f * s, 48.5f * s, 69.8f * s)
            close()
        }
        drawPath(path = playPath, color = ClipTagAmber)
    }
}
