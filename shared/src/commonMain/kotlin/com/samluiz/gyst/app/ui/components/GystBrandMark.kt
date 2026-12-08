package com.samluiz.gyst.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Horizontal brand lockup pairing the Horizon Area G emblem with the tracked editorial GYST wordmark.
 */
@Composable
internal fun GystBrandLockup(
    markSize: Dp = 28.dp,
    fontSize: TextUnit = 19.sp,
    letterSpacing: TextUnit = 3.sp,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GystBrandMark(size = markSize)
        Text(
            text = "GYST",
            style =
                MaterialTheme.typography.titleMedium.copy(
                    fontSize = fontSize,
                    letterSpacing = letterSpacing,
                    fontWeight = FontWeight.Bold,
                ),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * Vector Horizon Area G brand emblem rendered natively across Android, Desktop, and iOS.
 */
@Composable
internal fun GystBrandMark(
    size: Dp = 28.dp,
    showContainer: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val obsidianTop = Color(0xFF1A1A17)
    val obsidianBottom = Color(0xFF0E0E0D)
    val brassBright = Color(0xFFEBD095)
    val brassMid = Color(0xFFC8A86B)
    val brassDeep = Color(0xFF9A7B40)
    val mintStart = Color(0xFF48B878)
    val mintEnd = Color(0xFF6EE09F)
    val shape = RoundedCornerShape(size * 0.24f)

    val containerModifier =
        if (showContainer) {
            modifier
                .size(size)
                .clip(shape)
                .background(Brush.linearGradient(listOf(obsidianTop, obsidianBottom)))
                .border(1.dp, brassBright.copy(alpha = 0.18f), shape)
        } else {
            modifier.size(size)
        }

    Box(modifier = containerModifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val s = this.size.minDimension / 512f

            fun x(v: Float) = v * s

            fun y(v: Float) = v * s

            // Soft horizon area fill beneath the rising curve inside the G
            val areaPath =
                Path().apply {
                    moveTo(x(186f), y(320f))
                    cubicTo(x(228f), y(308f), x(260f), y(274f), x(294f), y(246f))
                    cubicTo(x(322f), y(223f), x(352f), y(216f), x(388f), y(216f))
                    lineTo(x(388f), y(352f))
                    cubicTo(x(388f), y(370f), x(372f), y(382f), x(350f), y(382f))
                    lineTo(x(186f), y(382f))
                    close()
                }
            drawPath(
                path = areaPath,
                brush =
                    Brush.verticalGradient(
                        colors = listOf(Color(0x4D5CCB8B), Color(0x005CCB8B)),
                        startY = y(215f),
                        endY = y(382f),
                    ),
            )

            // Architectural brushed-brass G frame
            val gPath =
                Path().apply {
                    moveTo(x(358f), y(128f))
                    lineTo(x(198f), y(128f))
                    cubicTo(x(149f), y(128f), x(122f), y(156f), x(122f), y(205f))
                    lineTo(x(122f), y(307f))
                    cubicTo(x(122f), y(356f), x(149f), y(384f), x(198f), y(384f))
                    lineTo(x(316f), y(384f))
                    cubicTo(x(362f), y(384f), x(388f), y(358f), x(388f), y(312f))
                    lineTo(x(388f), y(228f))
                }
            drawPath(
                path = gPath,
                brush = Brush.linearGradient(listOf(brassBright, brassMid, brassDeep)),
                style = Stroke(width = 36f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )

            // Rising sage-mint horizon curve forming the inner spur
            val curvePath =
                Path().apply {
                    moveTo(x(192f), y(316f))
                    cubicTo(x(234f), y(302f), x(262f), y(271f), x(294f), y(244f))
                    cubicTo(x(322f), y(221f), x(352f), y(215f), x(388f), y(215f))
                }
            drawPath(
                path = curvePath,
                brush = Brush.linearGradient(listOf(mintStart, mintEnd)),
                style = Stroke(width = 28f * s, cap = StrokeCap.Round),
            )

            // Mint apex beacon dot + soft halo
            val apex = Offset(x(388f), y(215f))
            drawCircle(color = Color(0x2B5CCB8B), radius = 34f * s, center = apex)
            drawCircle(color = Color(0xFF64D695), radius = 21f * s, center = apex)
        }
    }
}
