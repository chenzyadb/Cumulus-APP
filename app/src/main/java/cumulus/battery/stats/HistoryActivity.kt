package cumulus.battery.stats

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.utils.*
import cumulus.battery.stats.widgets.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HistoryActivity : ComponentActivity() {
    private var state: HistoryLoadState<HistorySnapshot> by mutableStateOf(HistoryLoadState.Loading)
    private var load: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            HistoryPage("历史记录", { finish() },
                loadingMessage = if (state is HistoryLoadState.Loading) "正在读取历史记录…" else null) {
                item { Text("仅显示当前保留的七天采样", fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary) }
                when (val value = state) {
                    HistoryLoadState.Loading -> Unit
                    HistoryLoadState.Failed -> item { HistoryMessage("历史记录读取失败", "重试", ::reload) }
                    HistoryLoadState.Unavailable -> Unit
                    is HistoryLoadState.Ready -> {
                        val sessions = value.value.sessions.asReversed()
                        if (sessions.isEmpty()) item { HistoryMessage("暂无充放电记录，开启记录后会在这里显示。") }
                        sessions.groupBy { historyLabel(it.ref.firstTimestamp, "yyyy-MM-dd") }.forEach { (day, entries) ->
                            item(key = day) { HistorySectionTitle(day) }
                            items(entries, key = { "${it.ref.kind}-${it.ref.firstTimestamp}" }) { session ->
                                Surface(onClick = {
                                    startActivity(Intent(this@HistoryActivity, HistoryDetailActivity::class.java)
                                        .putExtra(HistoryDetailActivity.EXTRA_SESSION, session.ref))
                                }, shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface) {
                                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(if (session.ref.kind == SessionKind.CHARGING) "充电" else "放电",
                                                fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                            Text("${session.samples.first().percentage}% → ${session.endpoint.percentage}%",
                                                fontSize = 16.sp, fontWeight = FontWeight.Bold, color = cumulusColor().blue)
                                        }
                                        Text(historyRange(session.ref.firstTimestamp, session.ref.lastTimestamp, ::historyLabel),
                                            fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                                        Text(DurationToText(session.duration), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = cumulusColor().blue)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStart() { super.onStart(); reload() }
    override fun onStop() { load?.cancel(); super.onStop() }

    private fun reload() {
        load?.cancel()
        if (state !is HistoryLoadState.Ready) state = HistoryLoadState.Loading
        load = lifecycleScope.launch {
            try {
                val now = GetTimeStamp()
                val snapshot = withContext(Dispatchers.IO) { loadHistory(applicationContext, now) }
                state = HistoryLoadState.Ready(snapshot)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { state = HistoryLoadState.Failed }
        }
    }
}
