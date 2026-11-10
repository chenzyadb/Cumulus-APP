package cumulus.battery.stats.widgets

import android.graphics.Paint
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.utils.*

@Composable
fun HistoryBatteryChart(chart: HistoryChart, kind: SessionKind, duration: Long) {
    val accent = if (kind == SessionKind.DISCHARGING) cumulusColor().blue
        else if (isSystemInDarkTheme()) Color(0xFF48CE79) else Color(0xFF20AA55)
    val secondary = MaterialTheme.colorScheme.secondary
    val surface = MaterialTheme.colorScheme.surface
    val sameDay = historyLabel(chart.start, "MM-dd") == historyLabel(chart.end, "MM-dd")
    val ticks = remember(chart.start, chart.end, sameDay) {
        listOf(chart.start, chart.start + (chart.end - chart.start) / 2, chart.end)
            .map { historyLabel(it, if (sameDay) "HH:mm" else "MM-dd HH:mm") }
    }
    HistoryCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text(if (kind == SessionKind.CHARGING) "充电时长" else "使用时长",
                    fontSize = 12.sp, color = secondary)
                Text(DurationToText(duration), fontSize = 24.sp, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary)
            }
            Text(if (kind == SessionKind.CHARGING) "充电" else "放电",
                Modifier.padding(top = 8.dp), fontSize = 12.sp, color = accent, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.padding(top = 12.dp).fillMaxWidth().height(180.dp)
            .semantics { contentDescription = "电量曲线，纵轴0至100%，彩色为所选记录，灰色为相邻真实采样" }
            .drawWithCache {
                val left = 5.dp.toPx()
                val right = size.width - 36.dp.toPx()
                val top = 8.dp.toPx()
                val bottom = size.height - 30.dp.toPx()
                fun point(sample: HistorySample) = Offset(left + chart.x(sample.timestamp) * (right - left),
                    bottom - sample.percentage.coerceIn(0, 100) / 100f * (bottom - top))
                fun path(samples: List<HistorySample>): Path = Path().apply {
                    samples.forEachIndexed { index, sample ->
                        val p = point(sample)
                        if (index == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
                    }
                }
                val contexts = chart.contextRuns.map { path(it) }
                val selected = path(chart.selected)
                val endpoints = listOfNotNull(chart.selected.firstOrNull(), chart.selected.lastOrNull())
                    .distinctBy { it.timestamp }.map { point(it) }
                val fill = Path().apply {
                    addPath(selected)
                    if (endpoints.size > 1) {
                        lineTo(endpoints.last().x, bottom)
                        lineTo(endpoints.first().x, bottom)
                        close()
                    }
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
                    if (endpoints.size > 1) drawPath(fill, Brush.verticalGradient(
                        listOf(accent.copy(alpha = 0.3f), accent.copy(alpha = 0.01f)), top, bottom))
                    drawPath(selected, accent, style = stroke)
                    endpoints.forEach {
                        drawCircle(surface, 3.3.dp.toPx(), it)
                        drawCircle(accent, 3.3.dp.toPx(), it, style = Stroke(1.8.dp.toPx()))
                    }
                    ticks.forEachIndexed { index, label ->
                        paint.textAlign = when (index) { 0 -> Paint.Align.LEFT; 2 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
                        drawContext.canvas.nativeCanvas.drawText(label, left + (right - left) * index / 2,
                            size.height - 5.dp.toPx(), paint)
                    }
                }
            })
        Text("首末采样跨度 · 灰色为相邻记录", fontSize = 11.sp, color = secondary)
    }
}
