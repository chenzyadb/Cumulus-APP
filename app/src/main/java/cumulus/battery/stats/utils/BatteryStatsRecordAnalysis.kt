package cumulus.battery.stats.utils

import android.os.BatteryManager
import cumulus.battery.stats.widgets.DataPointList
import cumulus.battery.stats.widgets.DataPointMutableList
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val MIN_CHARGING_SESSION_PERCENTAGE = 10
private const val MAX_RECORD_GAP_SECONDS = 120L
private const val EXPECTED_SCREEN_ON_RECORD_INTERVAL_SECONDS = 2L
private const val MAX_CONTINUOUS_SCREEN_ON_GAP_SECONDS = 5L
private const val REMAINING_TIME_LOOKBACK_SECONDS = 24L * 3600L
private const val MAX_REMAINING_TIME_SAMPLE_DROP_PERCENTAGE = 20
private const val MIN_REMAINING_TIME_SCREEN_ON_DURATION_SECONDS = 60L
private const val BATTERY_NOMINAL_VOLTAGE = 3.85
private const val SECONDS_PER_HOUR = 3600.0

internal fun batterySessionKindFor(batteryStatus: Int): SessionKind =
    when (batteryStatus) {
        BatteryManager.BATTERY_STATUS_CHARGING,
        BatteryManager.BATTERY_STATUS_FULL -> SessionKind.CHARGING
        else -> SessionKind.DISCHARGING
    }

internal fun BatteryStatsItem.isActiveChargingSample(): Boolean =
    batteryPercentage in 0..100 && batterySessionKindFor(batteryStatus) == SessionKind.CHARGING &&
        powerConnected != 0 && powerEvent != 2

data class ActiveChargingSummary(
    val chargedPercentage: Int,
    val duration: Long,
    val averagePower: Int
)

data class BatteryHealthReport(
    var sampleSize: Int = 0,
    var totalChargedPercentage: Int = 0,
    var totalChargedCapacity: Int = 0,
    var estimatingCapacity: Int = 0
)

data class BatteryStatsReport(
    var duration: Long = 0L,
    var percentageDifference: Int = 0,
    var averagePower: Int = 0,
    var maxPower: Int = 0,
    var averageTemperature: Int = 0,
    var maxTemperature: Int = 0,
    var percentageDataPoints: DataPointList = listOf(),
    var powerDataPoints: DataPointList = listOf(),
    var temperatureDataPoints: DataPointList = listOf()
)

data class BatteryUsageReport(
    val usedPercentage: Int = 0,
    val percentageDataPoints: DataPointList = listOf(),
    val screenOnDuration: Long = 0L,
    val remainingUsageTime: Long = 0L
)

data class ScreenPowerStats(
    val duration: Long = 0L,
    val usedPercentage: Int = 0,
    val averagePower: Int = 0
)

data class PowerConsumptionReport(
    val screenOn: ScreenPowerStats = ScreenPowerStats(),
    val screenOff: ScreenPowerStats = ScreenPowerStats(),
    val appStats: Map<String, BatteryStatsReport> = mapOf()
)

data class ChargingAnalysisReport(
    val chargingStats: BatteryStatsReport = BatteryStatsReport(),
    val batteryHealth: BatteryHealthReport = BatteryHealthReport()
)

private data class ScreenPowerSummary(
    val screenOn: ScreenPowerStats,
    val screenOff: ScreenPowerStats
)

class BatteryStatsRecordAnalysis private constructor(
    private val records: List<BatteryStatsItem>,
    private val dischargingRecords: List<BatteryStatsItem>,
    private val chargingRecords: List<BatteryStatsItem>,
    private val historical: Boolean,
    private val endpointRecord: BatteryStatsItem? = null,
    private val chargingEndpoint: BatteryStatsItem? = null
) {
    constructor(records: List<BatteryStatsItem>) : this(records, emptyList(), emptyList(), false)

    private val selectedDischargingRecords by lazy {
        if (historical) dischargingRecords else getLastDischargingRecords()
    }
    private val selectedChargingRecords by lazy {
        if (historical) chargingRecords else getLastChargingRecords()
    }

    companion object {
        fun forSession(session: Session, healthRecords: List<BatteryStatsItem>): BatteryStatsRecordAnalysis {
            val last = session.samples.last()
            val endpoint = session.endpoint.copy(
                packageName = last.packageName, status = last.status, power = last.power, temperature = last.temperature
            ).toRecord()
            val samples = session.samples.map(HistorySample::toRecord)
            val charging = session.ref.kind == SessionKind.CHARGING
            return BatteryStatsRecordAnalysis(
                healthRecords,
                if (charging) emptyList() else samples + endpoint,
                if (charging) samples else emptyList(),
                true,
                endpointRecord = endpoint.takeUnless { charging },
                chargingEndpoint = session.endpoint.toRecord().takeIf { charging }
            )
        }
    }

    private fun getLastChargingRecords(now: Long = GetTimeStamp()): List<BatteryStatsItem> {
        if (records.isEmpty()) {
            return listOf()
        }
        val activeTail = activeChargingTail(now)
        if (activeTail.size > 10) {
            return activeTail
        }
        var fallbackRecords: List<BatteryStatsItem> = listOf()
        var endPos = records.lastIndex
        while (endPos >= 0) {
            while (endPos >= 0 &&
                records[endPos].batteryStatus != BatteryManager.BATTERY_STATUS_CHARGING
            ) {
                endPos--
            }
            if (endPos < 0) {
                break
            }
            var beginPos = endPos
            while (beginPos >= 0 &&
                records[beginPos].batteryStatus == BatteryManager.BATTERY_STATUS_CHARGING
            ) {
                beginPos--
            }
            val chargingSession = records.subList(beginPos + 1, endPos + 1)
            if (fallbackRecords.isEmpty()) {
                fallbackRecords = chargingSession
            }
            val chargedPercentage = chargingSession.last().batteryPercentage -
                    chargingSession.first().batteryPercentage
            if (chargedPercentage >= MIN_CHARGING_SESSION_PERCENTAGE) {
                return chargingSession
            }
            endPos = beginPos
        }
        return fallbackRecords
    }

    private fun getLastDischargingRecords(): List<BatteryStatsItem> {
        val end = records.indexOfLast { it.isDischarging() }
        if (end < 0) return emptyList()
        var start = end
        while (start > 0 && records[start - 1].isDischarging()) start--
        return records.subList(start, end + 1)
    }

    private fun generateBatteryStatsReport(
        records: List<BatteryStatsItem>
    ): BatteryStatsReport? {
        val includesEndpoint = endpointRecord != null && records.lastOrNull() === endpointRecord
        if (records.size - (if (includesEndpoint) 1 else 0) > 10) {
            val statsReport = BatteryStatsReport()

            val percentageList: MutableList<Int> = mutableListOf()
            val powerList: MutableList<Int> = mutableListOf()
            val temperatureList: MutableList<Int> = mutableListOf()
            for (item in records) {
                percentageList.add(item.batteryPercentage)
                if (batterySessionKindFor(item.batteryStatus) == SessionKind.CHARGING) {
                    powerList.add(
                        when {
                            (item.batteryPower > 0) -> item.batteryPower
                            else -> 0
                        }
                    )
                } else {
                    powerList.add(
                        when {
                            (item.batteryPower < 0) -> -item.batteryPower
                            else -> 0
                        }
                    )
                }
                temperatureList.add(item.batteryTemperature)
            }

            statsReport.percentageDifference = percentageList.max() - percentageList.min()
            val measuredPower = if (includesEndpoint) powerList.dropLast(1) else powerList
            val measuredTemperature = if (includesEndpoint) temperatureList.dropLast(1) else temperatureList
            statsReport.averagePower = measuredPower.average().toInt()
            statsReport.maxPower = powerList.max()
            statsReport.averageTemperature = measuredTemperature.average().toInt()
            statsReport.maxTemperature = temperatureList.max()

            val percentageDataPoints: DataPointMutableList = mutableListOf()
            val powerDataPoints: DataPointMutableList = mutableListOf()
            val temperatureDataPoints: DataPointMutableList = mutableListOf()
            var durationMs = 0L
            for (i in 1 until records.size) {
                val intervalMs = records[i].millisSince(records[i - 1])
                if (historical && intervalMs > HISTORY_GAP_SECONDS * 1000) {
                    continue
                }
                if (intervalMs !in 0L until 5000L) continue
                durationMs += intervalMs
                val seconds = durationMs / 1000f
                percentageDataPoints.add(
                    Pair(seconds, percentageList[i].toFloat())
                )
                powerDataPoints.add(
                    Pair(seconds, powerList[i].toFloat() / 1000f)
                )
                temperatureDataPoints.add(
                    Pair(seconds, temperatureList[i].toFloat())
                )
            }
            statsReport.duration = durationMs / 1000
            statsReport.percentageDataPoints = percentageDataPoints
            statsReport.powerDataPoints = powerDataPoints
            statsReport.temperatureDataPoints = temperatureDataPoints

            return statsReport
        }
        return null
    }

    fun analyzeUsage(): BatteryUsageReport {
        val screenStats = calculateScreenPowerStats()
        return BatteryUsageReport(
            usedPercentage = screenStats.screenOn.usedPercentage + screenStats.screenOff.usedPercentage,
            percentageDataPoints = calculateUsagePercentageDataPoints(),
            screenOnDuration = screenStats.screenOn.duration,
            remainingUsageTime = calculateRemainingUsageTime()
        )
    }

    fun analyzePowerConsumption(designBatteryCapacityMah: Int): PowerConsumptionReport {
        val batteryHealth = calculateBatteryHealth()
        val batteryEnergyCapacityMwh = calculateBatteryEnergyCapacityMwh(
            batteryHealth,
            designBatteryCapacityMah
        )
        val screenStats = calculateScreenPowerStats(batteryEnergyCapacityMwh)
        return PowerConsumptionReport(
            screenOn = screenStats.screenOn,
            screenOff = screenStats.screenOff,
            appStats = calculateAppStats()
        )
    }

    private fun calculateBatteryEnergyCapacityMwh(
        batteryHealth: BatteryHealthReport,
        designBatteryCapacityMah: Int
    ): Double {
        if (batteryHealth.estimatingCapacity > 0) {
            return batteryHealth.estimatingCapacity.toDouble()
        }
        return designBatteryCapacityMah.coerceAtLeast(0) * BATTERY_NOMINAL_VOLTAGE
    }

    fun analyzeCharging(): ChargingAnalysisReport {
        return ChargingAnalysisReport(
            chargingStats = calculateChargingStats(),
            batteryHealth = calculateBatteryHealth()
        )
    }

    private fun activeChargingTail(now: Long): List<BatteryStatsItem> {
        val latest = records.lastOrNull() ?: return emptyList()
        if (!latest.isActiveChargingSample()) {
            return emptyList()
        }
        val clock = if (latest.elapsedRealtimeMs == null) legacyClock(now) else now
        if (clock - latest.timestamp !in 0L..HISTORY_GAP_SECONDS) {
            return emptyList()
        }
        var start = records.lastIndex
        while (start > 0) {
            val prev = records[start - 1]
            if (!prev.isActiveChargingSample() || prev.captureId != records[start].captureId) {
                break
            }
            val interval = records[start].millisSince(prev)
            if (interval !in 0L..(HISTORY_GAP_SECONDS * 1000)) {
                break
            }
            start--
        }
        return records.subList(start, records.size)
    }

    fun analyzeActiveCharging(now: Long = GetTimeStamp()): ActiveChargingSummary? {
        val tail = activeChargingTail(now)
        if (tail.isEmpty()) {
            return null
        }
        var powerSum = 0L
        var positivePowerCount = 0
        for (item in tail) {
            if (item.batteryPower > 0) {
                powerSum += item.batteryPower
                positivePowerCount++
            }
        }
        return ActiveChargingSummary(
            chargedPercentage = (tail.last().batteryPercentage - tail.first().batteryPercentage).coerceAtLeast(0),
            duration = tail.last().secondsSince(tail.first()).coerceAtLeast(0L),
            averagePower = if (positivePowerCount > 0) (powerSum / positivePowerCount).toInt() else 0
        )
    }

    fun calculateUsagePercentageDataPoints(): DataPointList {
        val now = GetTimeStamp()
        val cutoff = now - 24L * 3600L
        val legacyOffset = legacyClock(now) - now
        fun BatteryStatsItem.wallTime() = timestamp - if (elapsedRealtimeMs == null) legacyOffset else 0L
        val recent = records.filter { it.batteryPercentage in 0..100 && it.wallTime() > cutoff }
        val percentageDataPoints: DataPointMutableList = mutableListOf()
        var previous: BatteryStatsItem? = null
        var positionMs = 0L
        for (record in recent) {
            val last = previous
            positionMs += when {
                last == null -> (record.wallTime() - cutoff) * 1000
                record.captureId == last.captureId -> record.millisSince(last).coerceAtLeast(0)
                else -> ((record.wallTime() - last.wallTime()) * 1000).coerceAtLeast(0)
            }
            previous = record
            val x = positionMs / 1000f
            val y = record.batteryPercentage.toFloat()
            val point = percentageDataPoints.lastOrNull()
            if (point?.first == x) {
                percentageDataPoints[percentageDataPoints.lastIndex] = x to y
            } else if (point?.second != y) {
                percentageDataPoints.add(x to y)
            }
        }
        return percentageDataPoints
    }

    private fun calculateScreenOnAveragePower(): Double {
        var totalPower = 0.0
        var recordNum = 0
        for (record in selectedDischargingRecords) {
            if (record !== endpointRecord && record.packageName != "standby" && record.batteryPower < 0) {
                totalPower += -record.batteryPower.toDouble()
                recordNum++
            }
        }
        return if (recordNum > 0) totalPower / recordNum else 0.0
    }

    private fun estimateScreenOffDuration(
        currentRecord: BatteryStatsItem,
        nextRecord: BatteryStatsItem
    ): Long {
        val intervalDuration = getIntervalDuration(currentRecord, nextRecord)
        if (intervalDuration <= 0L) {
            return 0L
        }

        val currentScreenOff = currentRecord.packageName == "standby"
        val nextScreenOff = nextRecord.packageName == "standby"
        val estimatedDuration = when {
            currentScreenOff || nextScreenOff -> intervalDuration
            intervalDuration >= MAX_CONTINUOUS_SCREEN_ON_GAP_SECONDS ->
                intervalDuration - EXPECTED_SCREEN_ON_RECORD_INTERVAL_SECONDS
            else -> 0L
        }
        return estimatedDuration.coerceIn(0L, intervalDuration)
    }

    private fun getIntervalDuration(
        currentRecord: BatteryStatsItem,
        nextRecord: BatteryStatsItem
    ): Long {
        if (nextRecord.captureId != currentRecord.captureId &&
            (nextRecord.elapsedRealtimeMs != null || currentRecord.elapsedRealtimeMs != null)
        ) return 0
        return nextRecord.secondsSince(currentRecord)
    }

    private fun calculateScreenPowerStats(
        batteryEnergyCapacityMwh: Double = 0.0
    ): ScreenPowerSummary {
        var screenOnDuration = 0L
        var screenOffDuration = 0L
        var totalUsedPercentage = 0
        var screenOffUsedPercentage = 0.0
        for (i in 0 until selectedDischargingRecords.lastIndex) {
            val currentRecord = selectedDischargingRecords[i]
            val nextRecord = selectedDischargingRecords[i + 1]
            val intervalDuration = getIntervalDuration(currentRecord, nextRecord)
            if (intervalDuration <= 0L || (historical && intervalDuration > HISTORY_GAP_SECONDS)) {
                continue
            }

            val intervalScreenOffDuration = estimateScreenOffDuration(currentRecord, nextRecord)
            screenOffDuration += intervalScreenOffDuration
            screenOnDuration += intervalDuration - intervalScreenOffDuration

            val intervalUsedPercentage =
                (currentRecord.batteryPercentage - nextRecord.batteryPercentage).coerceAtLeast(0)
            totalUsedPercentage += intervalUsedPercentage
            screenOffUsedPercentage += intervalUsedPercentage.toDouble() *
                    intervalScreenOffDuration.toDouble() / intervalDuration.toDouble()
        }

        val roundedScreenOffUsedPercentage =
            screenOffUsedPercentage.roundToInt().coerceIn(0, totalUsedPercentage)
        val screenOnAveragePower = calculateScreenOnAveragePower()
        val screenOnEnergy = screenOnAveragePower * screenOnDuration
        val totalEnergy = batteryEnergyCapacityMwh.coerceAtLeast(0.0) *
                totalUsedPercentage / 100.0 * SECONDS_PER_HOUR
        val screenOffAveragePower = if (batteryEnergyCapacityMwh > 0.0 && screenOffDuration > 0L) {
            ((totalEnergy - screenOnEnergy) / screenOffDuration)
                .coerceAtLeast(0.0)
                .toInt()
        } else {
            0
        }

        return ScreenPowerSummary(
            screenOn = ScreenPowerStats(
                duration = screenOnDuration,
                usedPercentage = totalUsedPercentage - roundedScreenOffUsedPercentage,
                averagePower = screenOnAveragePower.toInt()
            ),
            screenOff = ScreenPowerStats(
                duration = screenOffDuration,
                usedPercentage = roundedScreenOffUsedPercentage,
                averagePower = screenOffAveragePower
            )
        )
    }

    private fun calculateRemainingUsageTime(): Long {
        val latestRecord = records.lastOrNull() ?: return 0L
        if (!latestRecord.isDischarging() || latestRecord.batteryPercentage <= 0) {
            return 0L
        }

        var nextRecord = latestRecord
        var screenOnDuration = 0L
        var screenOnUsedPercentage = 0.0
        for (i in records.lastIndex - 1 downTo 0) {
            val candidate = records[i]
            val intervalDuration = getIntervalDuration(candidate, nextRecord)
            if (!candidate.isDischarging() || intervalDuration <= 0) {
                break
            }

            val intervalUsedPercentage = candidate.batteryPercentage - nextRecord.batteryPercentage
            if (intervalUsedPercentage < 0) {
                break
            }

            val sampleDuration = latestRecord.secondsSince(candidate)
            val usedPercentage = candidate.batteryPercentage - latestRecord.batteryPercentage
            if (sampleDuration > REMAINING_TIME_LOOKBACK_SECONDS ||
                usedPercentage > MAX_REMAINING_TIME_SAMPLE_DROP_PERCENTAGE
            ) {
                break
            }

            val screenOffDuration = estimateScreenOffDuration(candidate, nextRecord)
            val intervalScreenOnDuration = intervalDuration - screenOffDuration
            if (intervalScreenOnDuration > 0L) {
                screenOnDuration += intervalScreenOnDuration
                screenOnUsedPercentage += intervalUsedPercentage.toDouble() *
                        intervalScreenOnDuration.toDouble() / intervalDuration.toDouble()
            }
            nextRecord = candidate
        }

        if (screenOnDuration < MIN_REMAINING_TIME_SCREEN_ON_DURATION_SECONDS ||
            screenOnUsedPercentage <= 0.0
        ) {
            return 0L
        }

        return (screenOnDuration.toDouble() * latestRecord.batteryPercentage /
                screenOnUsedPercentage)
            .roundToLong()
    }

    private fun BatteryStatsItem.isDischarging(): Boolean {
        return batteryPercentage in 0..100 &&
            (batteryStatus == BatteryManager.BATTERY_STATUS_DISCHARGING ||
                batteryStatus == BatteryManager.BATTERY_STATUS_NOT_CHARGING)
    }

    private fun calculateAppStats(): Map<String, BatteryStatsReport> {
        val appStats: MutableMap<String, BatteryStatsReport> = mutableMapOf()
        if (selectedDischargingRecords.isNotEmpty()) {
            val perappRecords: MutableMap<String, MutableList<BatteryStatsItem>> = mutableMapOf()
            for (item in selectedDischargingRecords) {
                if (!perappRecords.contains(item.packageName)) {
                    perappRecords[item.packageName] = mutableListOf()
                }
                perappRecords[item.packageName]!!.add(item)
            }
            for ((pkgName, records) in perappRecords) {
                if (pkgName != "standby") {
                    val batteryStatsReport = generateBatteryStatsReport(records)
                    if (batteryStatsReport != null) {
                        appStats[pkgName] = batteryStatsReport
                    }
                }
            }
        }
        return appStats
    }

    private fun calculateChargingStats(): BatteryStatsReport {
        val samples = selectedChargingRecords
        if (samples.size <= 10) return BatteryStatsReport()

        val first = samples.first()
        val last = chargingEndpoint ?: samples.last()
        val levels: DataPointMutableList = mutableListOf()
        val powers: DataPointMutableList = mutableListOf()
        val temperatures: DataPointMutableList = mutableListOf()
        var observedDuration = 0L
        var observedPowerDuration = 0L
        var weightedPower = 0.0

        for ((index, sample) in samples.withIndex()) {
            val power = sample.batteryPower.coerceAtLeast(0)
            val plottedTime = if (historical) observedDuration else sample.millisSince(first)
            levels.add(plottedTime / 1000f to sample.batteryPercentage.toFloat())
            powers.add(plottedTime / 1000f to power / 1000f)
            temperatures.add(plottedTime / 1000f to sample.batteryTemperature.toFloat())

            val next = samples.getOrNull(index + 1) ?: chargingEndpoint ?: continue
            val interval = next.millisSince(sample)
            if (interval !in 1..(HISTORY_GAP_SECONDS * 1000)) continue
            observedDuration += interval
            if (next !== chargingEndpoint) {
                val nextPower = next.batteryPower.coerceAtLeast(0)
                weightedPower += (power.toDouble() + nextPower) / 2 * interval
                observedPowerDuration += interval
            }
        }
        val duration = if (historical) observedDuration else last.millisSince(first)
        if (chargingEndpoint != null) levels.add(duration / 1000f to last.batteryPercentage.toFloat())
        return BatteryStatsReport(
            duration = (duration / 1000).coerceAtLeast(0),
            percentageDifference = last.batteryPercentage - first.batteryPercentage,
            averagePower = if (observedPowerDuration > 0) (weightedPower / observedPowerDuration).toInt() else 0,
            maxPower = samples.maxOf { it.batteryPower.coerceAtLeast(0) },
            averageTemperature = samples.map { it.batteryTemperature }.average().toInt(),
            maxTemperature = samples.maxOf { it.batteryTemperature },
            percentageDataPoints = levels,
            powerDataPoints = powers,
            temperatureDataPoints = temperatures
        )
    }

    private fun calculateBatteryHealth(): BatteryHealthReport {
        if (records.isNotEmpty()) {
            val samples: MutableList<List<BatteryStatsItem>> = mutableListOf()
            var pos = 0
            while (pos < records.lastIndex) {
                if (records[pos].batteryStatus == BatteryManager.BATTERY_STATUS_CHARGING &&
                    records[pos].batteryPercentage in 0..100
                ) {
                    val sample: MutableList<BatteryStatsItem> = mutableListOf()
                    for (i in pos until records.size) {
                        if (records[i].batteryStatus == BatteryManager.BATTERY_STATUS_CHARGING &&
                            records[i].batteryPercentage in 0..100 &&
                            (sample.isEmpty() || getIntervalDuration(sample.last(), records[i]) in 1L..MAX_RECORD_GAP_SECONDS)) {
                            sample.add(records[i])
                        } else {
                            break
                        }
                    }
                    samples.add(sample)
                    pos += sample.size
                } else {
                    pos++
                }
            }

            val report = BatteryHealthReport()
            for (sample in samples) {
                var maxPercentage = sample.first().batteryPercentage
                for (item in sample) {
                    if (item.batteryPercentage > maxPercentage) {
                        maxPercentage = item.batteryPercentage
                    }
                }

                val chargedPercentage = maxPercentage - sample.first().batteryPercentage
                if (sample.size > 100 && chargedPercentage > 50) {
                    report.totalChargedPercentage += chargedPercentage
                    report.sampleSize++

                    var chargedCapacity = 0.0
                    for (i in 0 until sample.size - 1) {
                        val duration = getIntervalDuration(sample[i], sample[i + 1])
                        if (duration in 1..MAX_RECORD_GAP_SECONDS) {
                            val power =
                                (sample[i].batteryPower + sample[i + 1].batteryPower).toDouble() / 2.0
                            chargedCapacity += power * duration / 3600.0
                        }
                    }
                    report.totalChargedCapacity += chargedCapacity.toInt()
                }
            }
            if (report.totalChargedPercentage > 0 && report.totalChargedCapacity > 0) {
                report.estimatingCapacity =
                    (report.totalChargedCapacity.toDouble() * 100.0 / report.totalChargedPercentage).toInt()
            }
            return report
        }
        return BatteryHealthReport()
    }
}
