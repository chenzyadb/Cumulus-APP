package cumulus.battery.stats.utils

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.TreeMap

internal class HistorySnapshotStore(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val read: (Long) -> HistoryData
) {
    sealed interface State {
        data object InitialLoading : State
        data object InitialFailure : State
        data class Content(
            val loaded: Loaded,
            val refresh: Refresh,
            val deletedKeys: Set<DeletedSessionKey> = emptySet()
        ) : State {
            val sessions = if (deletedKeys.isEmpty()) loaded.data.sessions else
                loaded.data.sessions.filterNot { it.ref.toDeletedKey() in deletedKeys }
        }
    }

    enum class Refresh { Fresh, Refreshing, RefreshFailed }

    class Loaded(val data: HistoryData, val readAt: Long) {
        val snapshot: HistorySnapshot get() = data.snapshot
    }

    private sealed interface ReadPhase {
        data object Idle : ReadPhase
        data object Queued : ReadPhase
        data class Reading(val generation: Long, val timestamp: Long) : ReadPhase
    }

    private val mutableState = MutableStateFlow<State>(State.InitialLoading)
    val states = mutableState.asStateFlow()
    private var started = false
    private var generation = 0L
    private var mutationsInProgress = 0
    private var readPhase: ReadPhase = ReadPhase.Idle
    private var expiry: Job? = null
    private val tail = TreeMap<Long, HistorySample>()
    private val modernTail = mutableListOf<HistorySample>()
    private val pendingDeletedKeys = mutableSetOf<DeletedSessionKey>()
    private var nextOverview: PreparedHistoryOverview? = null

    @Synchronized
    fun warm(): State {
        started = true
        current()
        startRead()
        return states.value
    }

    @Synchronized
    fun current(): State = current(now())

    private fun current(timestamp: Long): State {
        val loaded = freshContent()?.loaded ?: return states.value
        if (timestamp < loaded.readAt || timestamp >= loaded.snapshot.expiresAt) {
            invalidate()
        }
        return states.value
    }

    @Synchronized
    fun committed(item: BatteryStatsItem) {
        if (!started || mutationsInProgress != 0) return
        val timestamp = item.timestamp
        val loaded = freshContent()?.loaded
        val loadedAt = loaded?.readAt ?: (readPhase as? ReadPhase.Reading)?.timestamp
        if (item.powerEvent != 0) {
            invalidate()
        } else if (item.elapsedRealtimeMs != null) {
            if (loadedAt == null) return
            val sample = HistorySample.from(item)
            if (loaded == null || loaded.snapshot.canUseTail(sample)) modernTail.add(sample)
        } else if (loadedAt != null && timestamp < loadedAt) {
            invalidate()
        } else if (loadedAt != null) {
            val latest = loaded?.snapshot?.chartTailEnd ?: (loadedAt + HISTORY_CHART_MAX_PADDING)
            if (timestamp <= latest) tail[timestamp] = HistorySample.from(item)
        }
    }

    @Synchronized
    fun beginMutation(clearVisible: Boolean = true) {
        mutationsInProgress++
        invalidate(clearVisible = clearVisible)
    }

    @Synchronized
    fun finishMutation(succeeded: Boolean, deletedKeys: Collection<DeletedSessionKey> = emptyList()) {
        if (succeeded && pendingDeletedKeys.addAll(deletedKeys)) {
            val content = states.value as? State.Content
            if (content != null) mutableState.value = content.copy(deletedKeys = pendingDeletedKeys.toSet())
        }
        mutationsInProgress--
        startRead()
    }

    @Synchronized
    fun isFresh(loaded: Loaded): Boolean = isFresh(loaded, now())

    private fun isFresh(loaded: Loaded, timestamp: Long): Boolean =
        (current(timestamp) as? State.Content)?.let { it.loaded === loaded && it.refresh == Refresh.Fresh } == true

    @Synchronized
    fun resolve(loaded: Loaded, ref: SessionRef): Session? =
        if (ref.toDeletedKey() !in pendingDeletedKeys && isFresh(loaded)) loaded.snapshot.resolve(ref) else null

    @Synchronized
    fun handOff(prepared: PreparedHistoryOverview): Boolean {
        if (!isCurrent(prepared.source)) return false
        nextOverview = prepared
        return true
    }

    @Synchronized
    fun takePreparedOverview(ready: Loaded, ref: SessionRef): PreparedHistoryOverview? {
        val prepared = nextOverview ?: return null
        nextOverview = null
        return prepared.takeIf { it.source.loaded === ready && it.source.session.ref == ref && isCurrent(it.source) }
    }

    @Synchronized
    fun isCurrent(source: HistoryDetailSource): Boolean {
        val timestamp = now()
        val ready = source.loaded
        if (!isFresh(ready, timestamp)) return false
        val session = source.session
        val samples = chartTail(session, timestamp).iterator()
        val tail = source.input.tail
        val first = if (samples.hasNext()) samples.next() else null
        if (first != tail.firstOrNull()) return false
        if (ready.snapshot.chartBaseRows(session, timestamp, first?.timestamp) != source.input.baseRows) return false
        return tail.asSequence().drop(1).all { samples.hasNext() && it == samples.next() } && !samples.hasNext()
    }

    @Synchronized
    fun chartInput(ready: Loaded, session: Session): HistorySnapshot.ChartInput? {
        val timestamp = now()
        if (!isFresh(ready, timestamp)) return null
        val samples = chartTail(session, timestamp).toList()
        return HistorySnapshot.ChartInput(
            ready.snapshot.chartBaseRows(session, timestamp, samples.firstOrNull()?.timestamp), samples
        )
    }

    private fun chartTail(session: Session, timestamp: Long): Collection<HistorySample> {
        if (session.usesUtcTime) {
            val snapshot = (states.value as State.Content).loaded.snapshot
            return modernTail.filter { snapshot.isModernTailOf(it, session) }
        }
        val first = maxOf(session.ref.lastTimestamp + 1, timestamp - HISTORY_WINDOW_SECONDS)
        val last = minOf(session.ref.lastTimestamp + session.chartPadding, timestamp)
        return if (first <= last) tail.subMap(first, true, last, true).values else emptyList()
    }

    private fun freshContent(): State.Content? =
        (states.value as? State.Content)?.takeIf { it.refresh == Refresh.Fresh }

    private fun invalidate(clearVisible: Boolean = false) {
        generation++
        expiry?.cancel()
        expiry = null
        if (readPhase is ReadPhase.Reading) readPhase = ReadPhase.Queued
        tail.clear()
        modernTail.clear()
        nextOverview = null
        val content = states.value as? State.Content
        mutableState.value = if (clearVisible || content == null) State.InitialLoading else
            content.copy(refresh = Refresh.Refreshing)
        startRead()
    }

    private fun startRead() {
        if (!started || mutationsInProgress != 0 || readPhase != ReadPhase.Idle || freshContent() != null) return
        readPhase = ReadPhase.Queued
        val content = states.value as? State.Content
        mutableState.value = content?.copy(refresh = Refresh.Refreshing) ?: State.InitialLoading
        scope.launch {
            while (true) {
                val request = synchronized(this@HistorySnapshotStore) {
                    if (mutationsInProgress != 0) {
                        readPhase = ReadPhase.Idle
                        return@launch
                    }
                    ReadPhase.Reading(generation, now()).also { readPhase = it }
                }
                val (version, timestamp) = request
                val data = try {
                    read(timestamp)
                } catch (cancelled: CancellationException) {
                    synchronized(this@HistorySnapshotStore) {
                        readPhase = ReadPhase.Idle
                        tail.clear()
                        modernTail.clear()
                    }
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                synchronized(this@HistorySnapshotStore) {
                    if (version == generation) {
                        val currentTime = now()
                        if (data == null) {
                            tail.clear()
                            modernTail.clear()
                            val visible = states.value as? State.Content
                            mutableState.value = visible?.copy(refresh = Refresh.RefreshFailed) ?: State.InitialFailure
                        } else if (currentTime in timestamp until data.snapshot.expiresAt) {
                            tail.tailMap(data.snapshot.chartTailEnd, false).clear()
                            modernTail.retainAll(data.snapshot::canUseTail)
                            pendingDeletedKeys.clear()
                            mutableState.value = State.Content(Loaded(data, timestamp), Refresh.Fresh)
                            scheduleExpiry(data.snapshot.expiresAt)
                        } else {
                            readPhase = ReadPhase.Queued
                            tail.clear()
                            modernTail.clear()
                            return@synchronized
                        }
                        readPhase = ReadPhase.Idle
                        return@launch
                    }
                }
            }
        }
    }

    private fun scheduleExpiry(expiresAt: Long) {
        if (expiresAt == Long.MAX_VALUE) return
        expiry = scope.launch {
            while (true) {
                val remaining = expiresAt - now()
                if (remaining <= 0) break
                delay(remaining * 1000)
            }
            current()
        }
    }
}
