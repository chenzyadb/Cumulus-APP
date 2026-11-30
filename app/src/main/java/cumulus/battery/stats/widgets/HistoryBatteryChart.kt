package cumulus.battery.stats.widgets

import android.graphics.Paint
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.Alignment
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.utils.*

private val ChartLeftPadding = 5.dp
private val ChartRightPadding = 36.dp

@Composable
internal fun HistoryBatteryChart(
    chart: HistoryChart?,
    kind: SessionKind,
    duration: Long,
    loading: Boolean,
    onRetry: (() -> Unit)?
) {
    val dark = isSystemInDarkTheme()
    val secondary = MaterialTheme.colorScheme.secondary
    val surface = MaterialTheme.colorScheme.surface
    val wlan = cumulusColor().blue
    val cellular = if (dark) Color(0xFF48CE79) else Color(0xFF20AA55)
    val offline = if (dark) Color(0xFFA7A7A7) else Color(0xFF737373)
    fun networkColor(type: HistoryNetwork) = if (kind == SessionKind.CHARGING) cellular else when (type) {
        HistoryNetwork.WLAN -> wlan
        HistoryNetwork.CELLULAR -> cellular
        HistoryNetwork.OFFLINE -> offline
    }
    HistoryCard {
        Column(verticalArrangement = Arrangement.spacedBy((-3).dp)) {
            Text(if (kind == SessionKind.CHARGING) "充电时长" else "使用时长",
                fontSize = 12.sp, color = secondary)
            Text(DurationToText(duration), fontSize = 24.sp, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val plotWidthDp = (maxWidth - ChartLeftPadding - ChartRightPadding).value.coerceAtLeast(0f)
            val visual = remember(chart, plotWidthDp) {
                chart?.layout(plotWidthDp)
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val plot = Modifier.padding(top = 12.dp).fillMaxWidth().height(180.dp)
                if (chart == null || visual == null) {
                    Box(plot, contentAlignment = Alignment.Center) {
                        if (onRetry != null) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("图表读取失败", fontSize = 14.sp, color = secondary)
                                TextButton(onClick = onRetry) { Text("重试", color = wlan) }
                            }
                        } else if (loading) {
                            Text("正在读取图表…", fontSize = 14.sp, color = secondary)
                        }
                    }
                } else {
                    fun label(position: Long, pattern: String) =
                        historyLabel(chart.wallTimeAt(position), pattern, chart.usesUtcTime)
                    val sameDay = label(chart.start, "yyyyMMdd") == label(chart.end, "yyyyMMdd")
                    val tickPattern = when {
                        chart.durationSeconds < 120 -> "HH:mm:ss"
                        sameDay -> "HH:mm"
                        else -> "M/d HH:mm"
                    }
                    val ticks = chart.tickTimes().map { it to label(it, tickPattern) }
                    Spacer(plot
                        .semantics { contentDescription = "电量曲线，纵轴0至100%" }
                        .drawWithCache {
                            val left = ChartLeftPadding.toPx()
                            val right = size.width - ChartRightPadding.toPx()
                            val top = 8.dp.toPx()
                            val bottom = size.height - 30.dp.toPx()
                            fun point(sample: HistorySample) = Offset(left + chart.x(sample.chartTime) * (right - left),
                                bottom - sample.percentage.coerceIn(0, 100) / 100f * (bottom - top))
                            val contexts = visual.contextRuns.filter { it.size > 1 }.map { smoothChartPath(it.map(::point)) }
                            val selected = visual.selectedSegments.map { segment ->
                                val points = segment.samples.map(::point)
                                val line = smoothChartPath(points)
                                val firstX = points.first().x
                                val lastX = points.last().x
                                val fill = if (lastX > firstX) chartFillPath(line, firstX, lastX, bottom) else null
                                Triple(networkColor(segment.network), line, fill)
                            }
                            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                color = secondary.toArgb()
                                textSize = 10.sp.toPx()
                            }
                            val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                            onDrawBehind {
                                for (percentage in 0..100 step 25) {
                                    val y = bottom - percentage / 100f * (bottom - top)
                                    drawLine(secondary.copy(alpha = 0.13f), Offset(left, y), Offset(right, y),
                                        strokeWidth = 0.6.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
                                    drawContext.canvas.nativeCanvas.drawText("$percentage%", right + 6.dp.toPx(), y + 3.dp.toPx(), paint)
                                }
                                contexts.forEach { drawPath(it, secondary.copy(alpha = 0.18f), style = stroke) }
                                selected.forEach { (color, line, fill) ->
                                    if (fill != null) drawPath(fill, Brush.verticalGradient(
                                        listOf(color.copy(alpha = 0.3f), color.copy(alpha = 0.01f)), top, bottom))
                                    drawPath(line, color, style = stroke)
                                }
                                visual.isolatedPoints.forEach { marker ->
                                    val color = networkColor(marker.network)
                                    drawCircle(color.copy(alpha = 0.6f), 1.8.dp.toPx(), point(marker.sample))
                                }
                                visual.endpoints.forEach { marker ->
                                    val p = point(marker.sample)
                                    drawCircle(surface, 3.3.dp.toPx(), p)
                                    drawCircle(networkColor(marker.network), 3.3.dp.toPx(), p,
                                        style = Stroke(1.8.dp.toPx()))
                                }
                                ticks.forEachIndexed { index, (position, timestamp) ->
                                    paint.textAlign = when { ticks.size == 1 -> Paint.Align.CENTER; index == 0 -> Paint.Align.LEFT; index == ticks.lastIndex -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
                                    drawContext.canvas.nativeCanvas.drawText(timestamp, left + (right - left) * chart.x(position),
                                        size.height - 5.dp.toPx(), paint)
                                }
                            }
                        })
                }
                if (kind == SessionKind.DISCHARGING) {
                    Box(Modifier.fillMaxWidth()) {
                        HistoryChartLegend(
                            HistoryNetwork.entries, ::networkColor, secondary,
                            Modifier.alpha(0f).clearAndSetSemantics {}
                        )
                        if (visual != null) HistoryChartLegend(visual.networks, ::networkColor, secondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryChartLegend(
    networks: List<HistoryNetwork>,
    networkColor: (HistoryNetwork) -> Color,
    secondary: Color,
    modifier: Modifier = Modifier
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for (type in networks) {
            val label = when (type) {
                HistoryNetwork.WLAN -> "WLAN"
                HistoryNetwork.CELLULAR -> "蜂窝网络"
                HistoryNetwork.OFFLINE -> "离线"
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Spacer(Modifier.size(6.dp).background(networkColor(type), CircleShape))
                Text(label, fontSize = 11.sp, color = secondary)
            }
        }
    }
}
