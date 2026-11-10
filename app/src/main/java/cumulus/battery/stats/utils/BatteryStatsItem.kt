package cumulus.battery.stats.utils

data class BatteryStatsItem(
    var timestamp: Long = 0,
    var packageName: String = "",
    var batteryStatus: Int = 0,
    var batteryPercentage: Int = 0,
    var batteryPower: Int = 0,
    var batteryTemperature: Int = 0
)

