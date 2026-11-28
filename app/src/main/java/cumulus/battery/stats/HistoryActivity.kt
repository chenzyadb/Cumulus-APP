package cumulus.battery.stats

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import cumulus.battery.stats.objects.BatteryStatsProvider
import cumulus.battery.stats.objects.BatteryStatsRecorder
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.ui.theme.setCumulusContent
import cumulus.battery.stats.utils.*
import cumulus.battery.stats.widgets.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.TimeZone

class HistoryActivity : ComponentActivity() {
    private val history by lazy { BatteryHistoryLoader.get(applicationContext) }
    private var state: HistoryLoadState<List<HistorySessionSummary>> by mutableStateOf(HistoryLoadState.Loading)
    private var filterSpec by mutableStateOf(HistoryFilterSpec())
    private var selection by mutableStateOf(HistorySelectionState())
    private var showDeleteConfirm by mutableStateOf(false)
    private var deleting by mutableStateOf(false)
    private var displayClock by mutableLongStateOf(GetTimeStamp())
    private var displayZoneId by mutableStateOf(TimeZone.getDefault().id)
    private var shown: HistorySnapshotStore.State? = null
    private var load: Job? = null
    private var navigation: Job? = null
    private var prefetch: Prefetch? = null

    private class Prefetch(val ready: HistorySnapshotStore.State.Ready, val refs: List<SessionRef>) {
        val jobs = mutableMapOf<SessionRef, Deferred<PreparedHistoryOverview?>>()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BatteryStatsProvider.init(applicationContext)
        filterSpec = BatteryStatsProvider.getHistoryFilterSpec()
        show(history.warm())
        setCumulusContent {
            val current = state
            val clock = displayClock
            val zoneId = displayZoneId
            val currentSelection = selection
            val wallClockEncoding = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            val zone = remember(zoneId) { TimeZone.getTimeZone(zoneId) }
            val presentation = remember(current, filterSpec, clock, zoneId) {
                val sessions = (current as? HistoryLoadState.Ready)?.value ?: return@remember null
                historySessionGroups(sessions, filterSpec) {
                    historyDayHeading(it, clock, wallClockEncoding, zone)
                }
            }
            val visibleKeys = remember(presentation) {
                presentation?.groups?.values?.flatten()?.map { it.ref.toDeletedKey() }.orEmpty()
            }
            val selectedCount = currentSelection.selectedKeys.size
            val allSelected = visibleKeys.isNotEmpty() && visibleKeys.all { it in currentSelection.selectedKeys }

            BackHandler(enabled = currentSelection.active) {
                exitSelection()
            }

            HistoryPage(
                title = if (currentSelection.active) "已选中 ${selectedCount} 项" else "历史记录",
                onBack = { if (currentSelection.active) exitSelection() else finish() },
                navigationIcon = if (currentSelection.active) {
                    { HistorySelectionCloseIcon() }
                } else {
                    null
                },
                loadingMessage = if (current is HistoryLoadState.Loading) "正在读取历史记录…" else null,
                itemSpacing = 8.dp,
                topBarAction = {
                    if (currentSelection.active) {
                        HistoryDeleteAction(
                            enabled = selectedCount > 0 && !deleting,
                            onClick = { showDeleteConfirm = true }
                        )
                        HistorySelectAllAction(
                            allSelected = allSelected,
                            enabled = visibleKeys.isNotEmpty() && !deleting,
                            onClick = { toggleSelectAll(visibleKeys) }
                        )
                    }
                    HistoryFilterButton(
                        filter = filterSpec,
                        onSelectTier = ::selectFilterTier,
                        onToggleWireless = ::toggleWirelessCharging
                    )
                }
            ) {
                when (current) {
                    HistoryLoadState.Loading, HistoryLoadState.Unavailable -> Unit
                    HistoryLoadState.Failed -> item {
                        HistoryMessage("历史记录读取失败", "重试") { history.warm() }
                    }
                    is HistoryLoadState.Ready -> presentation?.let { grouped ->
                        if (current.value.isEmpty()) {
                            item { HistoryMessage("暂无充放电记录") }
                        } else if (grouped.groups.isEmpty() && grouped.hiddenCount > 0) {
                            item {
                                HistoryMessage("当前筛选已隐藏 ${grouped.hiddenCount} 条记录", "显示全部") {
                                    resetFilter()
                                }
                            }
                        }
                        grouped.groups.forEach { (day, entries) ->
                            val groupKeys = entries.map { it.ref.toDeletedKey() }
                            val allGroupSelected = groupKeys.isNotEmpty() &&
                                groupKeys.all { it in currentSelection.selectedKeys }
                            item(key = day) {
                                HistoryDayHeader(
                                    text = day,
                                    selectionMode = currentSelection.active,
                                    allGroupSelected = allGroupSelected,
                                    onToggleGroup = { toggleSelectGroup(groupKeys) }
                                )
                            }
                            items(entries, key = { "${it.ref.kind}-${it.ref.firstTimestamp}" }) { session ->
                                val key = session.ref.toDeletedKey()
                                val isSelected = key in currentSelection.selectedKeys
                                HistorySessionRow(
                                    session = session,
                                    wallClockEncoding = wallClockEncoding,
                                    zone = zone,
                                    selectionMode = currentSelection.active,
                                    selected = isSelected,
                                    onClick = {
                                        if (currentSelection.active) {
                                            toggleSelection(key)
                                        } else {
                                            open(session.ref)
                                        }
                                    },
                                    onLongClick = {
                                        if (currentSelection.active) {
                                            toggleSelection(key)
                                        } else {
                                            enterSelection(key)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            if (showDeleteConfirm && selectedCount > 0) {
                val colors = cumulusColor()
                AlertDialog(
                    onDismissRequest = { if (!deleting) showDeleteConfirm = false },
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.primary,
                    textContentColor = MaterialTheme.colorScheme.secondary,
                    tonalElevation = 0.dp,
                    title = {
                        Text(
                            text = "删除记录",
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Text(text = "确定删除已选的 ${selectedCount} 条历史记录吗？删除后将不再在历史列表中显示，不影响首页 24 小时电量曲线。")
                    },
                    confirmButton = {
                        TextButton(
                            enabled = !deleting,
                            onClick = ::confirmDeleteSelected
                        ) {
                            Text(text = "删除", color = colors.danger)
                        }
                    },
                    dismissButton = {
                        TextButton(
                            enabled = !deleting,
                            onClick = { showDeleteConfirm = false }
                        ) {
                            Text(text = "取消", color = MaterialTheme.colorScheme.secondary)
                        }
                    }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        displayClock = GetTimeStamp()
        displayZoneId = TimeZone.getDefault().id
        show(history.warm())
        load = lifecycleScope.launch { history.states.collect { show(history.current()) } }
    }

    private fun selectFilterTier(tier: HistoryFilterTier) {
        if (filterSpec.tier == tier) return
        filterSpec = filterSpec.copy(tier = tier)
        BatteryStatsProvider.setHistoryFilterTier(tier)
        pruneSelection()
        updatePrefetch()
    }

    private fun toggleWirelessCharging(show: Boolean) {
        if (filterSpec.showWirelessCharging == show) return
        filterSpec = filterSpec.copy(showWirelessCharging = show)
        BatteryStatsProvider.setShowWirelessCharging(show)
        pruneSelection()
        updatePrefetch()
    }

    private fun resetFilter() {
        filterSpec = HistoryFilterSpec(tier = HistoryFilterTier.OFF, showWirelessCharging = true)
        BatteryStatsProvider.setHistoryFilterTier(HistoryFilterTier.OFF)
        BatteryStatsProvider.setShowWirelessCharging(true)
        pruneSelection()
        updatePrefetch()
    }

    private fun enterSelection(key: DeletedSessionKey) {
        selection = selection.enter(key)
        clearPrefetch()
    }

    private fun exitSelection() {
        showDeleteConfirm = false
        selection = selection.exit()
        updatePrefetch()
    }

    private fun toggleSelection(key: DeletedSessionKey) {
        selection = selection.toggle(key)
    }

    private fun toggleSelectGroup(groupKeys: List<DeletedSessionKey>) {
        selection = selection.toggleGroup(groupKeys)
    }

    private fun toggleSelectAll(visibleKeys: List<DeletedSessionKey>) {
        selection = selection.toggleAll(visibleKeys)
    }

    private fun pruneSelection() {
        if (!selection.active) return
        val sessions = (state as? HistoryLoadState.Ready)?.value ?: return
        val visibleKeys = visibleHistorySessions(sessions, filterSpec)
            .mapTo(mutableSetOf()) { it.ref.toDeletedKey() }
        selection = selection.pruneToVisible(visibleKeys)
        if (selection.selectedKeys.isEmpty()) {
            showDeleteConfirm = false
        }
    }

    private fun confirmDeleteSelected() {
        val keys = selection.selectedKeys.toList()
        if (keys.isEmpty() || deleting) return
        showDeleteConfirm = false
        deleting = true
        BatteryStatsRecorder.deleteHistorySessions(applicationContext, keys) { succeeded ->
            deleting = false
            if (succeeded) {
                exitSelection()
            } else {
                Toast.makeText(applicationContext, "删除失败，请重试", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun show(current: HistorySnapshotStore.State) {
        if (shown === current) return
        shown = current
        state = when (current) {
            HistorySnapshotStore.State.Loading -> HistoryLoadState.Loading
            HistorySnapshotStore.State.Failed -> HistoryLoadState.Failed
            is HistorySnapshotStore.State.Ready -> HistoryLoadState.Ready(current.data.sessions)
        }
        pruneSelection()
        updatePrefetch(current as? HistorySnapshotStore.State.Ready)
    }

    private fun updatePrefetch(
        ready: HistorySnapshotStore.State.Ready? = history.current() as? HistorySnapshotStore.State.Ready
    ) {
        if (ready == null || selection.active) {
            clearPrefetch()
            return
        }
        val refs = visibleHistorySessions(ready.data.sessions, filterSpec).take(2).map { it.ref }
        if (prefetch?.ready === ready && prefetch?.refs == refs) return
        clearPrefetch()
        if (refs.isEmpty()) return
        val request = Prefetch(ready, refs)
        prefetch = request
        val root = window.decorView
        root.doOnPreDraw {
            root.post {
                if (prefetch === request && navigation?.isActive != true && history.current() === ready) {
                    refs.forEach { ref ->
                        request.jobs[ref] = lifecycleScope.async { history.prepareOverview(ready, ref) }
                    }
                }
            }
        }
    }

    private fun clearPrefetch() {
        prefetch?.jobs?.values?.forEach { it.cancel() }
        prefetch = null
    }

    private fun open(ref: SessionRef) {
        navigation?.cancel()
        navigation = lifecycleScope.launch {
            val ready = history.current() as? HistorySnapshotStore.State.Ready
            if (ready != null) {
                val jobs = prefetch?.takeIf { it.ready === ready }?.jobs
                jobs?.entries?.removeAll { (candidate, job) ->
                    val cancel = candidate != ref && !job.isCompleted
                    if (cancel) job.cancel()
                    cancel
                }
                val warmed = try {
                    jobs?.get(ref)?.await()
                } catch (_: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    null
                }
                if (warmed == null || !history.handOff(warmed)) {
                    history.prepareOverview(ready, ref)?.let { history.handOff(it) }
                }
            }
            startActivity(Intent(this@HistoryActivity, HistoryDetailActivity::class.java)
                .putExtra(HistoryDetailActivity.EXTRA_SESSION, ref))
        }
    }

    override fun onStop() {
        navigation?.cancel()
        load?.cancel()
        clearPrefetch()
        shown = null
        super.onStop()
    }
}
