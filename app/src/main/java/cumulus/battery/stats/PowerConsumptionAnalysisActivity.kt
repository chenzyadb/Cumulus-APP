package cumulus.battery.stats

import android.content.res.Resources
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import cumulus.battery.stats.objects.BatteryStatsProvider
import cumulus.battery.stats.objects.BatteryStatsRecorder
import cumulus.battery.stats.ui.theme.CumulusTheme
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.ui.theme.enableCumulusEdgeToEdge
import cumulus.battery.stats.utils.BatteryStatsRecordAnalysis
import cumulus.battery.stats.utils.PowerConsumptionReport
import cumulus.battery.stats.widgets.AppDetailsBar
import cumulus.battery.stats.widgets.CumulusBackTopBar
import cumulus.battery.stats.widgets.CumulusPageScaffold
import cumulus.battery.stats.widgets.PowerConsumptionBasicInfoBar
import cumulus.battery.stats.widgets.resolveAppDisplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PowerConsumptionAnalysisActivity : ComponentActivity() {
    private var analysisReport: PowerConsumptionReport by
        mutableStateOf(PowerConsumptionReport())
    private val screenOnStats get() = analysisReport.screenOn
    private val appStats get() = analysisReport.appStats

    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableCumulusEdgeToEdge()
        setContent {
            CumulusTheme {
                CumulusPageScaffold(
                    topBar = {
                        CumulusBackTopBar(
                            title = "耗电分析",
                            onBack = { finish() }
                        )
                    }
                ) { innerPadding ->
                    val layoutDirection = LocalLayoutDirection.current
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                top = innerPadding.calculateTopPadding() + 20.dp,
                                start = innerPadding.calculateStartPadding(layoutDirection) + 20.dp,
                                end = innerPadding.calculateEndPadding(layoutDirection) + 20.dp
                            )
                            .consumeWindowInsets(innerPadding),
                        verticalArrangement = Arrangement.Top,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        PowerConsumptionBasicInfoBar(analysisReport)
                        Text(
                            modifier = Modifier
                                .padding(start = 20.dp, top = 20.dp)
                                .fillMaxWidth(),
                            text = "应用使用详情",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = cumulusColor().purple
                        )
                        AppDetailsList(bottomInset = innerPadding.calculateBottomPadding())
                    }
                }
            }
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
        updateRecordAnalysis()
    }

    @Composable
    private fun AppDetailsList(bottomInset: Dp) {
        Column(
            modifier = Modifier
                .padding(top = 5.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Top,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val appDetails = appStats
                .filterKeys { it != "standby" }
                .entries
                .sortedByDescending {
                    it.value.averagePower.toLong() * it.value.duration
                }
            for ((pkgName, batteryStatsReport) in appDetails) {
                AppDetailsBar(remember(pkgName) { resolveAppDisplay(this@PowerConsumptionAnalysisActivity, pkgName) }, batteryStatsReport, screenOnStats)
            }
            Spacer(modifier = Modifier.height(bottomInset + 20.dp))
        }
    }

    private fun updateRecordAnalysis() {
        lifecycleScope.launch {
            analysisReport = withContext(Dispatchers.IO) {
                val records = BatteryStatsRecorder.getRecords()
                val capacity = BatteryStatsProvider.getBatteryDesignCapacity(applicationContext)
                BatteryStatsRecordAnalysis(records).analyzePowerConsumption(capacity)
            }
        }
    }

}
