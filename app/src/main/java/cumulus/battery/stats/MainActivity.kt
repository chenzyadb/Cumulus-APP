package cumulus.battery.stats

import android.app.ActivityManager
import android.content.Intent
import android.content.res.Resources
import android.os.BatteryManager
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.view.doOnPreDraw
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import cumulus.battery.stats.objects.BatteryStatsProvider
import cumulus.battery.stats.objects.BatteryStatsRecorder
import cumulus.battery.stats.ui.theme.CumulusTheme
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.ui.theme.enableCumulusEdgeToEdge
import cumulus.battery.stats.utils.ActiveChargingSummary
import cumulus.battery.stats.utils.BatteryHistoryLoader
import cumulus.battery.stats.utils.BatteryStatsRecordAnalysis
import cumulus.battery.stats.utils.BatteryUsageReport
import cumulus.battery.stats.utils.DurationToText
import cumulus.battery.stats.utils.SessionKind
import cumulus.battery.stats.utils.batterySessionKindFor
import cumulus.battery.stats.widgets.CumulusPageScaffold
import cumulus.battery.stats.widgets.CumulusTopBarSurface
import cumulus.battery.stats.widgets.GoToButton
import cumulus.battery.stats.widgets.SingleLineChart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val STATS_POLL_INTERVAL_MS = 1_000L
private const val TRANSITION_RETRY_INTERVAL_MS = 2_000L
private const val CHARGING_ANALYSIS_REFRESH_INTERVAL_MS = 10_000L

private data class MetricSegment(val label: String, val value: String)

private data class HomeCardSpec(
    val footerLabel: String,
    val targetActivity: Class<*>,
    val segments: List<MetricSegment>?,
    val emptyHint: String?
)

private data class LiveBatterySnapshot(
    val serviceCreated: Boolean,
    val currentAdjusted: Boolean,
    val preciseCurrent: Boolean,
    val capacity: Int,
    val current: Int,
    val power: Int,
    val temperature: Int,
    val status: Int
)

class MainActivity : ComponentActivity() {
    private var statsJob: Job? = null
    private var backgroundServiceCreated by mutableStateOf(false)
    private var currentAdjusted by mutableStateOf(false)
    private var preciseCurrent by mutableStateOf(false)
    private var batteryCapacity: Int by mutableIntStateOf(0)
    private var batteryCurrent: Int by mutableIntStateOf(0)
    private var batteryPower: Int by mutableIntStateOf(0)
    private var batteryTemperature: Int by mutableIntStateOf(0)
    private var batteryStatus: Int by mutableIntStateOf(BatteryManager.BATTERY_STATUS_UNKNOWN)
    private var usageReport: BatteryUsageReport by mutableStateOf(BatteryUsageReport())
    private var activeChargingSummary: ActiveChargingSummary? by mutableStateOf(null)

    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableCumulusEdgeToEdge()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                try {
                    val activityManager = getSystemService(ActivityManager::class.java)
                    activityManager?.appTasks?.filterNotNull()?.forEach { task ->
                        task.setExcludeFromRecents(true)
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
                finish()
            }
        })

        BatteryStatsProvider.init(applicationContext)
        BatteryStatsRecorder.init(applicationContext)
        BatteryStatsRecorder.optimize()

        setContent {
            CumulusTheme {
                CumulusPageScaffold(
                    topBar = {
                        CumulusTopBarSurface {
                            Row(
                                modifier = Modifier
                                    .padding(top = 10.dp, start = 30.dp, end = 20.dp)
                                    .height(50.dp)
                                    .fillMaxWidth(),
                                horizontalArrangement = Arrangement.Start,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Image(
                                    painter = painterResource(id = R.mipmap.icon_round),
                                    contentDescription = "icon",
                                    modifier = Modifier
                                        .height(40.dp)
                                        .width(40.dp)
                                )
                                Text(
                                    modifier = Modifier
                                        .padding(start = 20.dp),
                                    text = "Cumulus",
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    val layoutDirection = LocalLayoutDirection.current
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                top = innerPadding.calculateTopPadding(),
                                start = innerPadding.calculateStartPadding(layoutDirection) + 20.dp,
                                end = innerPadding.calculateEndPadding(layoutDirection) + 20.dp
                            )
                            .consumeWindowInsets(innerPadding)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.Top,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Spacer(modifier = Modifier.height(20.dp))
                        BatteryStatsBar()
                        BackgroundServiceHint()
                        AdjustCurrentHint()
                        BatteryBasicInfoBar()
                        HistoryButton()
                        AdditionalFunctionButton()
                        SettingsButton()
                        Spacer(modifier = Modifier.height(innerPadding.calculateBottomPadding() + 20.dp))
                    }
                }
            }
        }
        val root = window.decorView
        root.doOnPreDraw {
            root.post { BatteryHistoryLoader.get(applicationContext).warm() }
        }
    }

    override fun getResources(): Resources {
        val resources = super.getResources()
        val configContext = createConfigurationContext(resources.configuration)
        return configContext.resources.apply {
            configuration.fontScale = 1.0f
        }
    }

    override fun onStart() {
        super.onStart()
        startStatsLoop()
    }

    override fun onStop() {
        statsJob?.cancel()
        statsJob = null
        super.onStop()
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    private fun formatPower(powerMw: Int, precise: Boolean): String =
        if (precise) {
            "${powerMw} mW"
        } else {
            String.format(Locale.getDefault(), "%.2f W", powerMw.toFloat() / 1000f)
        }

    @Composable
    private fun BatteryStatsBar() {
        val statusString = hashMapOf(
            BatteryManager.BATTERY_STATUS_FULL to "已充满电",
            BatteryManager.BATTERY_STATUS_CHARGING to "充电中",
            BatteryManager.BATTERY_STATUS_DISCHARGING to "放电中",
            BatteryManager.BATTERY_STATUS_NOT_CHARGING to "未在充电",
            BatteryManager.BATTERY_STATUS_UNKNOWN to "未知状态"
        )

        Row(
            modifier = Modifier
                .height(80.dp)
                .fillMaxWidth()
                .background(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(10.dp)
                ),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                modifier = Modifier.padding(start = 20.dp),
                text = "${batteryCapacity}%",
                fontSize = 40.sp,
                fontWeight = FontWeight.Bold,
                color = cumulusColor().blue,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Column(
                modifier = Modifier
                    .padding(start = 20.dp)
                    .fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.Start
            ) {
                Text(
                    text = statusString[batteryStatus]!!,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = cumulusColor().blue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                val batteryPowerText = formatPower(batteryPower, preciseCurrent)

                val batteryCurrentText = if (preciseCurrent) {
                    batteryCurrent.toString() + " mA"
                } else {
                    String.format(Locale.getDefault(), "%.2f A", batteryCurrent.toFloat() / 1000f)
                }

                Text(
                    text = "${batteryPowerText} (${batteryCurrentText}) ${batteryTemperature} °C",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    @Composable
    private fun BackgroundServiceHint() {
        AnimatedVisibility(visible = !backgroundServiceCreated) {
            TextButton(
                onClick = {
                    Toast.makeText(
                        applicationContext,
                        "打开Cumulus无障碍以启用后台服务",
                        Toast.LENGTH_LONG
                    ).show()
                    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    startActivity(intent)
                },
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier
                    .padding(top = 10.dp)
                    .height(50.dp)
                    .fillMaxWidth()
                    .background(
                        color = Color.Red.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(10.dp)
                    ),
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 20.dp, end = 20.dp),
                    horizontalArrangement = Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.warning),
                        contentDescription = null,
                        modifier = Modifier
                            .height(24.dp)
                            .width(24.dp)
                    )
                    Text(
                        modifier = Modifier.padding(start = 5.dp),
                        text = "后台服务未运行, 点击此处启用",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }

    @Composable
    private fun AdjustCurrentHint() {
        AnimatedVisibility(visible = !currentAdjusted) {
            TextButton(
                onClick = {
                    val intent =
                        Intent(applicationContext, CurrentAdjustActivity::class.java)
                    startActivity(intent)
                },
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier
                    .padding(top = 10.dp)
                    .height(50.dp)
                    .fillMaxWidth()
                    .background(
                        color = Color.Red.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(10.dp)
                    ),
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 20.dp, end = 20.dp),
                    horizontalArrangement = Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.warning),
                        contentDescription = null,
                        modifier = Modifier
                            .height(24.dp)
                            .width(24.dp)
                    )
                    Text(
                        modifier = Modifier.padding(start = 5.dp),
                        text = "请确保电流值显示正确, 点击此处调整",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }

    @Composable
    private fun BatteryBasicInfoBar() {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.Top,
                horizontalAlignment = Alignment.Start
            ) {
                SingleLineChart(
                    dataPointList = usageReport.percentageDataPoints,
                    modifier = Modifier
                        .padding(start = 20.dp, end = 20.dp, top = 20.dp)
                        .height(120.dp)
                        .fillMaxWidth(),
                    lineColor = cumulusColor().blue,
                    yAxisMaxValue = 100
                )
                HomeCardSummary(
                    kind = batterySessionKindFor(batteryStatus),
                    usageReport = usageReport,
                    activeCharging = activeChargingSummary,
                    preciseCurrent = preciseCurrent,
                    livePowerProvider = { batteryPower }
                )
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun HomeCardSummary(
        kind: SessionKind,
        usageReport: BatteryUsageReport,
        activeCharging: ActiveChargingSummary?,
        preciseCurrent: Boolean,
        livePowerProvider: () -> Int
    ) {
        val spec = when (kind) {
            SessionKind.CHARGING -> HomeCardSpec(
                footerLabel = "充电分析",
                targetActivity = ChargingProcessActivity::class.java,
                segments = activeCharging?.let { summary ->
                    val effectivePower = if (summary.averagePower > 0) {
                        summary.averagePower
                    } else {
                        livePowerProvider().coerceAtLeast(0)
                    }
                    listOf(
                        MetricSegment("已充入", "${summary.chargedPercentage}%"),
                        MetricSegment("充电时长", DurationToText(summary.duration)),
                        MetricSegment("平均功率", formatPower(effectivePower, preciseCurrent))
                    )
                },
                emptyHint = "正在统计本次充电数据"
            )
            SessionKind.DISCHARGING -> HomeCardSpec(
                footerLabel = "耗电分析",
                targetActivity = PowerConsumptionAnalysisActivity::class.java,
                segments = listOf(
                    MetricSegment("已使用", "${usageReport.usedPercentage}%"),
                    MetricSegment("屏幕使用", DurationToText(usageReport.screenOnDuration)),
                    MetricSegment("预计可用", DurationToText(usageReport.remainingUsageTime))
                ),
                emptyHint = null
            )
        }
        FlowRow(
            modifier = Modifier
                .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 10.dp)
                .fillMaxWidth()
        ) {
            val segments = spec.segments
            if (segments == null) {
                Text(
                    text = spec.emptyHint.orEmpty(),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.secondary
                )
            } else {
                val blue = cumulusColor().blue
                segments.forEachIndexed { index, segment ->
                    Text(
                        text = buildAnnotatedString {
                            append(segment.label)
                            withStyle(SpanStyle(color = blue, fontWeight = FontWeight.Medium)) {
                                append(segment.value)
                            }
                            if (index < segments.lastIndex) {
                                append("，")
                            }
                        },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Normal,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 20.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.tertiary
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clip(RoundedCornerShape(bottomStart = 10.dp, bottomEnd = 10.dp))
                .clickable {
                    startActivity(Intent(applicationContext, spec.targetActivity))
                }
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = spec.footerLabel,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Image(
                painter = painterResource(id = R.drawable.arrow_forward),
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
        }
    }

    @Composable
    private fun HistoryButton() {
        GoToButton(
            modifier = Modifier.padding(top = 10.dp).height(50.dp).fillMaxWidth(),
            icon = AppCompatResources.getDrawable(applicationContext, R.drawable.analysis),
            text = "历史记录"
        ) {
            startActivity(Intent(applicationContext, HistoryActivity::class.java))
        }
    }

    @Composable
    private fun AdditionalFunctionButton() {
        GoToButton(
            modifier = Modifier
                .padding(top = 5.dp)
                .height(50.dp)
                .fillMaxWidth(),
            icon = AppCompatResources.getDrawable(applicationContext, R.drawable.apps),
            text = "附加功能"
        ) {
            val intent = Intent(applicationContext, AdditionalFunctionActivity::class.java)
            startActivity(intent)
        }
    }

    @Composable
    private fun SettingsButton() {
        GoToButton(
            modifier = Modifier
                .padding(top = 5.dp)
                .height(50.dp)
                .fillMaxWidth(),
            icon = AppCompatResources.getDrawable(applicationContext, R.drawable.settings),
            text = "设置"
        ) {
            val intent = Intent(applicationContext, SettingsActivity::class.java)
            startActivity(intent)
        }
    }

    private fun readLiveBatterySnapshot(): LiveBatterySnapshot {
        val current = BatteryStatsProvider.getBatteryCurrent(applicationContext)
        return LiveBatterySnapshot(
            serviceCreated = BackgroundService.isServiceCreated(),
            currentAdjusted = BatteryStatsProvider.isCurrentAdjusted(),
            preciseCurrent = BatteryStatsProvider.isPreciseCurrent(),
            capacity = BatteryStatsProvider.getBatteryCapacity(applicationContext),
            current = current,
            power = BatteryStatsProvider.getBatteryVoltage(applicationContext) * current / 1000,
            temperature = BatteryStatsProvider.getBatteryTemperature(applicationContext),
            status = BatteryStatsProvider.getBatteryStatus(applicationContext)
        )
    }

    private fun startStatsLoop() {
        statsJob?.cancel()
        statsJob = lifecycleScope.launch {
            var lastKind: SessionKind? = null
            var lastAnalysisRefreshAtMs = 0L
            var pendingTransitionRetries = 0
            while (isActive) {
                val snapshot = withContext(Dispatchers.IO) {
                    readLiveBatterySnapshot()
                }
                backgroundServiceCreated = snapshot.serviceCreated
                currentAdjusted = snapshot.currentAdjusted
                preciseCurrent = snapshot.preciseCurrent
                batteryCapacity = snapshot.capacity
                batteryCurrent = snapshot.current
                batteryPower = snapshot.power
                batteryTemperature = snapshot.temperature
                batteryStatus = snapshot.status

                val kind = batterySessionKindFor(snapshot.status)
                val nowMs = SystemClock.elapsedRealtime()
                val modeFlipped = lastKind != null && lastKind != kind
                if (modeFlipped) {
                    pendingTransitionRetries = 2
                }
                val retryDue = !modeFlipped &&
                    pendingTransitionRetries > 0 &&
                    nowMs - lastAnalysisRefreshAtMs >= TRANSITION_RETRY_INTERVAL_MS
                val periodicChargingDue = kind == SessionKind.CHARGING &&
                    nowMs - lastAnalysisRefreshAtMs >= CHARGING_ANALYSIS_REFRESH_INTERVAL_MS
                if (lastKind == null || modeFlipped || retryDue || periodicChargingDue) {
                    val (usage, activeCharging) = withContext(Dispatchers.IO) {
                        val analysis = BatteryStatsRecordAnalysis(BatteryStatsRecorder.getRecords())
                        analysis.analyzeUsage() to analysis.analyzeActiveCharging()
                    }
                    usageReport = usage
                    activeChargingSummary = activeCharging
                    lastAnalysisRefreshAtMs = SystemClock.elapsedRealtime()
                    if (kind == SessionKind.CHARGING && activeCharging != null) {
                        pendingTransitionRetries = 0
                    } else if (retryDue) {
                        pendingTransitionRetries--
                    }
                }
                lastKind = kind
                delay(STATS_POLL_INTERVAL_MS)
            }
        }
    }
}
