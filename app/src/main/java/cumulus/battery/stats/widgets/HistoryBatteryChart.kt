package cumulus.battery.stats.widgets

import android.graphics.Paint
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.Alignment
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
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
    val sameDay = historyLabel(chart.start, "MMdd") == historyLabel(chart.end, "MMdd")
    val tickPattern = if (chart.end - chart.start < 120) "HH:mm:ss" else if (sameDay) "HH:mm" else "M/d HH:mm"
    val ticks = historyTickTimes(chart.start, chart.end)
    val wlan = cumulusColor().blue
    val cellular = if (isSystemInDarkTheme()) Color(0xFF48CE79) else Color(0xFF20AA55)
    fun networkColor(type: Int) = if (kind == SessionKind.CHARGING) accent else when (type) {
        1 -> wlan
        2 -> cellular
        else -> secondary
    }
    HistoryCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text(if (kind == SessionKind.CHARGING) "充电时长" else "使用时长",
                    fontSize = 12.sp, color = secondary)
                Text(DurationToText(duration), fontSize = 24.sp, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary)
            }
            if (kind == SessionKind.DISCHARGING) {
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for ((label, color) in listOf("WLAN" to wlan, "蜂窝网络" to cellular)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Spacer(Modifier.size(6.dp).background(color, CircleShape))
                            Text(label, fontSize = 11.sp, color = secondary)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.padding(top = 12.dp).fillMaxWidth().height(180.dp)
            .semantics { contentDescription = "电量曲线，纵轴0至100%" }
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
                val selected = chart.selectedRuns.map { it to path(it) }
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
                    selected.forEach { (samples, line) ->
                        val color = networkColor(samples.first().networkType)
                        if (samples.size > 1) {
                            val fill = Path().apply {
                                addPath(line)
                                lineTo(point(samples.last()).x, bottom)
                                lineTo(point(samples.first()).x, bottom)
                                close()
                            }
                            drawPath(fill, Brush.verticalGradient(
                                listOf(color.copy(alpha = 0.3f), color.copy(alpha = 0.01f)), top, bottom))
                        }
                        drawPath(line, color, style = stroke)
                        if (samples.size == 1) drawCircle(color, 3.dp.toPx(), point(samples.first()))
                    }
                    listOfNotNull(chart.selected.firstOrNull(), chart.selected.lastOrNull())
                        .distinctBy { it.timestamp }.forEach { sample ->
                            val p = point(sample)
                            drawCircle(surface, 3.3.dp.toPx(), p)
                            drawCircle(networkColor(sample.networkType), 3.3.dp.toPx(), p,
                                style = Stroke(1.8.dp.toPx()))
                        }
                    ticks.forEachIndexed { index, timestamp ->
                        paint.textAlign = when { ticks.size == 1 -> Paint.Align.CENTER; index == 0 -> Paint.Align.LEFT; index == ticks.lastIndex -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
                        drawContext.canvas.nativeCanvas.drawText(historyLabel(timestamp, tickPattern), left + (right - left) * chart.x(timestamp),
                            size.height - 5.dp.toPx(), paint)
                    }
                }
            })
    }
}
