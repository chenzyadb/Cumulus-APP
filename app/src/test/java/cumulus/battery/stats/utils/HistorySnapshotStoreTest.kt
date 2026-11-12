package cumulus.battery.stats.utils

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class HistorySnapshotStoreTest {
    private val records = listOf(row(100, event = 2), row(160), row(220, event = 1))

    @Test
    fun readersShareSnapshotAndOrdinaryTailSurvivesPastChartPadding() = runBlocking {
        val time = AtomicLong(220)
        val reads = AtomicInteger()
        withStore(time, { now ->
            reads.incrementAndGet()
            HistorySnapshot.build(records, now)
        }) { store ->
            store.warm()
            val original = ready(store)
            repeat(5) { assertSame(original, store.warm()) }
            time.set(225)
            store.committed(row(225))
            time.set(226)
            store.committed(row(225).copy(batteryPercentage = 48))
            time.set(4000)
            store.committed(row(4000))
            assertSame(original, store.current())
            assertEquals(1, reads.get())
            val session = original.snapshot.sessions.single()
            val chart = original.snapshot.chart(session, time.get(), store.chartTail(original, session))
            assertEquals(225L, chart.end)
            assertEquals(48, chart.contextRuns.last().last().percentage)
        }
    }

    @Test
    fun expiryInvalidatesSnapshotAndReferenceWithoutNewWrites() = runBlocking {
        val time = AtomicLong(100 + HISTORY_WINDOW_SECONDS)
        withStore(time, { now -> HistorySnapshot.build(records, now) }) { store ->
            store.warm()
            val original = ready(store)
            val ref = original.snapshot.sessions.single().ref
            time.incrementAndGet()
            val expired = withTimeout(5000) {
                store.states.filterIsInstance<HistorySnapshotStore.State.Ready>().first { it !== original }
            }
            assertNull(expired.snapshot.resolve(ref))
        }
    }

    @Test
    fun deletionAndCommittedTransitionsCannotPublishAnOldReadOrHandoff() = runBlocking {
        val time = AtomicLong(220)
        val readStarted = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        val reads = AtomicInteger()
        try {
            withStore(time, { now ->
                when (reads.incrementAndGet()) {
                    1 -> HistorySnapshot.build(records, now)
                    2 -> {
                        readStarted.countDown()
                        check(releaseRead.await(5, TimeUnit.SECONDS))
                        HistorySnapshot.build(records, now)
                    }
                    else -> HistorySnapshot.build(emptyList(), now)
                }
            }) { store ->
                store.warm()
                val original = ready(store)
                val session = original.snapshot.sessions.single()
                val overview = HistoryOverview(session.summary(), original.snapshot.chart(session))
                assertTrue(store.handOff(original, overview))
                time.incrementAndGet()
                store.committed(row(221, event = 2))
                assertTrue(readStarted.await(5, TimeUnit.SECONDS))
                store.beginClear()
                assertSame(HistorySnapshotStore.State.Loading, store.current())
                assertNull(store.takeOverview(original, session.ref))
                assertFalse(store.handOff(original, overview))
                store.finishClear()
                releaseRead.countDown()
                assertNull(ready(store).snapshot.resolve(session.ref))
                assertEquals(3, reads.get())
            }
        } finally {
            releaseRead.countDown()
        }
    }

    private suspend fun ready(store: HistorySnapshotStore): HistorySnapshotStore.State.Ready =
        withTimeout(5000) { store.states.filterIsInstance<HistorySnapshotStore.State.Ready>().first() }

    private suspend fun withStore(
        time: AtomicLong,
        read: (Long) -> HistorySnapshot,
        block: suspend (HistorySnapshotStore) -> Unit
    ) {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            block(HistorySnapshotStore(scope, time::get) { now -> HistoryData(read(now)) { "day" } })
        } finally {
            scope.cancel()
        }
    }

    private fun row(time: Long, event: Int = 0) = BatteryStatsItem(
        time, "app", 3, 50, -2000, 30, 1, if (time >= 220) 1 else 0, event, 1
    )
}
