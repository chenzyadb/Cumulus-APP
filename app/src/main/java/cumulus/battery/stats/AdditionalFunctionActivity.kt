package cumulus.battery.stats

import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.appcompat.content.res.AppCompatResources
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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import cumulus.battery.stats.ui.theme.CumulusTheme
import cumulus.battery.stats.ui.theme.enableCumulusEdgeToEdge
import cumulus.battery.stats.widgets.CumulusBackTopBar
import cumulus.battery.stats.widgets.CumulusPageScaffold
import cumulus.battery.stats.widgets.GoToButton

class AdditionalFunctionActivity : ComponentActivity() {
    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableCumulusEdgeToEdge()
        setContent {
            CumulusTheme {
                CumulusPageScaffold(
                    topBar = {
                        CumulusBackTopBar(
                            title = "附加功能",
                            onBack = { finish() }
                        )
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
                        StartFloatMonitorButton()
                        OpenBatteryUsageSettingButton()
                        Spacer(modifier = Modifier.height(innerPadding.calculateBottomPadding() + 20.dp))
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

    @Composable
    private fun StartFloatMonitorButton() {
        GoToButton(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            icon = AppCompatResources.getDrawable(applicationContext, R.drawable.monitor),
            text = "监视器悬浮窗"
        ) {
            if (FloatMonitorService.isServiceCreated()) {
                val intent = Intent(applicationContext, FloatMonitorService::class.java)
                stopService(intent)
            } else {
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(applicationContext, "请授权悬浮窗权限", Toast.LENGTH_LONG)
                        .show()
                    val intent = Intent()
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    intent.action = "android.settings.APPLICATION_DETAILS_SETTINGS"
                    intent.data = Uri.fromParts("package", packageName, null)
                    startActivity(intent)
                } else {
                    val intent = Intent(applicationContext, FloatMonitorService::class.java)
                    startService(intent)
                }
            }
        }
    }

    @Composable
    private fun OpenBatteryUsageSettingButton() {
        GoToButton(
            modifier = Modifier
                .padding(top = 5.dp)
                .fillMaxWidth()
                .height(50.dp),
            icon = AppCompatResources.getDrawable(applicationContext, R.drawable.app_settings),
            text = "电池使用状况"
        ) {
            val intent = Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
            startActivity(intent)
        }
    }
}