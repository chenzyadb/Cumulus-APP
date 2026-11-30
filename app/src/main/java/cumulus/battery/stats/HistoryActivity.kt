package cumulus.battery.stats

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import cumulus.battery.stats.objects.BatteryStatsProvider
import cumulus.battery.stats.objects.BatteryStatsRecorder
import cumulus.battery.stats.ui.theme.setCumulusContent
import cumulus.battery.stats.utils.*
import cumulus.battery.stats.widgets.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.TimeZone

class HistoryActivity : ComponentActivity() {
    private val history by lazy { BatteryHistoryLoader.get(applicationContext) }
    private var state: HistorySnapshotStore.State by mutableStateOf(HistorySnapshotStore.State.InitialLoading)
    private var filterSpec by mutableStateOf(HistoryFilterSpec())
    private var selectionMode: HistorySelectionMode by mutableStateOf(HistorySelectionMode.Idle)
    private var displayClock by mutableLongStateOf(GetTimeStamp())
    private var displayZoneId by mutableStateOf(TimeZone.getDefault().id)
    private var load: Job? = null
    private var opening = false
    private var prefetch: Prefetch? = null

    private val dateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshDisplayDate()
    }

    private class Prefetch(val ready: HistorySnapshotStore.Loaded, val refs: List<SessionRef>) {
        val jobs = mutableListOf<Job>()
        val completed = mutableMapOf<SessionRef, PreparedHistoryOverview>()
    }

    private data class HistoryRowDisplay(
        val ref: SessionRef,
        val key: DeletedSessionKey,
        val title: String,
        val timeRange: String,
        val durationText: String,
        val firstPercentage: Int,
        val lastPercentage: Int
    )

    private data class HistoryDaySection(
        val day: String,
        val items: List<HistoryRowDisplay>,
        val groupKeys: Set<DeletedSessionKey>
    )

    private data class HistoryListDisplay(
        val sections: List<HistoryDaySection>,
        val visibleKeys: Set<DeletedSessionKey>,
        val hiddenCount: Int
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BatteryStatsProvider.init(applicationContext)
        filterSpec = BatteryStatsProvider.getHistoryFilterSpec()
        show(history.warm())
        setCumulusContent {
            val current = state
            val content = current as? HistorySnapshotStore.State.Content
            val sessions = content?.sessions
            val showLoading = historyReadHint(current is HistorySnapshotStore.State.InitialLoading)
            val clock = displayClock
            val zoneId = displayZoneId
            val currentMode = selectionMode
            val active = currentMode as? HistorySelectionMode.Active
            val editing = currentMode is HistorySelectionMode.Editing
            val canInteract = currentMode is HistorySelectionMode.Idle || editing
            val selectedKeys = active?.selectedKeys.orEmpty()
            val wallClockEncoding = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            val zone = remember(zoneId) { TimeZone.getTimeZone(zoneId) }
            val display = remember(sessions, filterSpec, clock, zoneId) {
                if (sessions == null) return@remember null
                val grouped = historySessionGroups(sessions, filterSpec, utcDayLabel = {
                    historyDayHeading(it, clock, false, zone)
                }) {
                    historyDayHeading(it, legacyClock(clock), wallClockEncoding, zone)
                }
                val sections = grouped.groups.map { (day, entries) ->
                    val rows = entries.map { session ->
                        HistoryRowDisplay(
                            ref = session.ref,
                            key = session.ref.toDeletedKey(),
                            title = historySessionTitle(
                                session.ref.kind,
                                session.firstPercentage,
                                session.lastPercentage
                            ),
                            timeRange = historySessionTimeRange(
                                session.ref.firstTimestamp,
                                session.ref.lastTimestamp,
                                wallClockEncoding && !session.usesUtcTime,
                                zone
                            ),
                            durationText = DurationToText(session.duration),
                            firstPercentage = session.firstPercentage,
                            lastPercentage = session.lastPercentage
                        )
                    }
                    HistoryDaySection(
                        day = day,
                        items = rows,
                        groupKeys = rows.mapTo(mutableSetOf()) { it.key }
                    )
                }
                HistoryListDisplay(
                    sections = sections,
                    visibleKeys = sections.flatMapTo(mutableSetOf()) { it.groupKeys },
                    hiddenCount = grouped.hiddenCount
                )
            }
            val visibleKeys = display?.visibleKeys.orEmpty()
            val allSelected = visibleKeys.isNotEmpty() && visibleKeys.all { it in selectedKeys }

            BackHandler(enabled = currentMode.isActive) {
                exitSelection()
            }

            HistoryPage(
                title = if (active != null) "已选中 ${active.selectedKeys.size} 项" else "历史记录",
                onBack = {
                    if (currentMode.isActive) {
                        exitSelection()
                    } else {
                        finish()
                    }
                },
                navigationIcon = if (active != null) {
                    { HistorySelectionCloseIcon() }
                } else {
                    null
                },
                itemSpacing = 8.dp,
                trailingEndPadding = 12.dp,
                beforeList = {
                    if (content?.refresh == HistorySnapshotStore.Refresh.RefreshFailed) {
                        HistoryRefreshMessage { history.warm() }
                    }
                },
                topBarAction = {
                    if (active != null) {
                        HistoryDeleteAction(
                            enabled = content != null &&
                                active.selectedKeys.isNotEmpty() &&
                                editing,
                            onClick = { selectionMode = selectionMode.requestDelete() }
                        )
                        HistorySelectAllAction(
                            allSelected = allSelected,
                            enabled = visibleKeys.isNotEmpty() && editing,
                            onClick = { toggleSelectBatch(visibleKeys) }
                        )
                    }
                    HistoryFilterButton(
                        filter = filterSpec,
                        enabled = canInteract,
                        onSelectTier = { tier -> updateFilter(filterSpec.copy(tier = tier)) },
                        onToggleWireless = { show -> updateFilter(filterSpec.copy(showWirelessCharging = show)) }
                    )
                }
            ) {
                when (current) {
                    HistorySnapshotStore.State.InitialLoading -> if (showLoading) {
                        item { HistoryMessage("正在读取历史记录…") }
                    }
                    HistorySnapshotStore.State.InitialFailure -> item {
                        HistoryMessage("历史记录读取失败", "重试") { history.warm() }
                    }
                    is HistorySnapshotStore.State.Content -> display?.let { listDisplay ->
                        if (current.sessions.isEmpty()) {
                            item { HistoryMessage("暂无充放电记录") }
                        } else if (listDisplay.sections.isEmpty() && listDisplay.hiddenCount > 0) {
                            item {
                                HistoryMessage("当前筛选已隐藏 ${listDisplay.hiddenCount} 条记录", "显示全部") {
                                    updateFilter(HistoryFilterSpec(tier = HistoryFilterTier.OFF, showWirelessCharging = true))
                                }
                            }
                        }
                        listDisplay.sections.forEach { section ->
                            val allGroupSelected = section.groupKeys.isNotEmpty() &&
                                section.groupKeys.all { it in selectedKeys }
                            item(key = section.day) {
                                HistoryDayHeader(
                                    text = section.day,
                                    selectionMode = currentMode.isActive,
                                    allGroupSelected = allGroupSelected,
                                    enabled = canInteract,
                                    onToggleGroup = { toggleSelectBatch(section.groupKeys) }
                                )
                            }
                            items(section.items, key = { "${it.ref.kind}-${it.ref.firstTimestamp}" }) { row ->
                                val isSelected = row.key in selectedKeys
                                HistorySessionRow(
                                    title = row.title,
                                    timeRange = row.timeRange,
                                    durationText = row.durationText,
                                    kind = row.ref.kind,
                                    firstPercentage = row.firstPercentage,
                                    lastPercentage = row.lastPercentage,
                                    selectionMode = currentMode.isActive,
                                    selected = isSelected,
                                    enabled = canInteract,
                                    onClick = {
                                        if (currentMode.isActive) {
                                            toggleSelection(row.key)
                                        } else {
                                            open(row)
                                        }
                                    },
                                    onLongClick = {
                                        if (currentMode.isActive) {
                                            toggleSelection(row.key)
                                        } else {
                                            enterSelection(row.key)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            if (currentMode is HistorySelectionMode.Confirming) {
                HistoryDeleteConfirmDialog(
                    selectedCount = currentMode.selectedKeys.size,
                    onConfirm = ::confirmDeleteSelected,
                    onDismiss = { selectionMode = selectionMode.dismissDelete() }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(this, dateReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        refreshDisplayDate()
        show(history.warm())
        updatePrefetch()
        load = lifecycleScope.launch { history.states.collect { show(history.current()) } }
    }

    private fun refreshDisplayDate() {
        val zone = TimeZone.getDefault()
        val now = GetTimeStamp()
        if (displayZoneId == zone.id && isSameHistoryDay(displayClock, now, false, zone)) return
        displayZoneId = zone.id
        displayClock = now
    }

    private fun updateFilter(next: HistoryFilterSpec) {
        val mode = selectionMode
        if (mode is HistorySelectionMode.Confirming || mode is HistorySelectionMode.Deleting || filterSpec == next) return
        filterSpec = next
        BatteryStatsProvider.setHistoryFilterSpec(next)
        pruneSelection()
        updatePrefetch()
    }

    private fun enterSelection(key: DeletedSessionKey) {
        selectionMode = selectionMode.enter(key)
        clearPrefetch()
    }

    private fun exitSelection() {
        selectionMode = selectionMode.exit()
        updatePrefetch()
    }

    private fun toggleSelection(key: DeletedSessionKey) {
        selectionMode = selectionMode.toggle(key)
    }

    private fun toggleSelectBatch(keys: Collection<DeletedSessionKey>) {
        selectionMode = selectionMode.toggleBatch(keys)
    }

    private fun pruneSelection() {
        if (!selectionMode.isActive || selectionMode is HistorySelectionMode.Deleting) return
        val sessions = (state as? HistorySnapshotStore.State.Content)?.sessions ?: return
        val visibleKeys = visibleHistorySessions(sessions, filterSpec)
            .mapTo(mutableSetOf()) { it.ref.toDeletedKey() }
        selectionMode = selectionMode.pruneToVisible(visibleKeys)
    }

    private fun confirmDeleteSelected() {
        val deleting = selectionMode.beginDelete() ?: return
        selectionMode = deleting
        BatteryStatsRecorder.deleteHistorySessions(applicationContext, deleting.selectedKeys.toList()) { succeeded ->
            if (succeeded) {
                selectionMode = HistorySelectionMode.Idle
                updatePrefetch()
            } else {
                selectionMode = selectionMode.failDelete()
                pruneSelection()
                Toast.makeText(applicationContext, "删除失败，请重试", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun show(current: HistorySnapshotStore.State) {
        if (state === current) return
        val previous = state as? HistorySnapshotStore.State.Content
        state = current
        if (current is HistorySnapshotStore.State.Content && current.sessions != previous?.sessions) pruneSelection()
        updatePrefetch(current)
    }

    private fun updatePrefetch(current: HistorySnapshotStore.State = history.current()) {
        val content = (current as? HistorySnapshotStore.State.Content)
            ?.takeIf { it.refresh == HistorySnapshotStore.Refresh.Fresh }
        if (content == null || selectionMode.isActive || opening) {
            clearPrefetch()
            return
        }
        val ready = content.loaded
        val refs = visibleHistorySessions(content.sessions, filterSpec).take(2).map { it.ref }
        if (prefetch?.ready === ready && prefetch?.refs == refs) return
        clearPrefetch()
        if (refs.isEmpty()) return
        val request = Prefetch(ready, refs)
        prefetch = request
        val root = window.decorView
        root.doOnPreDraw {
            root.post {
                if (prefetch === request && !opening && history.isFresh(ready)) {
                    refs.forEach { ref ->
                        request.jobs += lifecycleScope.launch {
                            history.prepareOverview(ready, ref)?.let { request.completed[ref] = it }
                        }
                    }
                }
            }
        }
    }

    private fun clearPrefetch() {
        prefetch?.jobs?.forEach { it.cancel() }
        prefetch = null
    }

    private fun open(row: HistoryRowDisplay) {
        if (opening) return
        opening = true
        prefetch?.completed?.get(row.ref)?.let { history.handOff(it) }
        clearPrefetch()
        startActivity(Intent(this, HistoryDetailActivity::class.java)
            .putExtra(HistoryDetailActivity.EXTRA_SESSION, row.ref))
    }

    override fun onResume() {
        super.onResume()
        if (opening) {
            opening = false
            updatePrefetch()
        }
    }

    override fun onStop() {
        unregisterReceiver(dateReceiver)
        load?.cancel()
        clearPrefetch()
        super.onStop()
    }
}
