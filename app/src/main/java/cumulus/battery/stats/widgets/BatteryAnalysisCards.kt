package cumulus.battery.stats.widgets

import android.annotation.SuppressLint
import android.content.Context
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cumulus.battery.stats.objects.BatteryStatsProvider
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.utils.BatteryHealthReport
import cumulus.battery.stats.utils.BatteryStatsReport
import cumulus.battery.stats.utils.DurationToText
import cumulus.battery.stats.utils.PowerConsumptionReport
import java.util.Locale

internal data class CurrentDeviceInfo(val capacityMah: Int, val health: String, val technology: String, val cycles: Int)

internal fun currentDeviceInfo(context: Context): CurrentDeviceInfo {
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
internal fun BatteryHealthBar(batteryHealth: BatteryHealthReport, device: CurrentDeviceInfo, asOf: String? = null) {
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
internal fun ChargingBasicInfoBar(chargingStats: BatteryStatsReport) {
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
internal fun ChargingPowerTemperatureChart(chargingStats: BatteryStatsReport) {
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
internal fun PowerConsumptionBasicInfoBar(report: PowerConsumptionReport) {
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
