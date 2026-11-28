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
        data object Loading : State
        data object Failed : State
        data class Ready(val data: HistoryData, val readAt: Long) : State {
            val snapshot: HistorySnapshot get() = data.snapshot
        }
    }

    private val mutableState = MutableStateFlow<State>(State.Loading)
    val states = mutableState.asStateFlow()
    private var started = false
    private var generation = 0L
    private var stateGeneration = -1L
    private var clearsInProgress = 0
    private var reading = false
    private var readAt: Long? = null
    private var expiry: Job? = null
    private val tail = TreeMap<Long, HistorySample>()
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
        val ready = states.value as? State.Ready ?: return states.value
        if (stateGeneration == generation && (timestamp < ready.readAt || timestamp >= ready.snapshot.expiresAt)) {
            invalidate()
        }
        return states.value
    }

    @Synchronized
    fun committed(item: BatteryStatsItem) {
        if (!started || clearsInProgress != 0) return
        val timestamp = item.timestamp
        val loadedAt = readAt
        if (item.powerEvent != 0 || (loadedAt != null && timestamp < loadedAt)) {
            invalidate()
        } else if (loadedAt != null) {
            val latest = (states.value as? State.Ready)
                ?.takeIf { stateGeneration == generation }
                ?.snapshot?.chartTailEnd
                ?: (loadedAt + HISTORY_CHART_MAX_PADDING)
            if (timestamp <= latest) tail[timestamp] = HistorySample.from(item)
        }
    }

    @Synchronized
    fun beginClear() = beginMutation(clearVisible = true)

    @Synchronized
    fun finishClear() = finishMutation()

    @Synchronized
    fun beginMutation(clearVisible: Boolean = true) {
        clearsInProgress++
        invalidate(clearVisible = clearVisible)
    }

    @Synchronized
    fun finishMutation() {
        clearsInProgress--
        startRead()
    }

    @Synchronized
    fun handOff(prepared: PreparedHistoryOverview): Boolean {
        if (!isCurrent(prepared)) return false
        nextOverview = prepared
        return true
    }

    @Synchronized
    fun takePreparedOverview(ready: State.Ready, ref: SessionRef): PreparedHistoryOverview? {
        val prepared = nextOverview?.takeIf { it.overview.session.ref == ref } ?: return null
        nextOverview = null
        return prepared.takeIf { prepared.ready === ready && isCurrent(prepared) }
    }

    @Synchronized
    fun takeOverview(ready: State.Ready, ref: SessionRef): HistoryOverview? =
        takePreparedOverview(ready, ref)?.overview

    @Synchronized
    private fun isCurrent(prepared: PreparedHistoryOverview): Boolean {
        val timestamp = now()
        val ready = prepared.ready
        if (current(timestamp) !== ready || stateGeneration != generation) return false
        val session = prepared.session
        val samples = chartTail(session, timestamp).iterator()
        val tail = prepared.input.tail
        val first = if (samples.hasNext()) samples.next() else null
        if (first != tail.firstOrNull()) return false
        if (ready.snapshot.chartBaseRows(session, timestamp, first?.timestamp) != prepared.input.baseRows) return false
        return tail.asSequence().drop(1).all { samples.hasNext() && it == samples.next() } && !samples.hasNext()
    }

    @Synchronized
    fun chartInput(ready: State.Ready, session: Session): HistorySnapshot.ChartInput? {
        val timestamp = now()
        if (current(timestamp) !== ready || stateGeneration != generation) return null
        val samples = chartTail(session, timestamp).toList()
        return HistorySnapshot.ChartInput(
            ready.snapshot.chartBaseRows(session, timestamp, samples.firstOrNull()?.timestamp), samples
        )
    }

    private fun chartTail(session: Session, timestamp: Long): Collection<HistorySample> {
        val first = maxOf(session.ref.lastTimestamp + 1, timestamp - HISTORY_WINDOW_SECONDS)
        val last = minOf(session.ref.lastTimestamp + session.chartPadding, timestamp)
        return if (first <= last) tail.subMap(first, true, last, true).values else emptyList()
    }

    private fun isStateCurrent(): Boolean =
        states.value is State.Ready && stateGeneration == generation

    private fun invalidate(clearVisible: Boolean = true) {
        generation++
        expiry?.cancel()
        expiry = null
        readAt = null
        tail.clear()
        nextOverview = null
        if (clearVisible) {
            stateGeneration = -1L
            mutableState.value = State.Loading
        }
        startRead()
    }

    private fun startRead() {
        if (!started || clearsInProgress != 0 || reading || isStateCurrent()) return
        reading = true
        if (states.value !is State.Ready) {
            mutableState.value = State.Loading
        }
        scope.launch {
            while (true) {
                val request = synchronized(this@HistorySnapshotStore) {
                    if (clearsInProgress != 0) {
                        reading = false
                        return@launch
                    }
                    val timestamp = now()
                    readAt = timestamp
                    generation to timestamp
                }
                val (version, timestamp) = request
                val data = try {
                    read(timestamp)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                synchronized(this@HistorySnapshotStore) {
                    if (version == generation) {
                        val currentTime = now()
                        if (data == null) {
                            stateGeneration = -1L
                            mutableState.value = State.Failed
                        } else if (currentTime in timestamp until data.snapshot.expiresAt) {
                            tail.tailMap(data.snapshot.chartTailEnd, false).clear()
                            stateGeneration = version
                            mutableState.value = State.Ready(data, timestamp)
                            scheduleExpiry(data.snapshot.expiresAt)
                        } else {
                            readAt = null
                            tail.clear()
                            return@synchronized
                        }
                        reading = false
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
