package cumulus.battery.stats

import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.appcompat.content.res.AppCompatResources
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cumulus.battery.stats.ui.theme.setCumulusContent
import cumulus.battery.stats.widgets.CumulusScrollablePage
import cumulus.battery.stats.widgets.GoToButton

class AdditionalFunctionActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setCumulusContent {
            CumulusScrollablePage(
                title = "附加功能",
                onBack = { finish() }
            ) {
                StartFloatMonitorButton()
                OpenBatteryUsageSettingButton()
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