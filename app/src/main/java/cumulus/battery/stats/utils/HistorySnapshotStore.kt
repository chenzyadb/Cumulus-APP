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
    private var clearsInProgress = 0
    private var reading = false
    private var readAt: Long? = null
    private var expiry: Job? = null
    private val tail = TreeMap<Long, HistorySample>()
    private var nextOverview: HistoryOverview? = null

    @Synchronized
    fun warm(): State {
        started = true
        current()
        startRead()
        return states.value
    }

    @Synchronized
    fun current(): State {
        val ready = states.value as? State.Ready ?: return states.value
        val timestamp = now()
        if (timestamp < ready.readAt || timestamp >= ready.snapshot.expiresAt) invalidate()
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
            val latest = (states.value as? State.Ready)?.snapshot?.chartTailEnd
                ?: (loadedAt + HISTORY_CHART_MAX_PADDING)
            if (timestamp <= latest) tail[timestamp] = HistorySample.from(item)
        }
    }

    @Synchronized
    fun beginClear() {
        clearsInProgress++
        invalidate()
    }

    @Synchronized
    fun finishClear() {
        clearsInProgress--
        startRead()
    }

    @Synchronized
    fun handOff(ready: State.Ready, overview: HistoryOverview): Boolean {
        if (current() !== ready) return false
        nextOverview = overview
        return true
    }

    @Synchronized
    fun takeOverview(ready: State.Ready, ref: SessionRef): HistoryOverview? {
        if (current() !== ready) return null
        return nextOverview?.takeIf { it.session.ref == ref }?.also { nextOverview = null }
    }

    @Synchronized
    fun chartTail(ready: State.Ready, session: Session): List<HistorySample> {
        if (current() !== ready) return emptyList()
        val first = maxOf(session.ref.lastTimestamp + 1, now() - HISTORY_WINDOW_SECONDS)
        val last = minOf(session.ref.lastTimestamp + session.chartPadding, now())
        return if (first <= last) tail.subMap(first, true, last, true).values.toList() else emptyList()
    }

    private fun invalidate() {
        generation++
        expiry?.cancel()
        expiry = null
        readAt = null
        tail.clear()
        nextOverview = null
        mutableState.value = State.Loading
        startRead()
    }

    private fun startRead() {
        if (!started || clearsInProgress != 0 || reading || states.value is State.Ready) return
        reading = true
        mutableState.value = State.Loading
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
                            mutableState.value = State.Failed
                        } else if (currentTime in timestamp until data.snapshot.expiresAt) {
                            tail.tailMap(data.snapshot.chartTailEnd, false).clear()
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
