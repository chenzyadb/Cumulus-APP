package cumulus.battery.stats.widgets

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.os.BatteryManager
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toBitmap
import cumulus.battery.stats.R
import cumulus.battery.stats.objects.BatteryStatsProvider
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.utils.BatteryHealthReport
import cumulus.battery.stats.utils.BatteryStatsReport
import cumulus.battery.stats.utils.DurationToText
import cumulus.battery.stats.utils.PowerConsumptionReport
import cumulus.battery.stats.utils.ScreenPowerStats
import cumulus.battery.stats.utils.appUsedPercentage
import java.util.Locale

data class AppDisplay(val name: String, val icon: ImageBitmap)

fun resolveAppDisplay(context: Context, packageName: String): AppDisplay {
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

data class CurrentDeviceInfo(val capacityMah: Int, val health: String, val technology: String, val cycles: Int)

fun currentDeviceInfo(context: Context): CurrentDeviceInfo {
    val health = when (BatteryStatsProvider.getBatteryHealth(context)) {
        BatteryManager.BATTERY_HEALTH_GOOD -> "良好"
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> "过热"
        BatteryManager.BATTERY_HEALTH_COLD -> "过冷"
        BatteryManager.BATTERY_HEALTH_DEAD -> "报废"
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "过压"
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "故障"
        else -> "未知"
    }
    return CurrentDeviceInfo(BatteryStatsProvider.getBatteryDesignCapacity(context), health,
        BatteryStatsProvider.getBatteryTechnology(context), BatteryStatsProvider.getBatteryCycleCount(context))
}

@Composable
fun BatteryHealthBar(batteryHealth: BatteryHealthReport, device: CurrentDeviceInfo, asOf: String? = null) {
    Column(Modifier.padding(top = 10.dp, bottom = 10.dp).fillMaxWidth()
        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp)).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("电池健康数据", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = cumulusColor().purple)
        if (asOf != null) Text("截至 $asOf，基于现有样本估算", fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
        if (batteryHealth.estimatingCapacity > 0 && batteryHealth.sampleSize > 0) {
            Text("基于 ${batteryHealth.sampleSize} 次充电估算", fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
            Text("总共充入 ${batteryHealth.totalChargedCapacity}mWh（${batteryHealth.totalChargedPercentage}%）",
                fontSize = 14.sp, color = cumulusColor().blue)
            val capacity = batteryHealth.estimatingCapacity / 3.85
            Text("估算容量 ${batteryHealth.estimatingCapacity}mWh（${capacity.toInt()}mAh）",
                fontSize = 14.sp, color = cumulusColor().blue)
            if (device.capacityMah > 0) Text("估算健康度 ${String.format(Locale.getDefault(), "%.2f", capacity / device.capacityMah * 100)}%",
                fontSize = 14.sp, color = cumulusColor().blue)
            else Text("缺少设计容量，无法估算健康度", fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary)
        } else Text("样本不足，暂无健康估计", fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary)
        Text("当前设备信息", fontSize = 12.sp, color = cumulusColor().purple, fontWeight = FontWeight.Bold)
        Text("标称容量：${if (device.capacityMah > 0) "${device.capacityMah}mAh" else "未知"}",
            fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
        Text("电池状态：${device.health}，技术：${device.technology}", fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
        Text("循环次数：${if (device.cycles >= 0) device.cycles.toString() else "未知"}", fontSize = 14.sp, color = cumulusColor().blue)
        Text("mAh 按 3.85V 标称电压换算，可能存在误差。", fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
    }
}

@SuppressLint("DefaultLocale")
@Composable
fun ChargingBasicInfoBar(chargingStats: BatteryStatsReport) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(120.dp)
            .background(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(10.dp)
            ),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "充电时长",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = DurationToText(chargingStats.duration),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = cumulusColor().blue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val chargingPercentage = chargingStats.percentageDifference
                Text(
                    text = when {
                        chargingPercentage < 0 -> "电量回落"
                        chargingPercentage > 0 -> "充入电量"
                        else -> "电量净变化"
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = "${kotlin.math.abs(chargingPercentage)}%",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = cumulusColor().blue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val maxPowerText =
                    String.format("%.2f", chargingStats.maxPower.toFloat() / 1000)
                Text(
                    text = "最高充入功率",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = "${maxPowerText}W",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = cumulusColor().blue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val averagePowerText =
                    String.format(
                        "%.2f",
                        chargingStats.averagePower.toFloat() / 1000
                    )
                Text(
                    text = "平均充入功率",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = "${averagePowerText}W",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = cumulusColor().blue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val chargingMaxTemperature = chargingStats.maxTemperature
                Text(
                    text = "最高温度",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = "${chargingMaxTemperature}°C",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = cumulusColor().blue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val chargingAverageTemperature = chargingStats.averageTemperature
                Text(
                    text = "平均温度",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = "${chargingAverageTemperature}°C",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = cumulusColor().blue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun ChargingPowerTemperatureChart(chargingStats: BatteryStatsReport) {
    Column(
        modifier = Modifier
            .padding(top = 10.dp)
            .fillMaxWidth()
            .height(200.dp)
            .background(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(10.dp)
            ),
        verticalArrangement = Arrangement.Top,
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            modifier = Modifier.padding(start = 20.dp, top = 10.dp),
            text = "功率/温度变化曲线",
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = cumulusColor().purple
        )
        MultiLineChart(
            modifier = Modifier
                .padding(start = 20.dp, end = 20.dp, top = 10.dp)
                .fillMaxWidth()
                .height(150.dp),
            dataPointList0 = chargingStats.powerDataPoints,
            dataPointList1 = chargingStats.temperatureDataPoints,
            line0Color = cumulusColor().blue,
            line1Color = cumulusColor().pink,
            line0Title = "充入功率(W)",
            line1Title = "温度(°C)"
        )
    }
}

@Composable
fun PowerConsumptionBasicInfoBar(report: PowerConsumptionReport) {
    val screenOnStats = report.screenOn
    val screenOffStats = report.screenOff
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(120.dp)
            .background(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(10.dp)
            ),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "亮屏耗电",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = "${screenOnStats.usedPercentage}%",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = cumulusColor().blue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "亮屏平均功耗",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = "${screenOnStats.averagePower}mW",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = cumulusColor().blue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "亮屏时长",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = DurationToText(screenOnStats.duration),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = cumulusColor().blue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "熄屏耗电",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = "${screenOffStats.usedPercentage}%",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = cumulusColor().blue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "熄屏平均功耗",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = "${screenOffStats.averagePower}mW",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = cumulusColor().blue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "熄屏时长",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.secondary
                )
                Text(
                    text = DurationToText(screenOffStats.duration),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = cumulusColor().blue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun AppDetailsBar(app: AppDisplay, batteryStatsReport: BatteryStatsReport, screenOnStats: ScreenPowerStats) {
    val appIcon = app.icon
    val appName = app.name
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
            Row(
                modifier = Modifier
                    .padding(start = 20.dp)
                    .fillMaxSize(),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    bitmap = appIcon,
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
                        text = appName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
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
                            text = DurationToText(batteryStatsReport.duration),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = cumulusColor().blue,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .padding(end = 20.dp, start = 8.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val usedPercentage = appUsedPercentage(batteryStatsReport, screenOnStats)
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
        AnimatedVisibility(visible = showMoreDetails) {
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
                    dataPointList0 = batteryStatsReport.powerDataPoints,
                    dataPointList1 = batteryStatsReport.temperatureDataPoints,
                    line0Color = cumulusColor().blue,
                    line1Color = cumulusColor().pink,
                    line0Title = "功率(W)",
                    line1Title = "温度(°C)"
                )
                Row(
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .fillMaxWidth()
                        .height(20.dp),
                    horizontalArrangement = Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "最高功耗: ",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = batteryStatsReport.maxPower.toString(),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = cumulusColor().blue,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "mW, 平均功耗: ",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = batteryStatsReport.averagePower.toString(),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = cumulusColor().blue,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "mW",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    modifier = Modifier
                        .padding(top = 5.dp)
                        .fillMaxWidth()
                        .height(20.dp),
                    horizontalArrangement = Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "最高温度: ",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = batteryStatsReport.maxTemperature.toString(),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = cumulusColor().blue,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "°C, 平均温度: ",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = batteryStatsReport.averageTemperature.toString(),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = cumulusColor().blue,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "°C",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
