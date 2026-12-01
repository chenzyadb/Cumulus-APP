package cumulus.battery.stats.widgets

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toBitmap
import cumulus.battery.stats.R
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.utils.BatteryStatsReport
import cumulus.battery.stats.utils.DurationToText
import cumulus.battery.stats.utils.ScreenPowerStats
import cumulus.battery.stats.utils.appUsedPercentage

internal data class AppDisplay(val name: String, val icon: ImageBitmap)

internal fun resolveAppDisplay(context: Context, packageName: String): AppDisplay {
    val info = try { context.packageManager.getApplicationInfo(packageName, 0) }
        catch (_: PackageManager.NameNotFoundException) { null }
    val name = when {
        packageName == "other" -> "其他"
        info == null -> packageName
        else -> context.packageManager.getApplicationLabel(info).toString()
    }
    val icon = try { if (info != null) context.packageManager.getApplicationIcon(info) else null }
        catch (_: Resources.NotFoundException) { null }
    val drawable = icon ?: ResourcesCompat.getDrawable(context.resources, R.mipmap.default_app_icon, context.theme)!!
    return AppDisplay(name, drawable.toBitmap(80, 80).asImageBitmap())
}

@Composable
internal fun AppDetailsBar(app: AppDisplay, batteryStatsReport: BatteryStatsReport, screenOnStats: ScreenPowerStats) {
    Column(
        modifier = Modifier
            .padding(top = 10.dp)
            .fillMaxWidth()
            .background(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(10.dp)
            ),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        var showMoreDetails by remember { mutableStateOf(false) }
        TextButton(
            onClick = { showMoreDetails = !showMoreDetails },
            shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier
                .height(60.dp)
                .fillMaxWidth()
        ) {
            AppDetailsSummary(app, batteryStatsReport, screenOnStats)
        }
        AnimatedVisibility(visible = showMoreDetails) {
            AppDetailsChart(batteryStatsReport)
        }
    }
}

@Composable
private fun AppDetailsSummary(app: AppDisplay, report: BatteryStatsReport, screen: ScreenPowerStats) {
    Row(
        modifier = Modifier
            .padding(start = 20.dp)
            .fillMaxSize(),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            bitmap = app.icon,
            contentDescription = null,
            modifier = Modifier
                .height(40.dp)
                .width(40.dp)
        )
        Column(
            modifier = Modifier
                .padding(start = 20.dp)
                .fillMaxHeight()
                .weight(1f),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = app.name,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            AppUsageDuration(report.duration)
        }
        Row(
            modifier = Modifier
                .padding(end = 20.dp, start = 8.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val usedPercentage = appUsedPercentage(report, screen)
            val usedPercentageText = when {
                usedPercentage == null -> "暂无有效数据"
                usedPercentage < 1 -> "<1%"
                else -> "${usedPercentage.toInt()}%"
            }
            Text(
                text = usedPercentageText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = cumulusColor().blue,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AppUsageDuration(duration: Long) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(20.dp),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "使用时间: ",
            fontSize = 14.sp,
            fontWeight = FontWeight.Normal,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = DurationToText(duration),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = cumulusColor().blue,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AppDetailsChart(report: BatteryStatsReport) {
    Column(
        modifier = Modifier
            .padding(start = 20.dp, top = 10.dp, end = 20.dp)
            .fillMaxWidth()
            .height(190.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        MultiLineChart(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp),
            dataPointList0 = report.powerDataPoints,
            dataPointList1 = report.temperatureDataPoints,
            line0Color = cumulusColor().blue,
            line1Color = cumulusColor().pink,
            line0Title = "功率(W)",
            line1Title = "温度(°C)"
        )
        AppDetailsMetricRow("功耗", report.maxPower.toString(), report.averagePower.toString(), "mW", 10.dp)
        AppDetailsMetricRow("温度", report.maxTemperature.toString(), report.averageTemperature.toString(), "°C", 5.dp)
    }
}

@Composable
private fun AppDetailsMetricRow(metric: String, maximum: String, average: String, unit: String, topPadding: Dp) {
    Row(
        modifier = Modifier
            .padding(top = topPadding)
            .fillMaxWidth()
            .height(20.dp),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppDetailsMetricText("最高$metric: ")
        AppDetailsMetricText(maximum, value = true)
        AppDetailsMetricText("$unit, 平均$metric: ")
        AppDetailsMetricText(average, value = true)
        AppDetailsMetricText(unit)
    }
}

@Composable
private fun AppDetailsMetricText(text: String, value: Boolean = false) {
    Text(
        text = text,
        fontSize = 14.sp,
        fontWeight = if (value) FontWeight.Medium else FontWeight.Normal,
        color = if (value) cumulusColor().blue else MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}
