package com.samluiz.gyst.app

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max

data class DailyBurnPoint(
    val day: Int,
    val actualCumulativeCents: Long?,
    val idealTargetCents: Long,
    val avgBaselineCents: Long?,
)

data class CategoryDonutSlice(
    val id: String,
    val label: String,
    val amountCents: Long,
    val driftPercent: Int? = null,
)

data class CashFlowBarPoint(
    val label: String,
    val incomeCents: Long,
    val outflowCents: Long,
    val freeBalanceCents: Long,
    val simulatedFreeBalanceCents: Long? = null,
    val isHistorical: Boolean = false,
)

data class CommitmentStepPoint(
    val label: String,
    val commitmentsCents: Long,
    val freedDeltaCents: Long = 0L,
)

/**
 * Interactive daily cumulative spending pace chart comparing actual burn against ideal linear
 * budget pace and trailing 3-month average curve.
 */
@Composable
internal fun DailyBurnPaceChart(
    points: List<DailyBurnPoint>,
    actualLabel: String,
    idealLabel: String,
    averageLabel: String,
    modifier: Modifier = Modifier,
) {
    if (points.size < 2) return
    val palette = LocalGystPalette.current
    var reveal by remember(points) { mutableStateOf(false) }
    LaunchedEffect(points) { reveal = true }
    val progress by animateFloatAsState(
        targetValue = if (reveal) 1f else 0f,
        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
        label = "burnReveal",
    )

    val maxVal =
        remember(points) {
            points.maxOf { p ->
                maxOf(p.actualCumulativeCents ?: 0L, p.idealTargetCents, p.avgBaselineCents ?: 0L)
            }.coerceAtLeast(100L)
        }
    val lastActual = points.lastOrNull { it.actualCumulativeCents != null }
    val isOverPace =
        lastActual != null &&
            lastActual.idealTargetCents > 0L &&
            (lastActual.actualCumulativeCents ?: 0L) > lastActual.idealTargetCents
    val actualStrokeColor = if (isOverPace) palette.negative else palette.accent
    val gridColor = palette.hairline
    val avgColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    val idealColor = palette.positive.copy(alpha = 0.65f)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(modifier = Modifier.fillMaxWidth().height(152.dp)) {
            val leftPad = 6.dp.toPx()
            val rightPad = 8.dp.toPx()
            val topPad = 10.dp.toPx()
            val bottomPad = 14.dp.toPx()
            val plotW = (size.width - leftPad - rightPad).coerceAtLeast(1f)
            val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
            val lastIdx = (points.size - 1).coerceAtLeast(1)

            fun xFor(idx: Int): Float = leftPad + (idx.toFloat() / lastIdx) * plotW

            fun yFor(cents: Long): Float = topPad + plotH * (1f - (cents.toFloat() / maxVal.toFloat()).coerceIn(0f, 1.05f))

            // 3 subtle horizontal gridlines
            for (step in 0..2) {
                val y = topPad + plotH * (step / 2f)
                drawLine(gridColor, Offset(leftPad, y), Offset(leftPad + plotW, y), strokeWidth = 1.dp.toPx())
            }

            // Ideal linear pace (dashed)
            val idealPath = Path()
            points.forEachIndexed { idx, p ->
                val x = xFor(idx)
                val y = yFor(p.idealTargetCents)
                if (idx == 0) idealPath.moveTo(x, y) else idealPath.lineTo(x, y)
            }
            drawPath(
                path = idealPath,
                color = idealColor,
                style =
                    Stroke(
                        width = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                    ),
            )

            // 3-month average curve (dotted)
            val avgPoints = points.mapIndexedNotNull { idx, p -> p.avgBaselineCents?.let { idx to it } }
            if (avgPoints.size >= 2) {
                val avgPath = Path()
                avgPoints.forEachIndexed { i, (idx, cents) ->
                    val x = xFor(idx)
                    val y = yFor(cents)
                    if (i == 0) avgPath.moveTo(x, y) else avgPath.lineTo(x, y)
                }
                drawPath(
                    path = avgPath,
                    color = avgColor,
                    style =
                        Stroke(
                            width = 1.4.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f)),
                        ),
                )
            }

            // Actual cumulative burn (animated sweep + gradient fill)
            val actualPoints = points.mapIndexedNotNull { idx, p -> p.actualCumulativeCents?.let { idx to it } }
            if (actualPoints.isNotEmpty()) {
                val visibleCount = max(1, (actualPoints.size * progress).toInt())
                val slice = actualPoints.take(visibleCount)
                val linePath = Path()
                val fillPath = Path()
                slice.forEachIndexed { i, (idx, cents) ->
                    val x = xFor(idx)
                    val y = yFor(cents)
                    if (i == 0) {
                        linePath.moveTo(x, y)
                        fillPath.moveTo(x, topPad + plotH)
                        fillPath.lineTo(x, y)
                    } else {
                        linePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                }
                val lastPt = slice.last()
                fillPath.lineTo(xFor(lastPt.first), topPad + plotH)
                fillPath.close()

                drawPath(
                    path = fillPath,
                    brush =
                        Brush.verticalGradient(
                            colors = listOf(actualStrokeColor.copy(alpha = 0.24f), Color.Transparent),
                            startY = topPad,
                            endY = topPad + plotH,
                        ),
                )
                drawPath(
                    path = linePath,
                    color = actualStrokeColor,
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawCircle(
                    color = actualStrokeColor,
                    radius = 4.dp.toPx(),
                    center = Offset(xFor(lastPt.first), yFor(lastPt.second)),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChartLegendDot(color = actualStrokeColor, label = actualLabel)
            ChartLegendDot(color = idealColor, label = idealLabel)
            if (points.any { it.avgBaselineCents != null }) {
                ChartLegendDot(color = avgColor, label = averageLabel)
            }
        }
    }
}

/**
 * Interactive Category Ring / Donut Chart with tap-to-inspect slice highlighting and 3-month drift badges.
 */
@Composable
internal fun CategoryDonutChart(
    slices: List<CategoryDonutSlice>,
    totalLabel: String,
    selectedCategoryId: String?,
    onSelectCategory: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val nonZero = remember(slices) { slices.filter { it.amountCents > 0L } }
    if (nonZero.isEmpty()) return
    val palette = LocalGystPalette.current
    val totalCents = remember(nonZero) { nonZero.sumOf { it.amountCents }.coerceAtLeast(1L) }
    var reveal by remember(nonZero) { mutableStateOf(false) }
    LaunchedEffect(nonZero) { reveal = true }
    val sweepScale by animateFloatAsState(
        targetValue = if (reveal) 1f else 0f,
        animationSpec = tween(durationMillis = 620, easing = FastOutSlowInEasing),
        label = "donutReveal",
    )

    val displaySlices = remember(nonZero) { nonZero.take(6) }
    val selected = displaySlices.firstOrNull { it.id == selectedCategoryId }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .size(138.dp)
                    .pointerInput(displaySlices, totalCents, selectedCategoryId) {
                        detectTapGestures { offset ->
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            val dist = hypot(offset.x - cx, offset.y - cy)
                            if (dist < size.width * 0.22f) {
                                onSelectCategory(null)
                                return@detectTapGestures
                            }
                            var angleDeg = ((atan2(offset.y - cy, offset.x - cx) * 180.0 / PI) + 90.0) % 360.0
                            if (angleDeg < 0) angleDeg += 360.0
                            var cursor = 0.0
                            for (slice in displaySlices) {
                                val sweep = (slice.amountCents.toDouble() / totalCents.toDouble()) * 360.0
                                if (angleDeg in cursor..(cursor + sweep)) {
                                    onSelectCategory(if (selectedCategoryId == slice.id) null else slice.id)
                                    return@detectTapGestures
                                }
                                cursor += sweep
                            }
                        }
                    },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(134.dp)) {
                val strokeWidth = 18.dp.toPx()
                val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                val topLeft = Offset(strokeWidth / 2f, strokeWidth / 2f)
                var startAngle = -90f
                val gapDeg = if (displaySlices.size > 1) 2.2f else 0f

                displaySlices.forEachIndexed { idx, slice ->
                    val rawSweep = (slice.amountCents.toFloat() / totalCents.toFloat()) * 360f * sweepScale
                    val sweep = (rawSweep - gapDeg).coerceAtLeast(1f)
                    val baseColor = palette.chartSeries[idx % palette.chartSeries.size]
                    val isDimmed = selectedCategoryId != null && selectedCategoryId != slice.id
                    val stroke = if (selectedCategoryId == slice.id) strokeWidth + 3.dp.toPx() else strokeWidth
                    drawArc(
                        color = if (isDimmed) baseColor.copy(alpha = 0.28f) else baseColor,
                        startAngle = startAngle,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Butt),
                    )
                    startAngle += rawSweep
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = selected?.label ?: totalLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatBrl(selected?.amountCents ?: totalCents),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                selected?.let { sel ->
                    val pct = ((sel.amountCents * 100L) / totalCents).toInt()
                    Text(
                        text = "$pct%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            displaySlices.forEachIndexed { idx, slice ->
                val color = palette.chartSeries[idx % palette.chartSeries.size]
                val pct = ((slice.amountCents * 100L) / totalCents).toInt()
                val isSelected = selectedCategoryId == slice.id
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isSelected) color.copy(alpha = 0.12f) else Color.Transparent)
                            .clickable { onSelectCategory(if (isSelected) null else slice.id) }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
                        Text(
                            text = slice.label,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        slice.driftPercent?.let { drift ->
                            if (drift >= 15 || drift <= -15) {
                                val driftColor = if (drift > 0) palette.negative else palette.positive
                                val sign = if (drift > 0) "+" else ""
                                Text(
                                    text = "$sign$drift%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = driftColor,
                                )
                            }
                        }
                        Text(
                            text = "$pct%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Grouped bar + free-cash line timeline chart for historical + 12M projected cash flow,
 * with a live dashed What-If simulation overlay and tap-to-inspect month readout.
 */
@Composable
internal fun CashFlowTimelineChart(
    points: List<CashFlowBarPoint>,
    incomeLabel: String,
    outflowLabel: String,
    freeLabel: String,
    simulatedLabel: String,
    modifier: Modifier = Modifier,
) {
    if (points.isEmpty()) return
    val palette = LocalGystPalette.current
    var selectedIdx by remember(points) { mutableStateOf(points.indexOfFirst { !it.isHistorical }.coerceAtLeast(0)) }
    val clampedIdx = selectedIdx.coerceIn(0, points.lastIndex)
    val selected = points[clampedIdx]
    var reveal by remember(points) { mutableStateOf(false) }
    LaunchedEffect(points) { reveal = true }
    val progress by animateFloatAsState(
        targetValue = if (reveal) 1f else 0f,
        animationSpec = tween(durationMillis = 600, easing = FastOutSlowInEasing),
        label = "cashflowReveal",
    )

    val maxBar =
        remember(points) {
            points.maxOf { p ->
                maxOf(
                    p.incomeCents,
                    p.outflowCents,
                    p.freeBalanceCents.coerceAtLeast(0L),
                    p.simulatedFreeBalanceCents?.coerceAtLeast(0L) ?: 0L,
                )
            }.coerceAtLeast(100L)
        }
    val hasSimulation = points.any { it.simulatedFreeBalanceCents != null }
    val surfaceHighlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Active month readout strip
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.surfaceSubtle)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = selected.label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatBrl(selected.incomeCents),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.chartIncome,
                )
                Text(
                    text = formatBrl(selected.outflowCents),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.chartExpense,
                )
                val activeFree = selected.simulatedFreeBalanceCents ?: selected.freeBalanceCents
                Text(
                    text = formatBrl(activeFree),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (activeFree >= 0L) palette.positive else palette.negative,
                )
            }
        }

        Canvas(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(156.dp)
                    .pointerInput(points) {
                        detectTapGestures { offset ->
                            val slotWidth = size.width / points.size.toFloat()
                            val idx = (offset.x / slotWidth).toInt().coerceIn(0, points.lastIndex)
                            selectedIdx = idx
                        }
                    },
        ) {
            val topPad = 10.dp.toPx()
            val bottomPad = 12.dp.toPx()
            val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
            val slotW = size.width / points.size.toFloat()
            val barW = (slotW * 0.28f).coerceIn(4.dp.toPx(), 14.dp.toPx())
            val gap = 2.dp.toPx()

            fun yFor(cents: Long): Float {
                val ratio = (cents.coerceAtLeast(0L).toFloat() / maxBar.toFloat()).coerceIn(0f, 1f)
                return topPad + plotH * (1f - ratio)
            }

            // Selected column tint
            drawRoundRect(
                color = surfaceHighlight,
                topLeft = Offset(clampedIdx * slotW + 2.dp.toPx(), topPad),
                size = Size(slotW - 4.dp.toPx(), plotH),
                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
            )

            // Horizontal baseline & mid gridline
            drawLine(palette.hairline, Offset(0f, topPad + plotH), Offset(size.width, topPad + plotH), strokeWidth = 1.dp.toPx())
            drawLine(
                palette.hairline,
                Offset(0f, topPad + plotH * 0.5f),
                Offset(size.width, topPad + plotH * 0.5f),
                strokeWidth = 1.dp.toPx(),
            )

            val freePath = Path()
            val simPath = Path()
            var simStarted = false

            points.forEachIndexed { idx, p ->
                val centerX = idx * slotW + slotW / 2f
                val alphaFactor = if (p.isHistorical) 0.55f else 0.92f
                val incH = ((p.incomeCents.toFloat() / maxBar.toFloat()).coerceIn(0f, 1f)) * plotH * progress
                val outH = ((p.outflowCents.toFloat() / maxBar.toFloat()).coerceIn(0f, 1f)) * plotH * progress

                drawRoundRect(
                    color = palette.chartIncome.copy(alpha = alphaFactor),
                    topLeft = Offset(centerX - barW - gap / 2f, topPad + plotH - incH),
                    size = Size(barW, incH),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                )
                drawRoundRect(
                    color = palette.chartExpense.copy(alpha = alphaFactor),
                    topLeft = Offset(centerX + gap / 2f, topPad + plotH - outH),
                    size = Size(barW, outH),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                )

                val freeY = yFor(p.freeBalanceCents)
                if (idx == 0) freePath.moveTo(centerX, freeY) else freePath.lineTo(centerX, freeY)

                p.simulatedFreeBalanceCents?.let { simCents ->
                    val simY = yFor(simCents)
                    if (!simStarted) {
                        simPath.moveTo(centerX, simY)
                        simStarted = true
                    } else {
                        simPath.lineTo(centerX, simY)
                    }
                }
            }

            drawPath(
                path = freePath,
                color = palette.chartFreeLine,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            if (hasSimulation && simStarted) {
                drawPath(
                    path = simPath,
                    color = palette.warning,
                    style =
                        Stroke(
                            width = 2.2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f)),
                            cap = StrokeCap.Round,
                        ),
                )
            }
        }

        // Compact month tick labels
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val step = if (points.size > 8) 2 else 1
            points.forEachIndexed { idx, p ->
                if (idx % step == 0 || idx == points.lastIndex) {
                    Text(
                        text = p.label.take(3),
                        style = MaterialTheme.typography.labelSmall,
                        color =
                            if (idx == clampedIdx) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ChartLegendDot(palette.chartIncome, incomeLabel)
            ChartLegendDot(palette.chartExpense, outflowLabel)
            ChartLegendDot(palette.chartFreeLine, freeLabel)
            if (hasSimulation) {
                ChartLegendDot(palette.warning, simulatedLabel)
            }
        }
    }
}

/**
 * Stepped bar chart visualizing when fixed commitments drop as installments end.
 */
@Composable
internal fun CommitmentStepDownChart(
    points: List<CommitmentStepPoint>,
    modifier: Modifier = Modifier,
) {
    if (points.isEmpty()) return
    val palette = LocalGystPalette.current
    val neutralBarColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)
    val maxVal = remember(points) { points.maxOf { it.commitmentsCents }.coerceAtLeast(100L) }
    var reveal by remember(points) { mutableStateOf(false) }
    LaunchedEffect(points) { reveal = true }
    val progress by animateFloatAsState(
        targetValue = if (reveal) 1f else 0f,
        animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing),
        label = "stepDownReveal",
    )

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(modifier = Modifier.fillMaxWidth().height(92.dp)) {
            val topPad = 8.dp.toPx()
            val bottomPad = 6.dp.toPx()
            val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
            val slotW = size.width / points.size.toFloat()
            val barW = (slotW * 0.56f).coerceIn(8.dp.toPx(), 26.dp.toPx())

            drawLine(palette.hairline, Offset(0f, topPad + plotH), Offset(size.width, topPad + plotH), strokeWidth = 1.dp.toPx())

            points.forEachIndexed { idx, point ->
                val centerX = idx * slotW + slotW / 2f
                val h = ((point.commitmentsCents.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)) * plotH * progress
                val color = if (point.freedDeltaCents > 0L) palette.positive else neutralBarColor
                drawRoundRect(
                    color = color,
                    topLeft = Offset(centerX - barW / 2f, topPad + plotH - h),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            points.forEach { p ->
                Text(
                    text = p.label.take(3),
                    style = MaterialTheme.typography.labelSmall,
                    color =
                        if (p.freedDeltaCents > 0L) {
                            palette.positive
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
            }
        }
    }
}

@Composable
private fun ChartLegendDot(
    color: Color,
    label: String,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
