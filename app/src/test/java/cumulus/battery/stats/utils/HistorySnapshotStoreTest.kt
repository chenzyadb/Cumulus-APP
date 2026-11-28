package cumulus.battery.stats.utils

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
            val chart = original.snapshot.chart(session, checkNotNull(store.chartInput(original, session)))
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
            val prepared = prepare(store, original)
            assertTrue(store.handOff(prepared))
            time.incrementAndGet()
            val expired = withTimeout(5000) {
                store.states.filterIsInstance<HistorySnapshotStore.State.Ready>().first { it !== original }
            }
            assertNull(expired.snapshot.resolve(ref))
            assertNull(store.takeOverview(original, ref))
            assertFalse(store.handOff(prepared))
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
                val prepared = prepare(store, original)
                assertTrue(store.handOff(prepared))
                time.incrementAndGet()
                store.committed(row(221, event = 2))
                assertTrue(readStarted.await(5, TimeUnit.SECONDS))
                store.beginClear()
                assertSame(HistorySnapshotStore.State.Loading, store.current())
                assertNull(store.takeOverview(original, session.ref))
                assertFalse(store.handOff(prepared))
                store.finishClear()
                releaseRead.countDown()
                assertNull(ready(store).snapshot.resolve(session.ref))
                assertEquals(3, reads.get())
            }
        } finally {
            releaseRead.countDown()
        }
    }

    @Test
    fun handoffAcceptsSameChartInputsAndRejectsAnOrdinaryTailChange() = runBlocking {
        val time = AtomicLong(220)
        withStore(time, { now -> HistorySnapshot.build(records, now) }) { store ->
            store.warm()
            val original = ready(store)
            val prepared = prepare(store, original)
            val ref = prepared.overview.session.ref
            time.incrementAndGet()
            assertTrue(store.handOff(prepared))
            assertSame(prepared.overview, store.takeOverview(original, ref))
            assertNull(store.takeOverview(original, ref))

            assertTrue(store.handOff(prepared))
            store.committed(row(221))
            assertSame(original, store.current())
            assertNull(store.takeOverview(original, ref))
            assertFalse(store.handOff(prepared))

            val updated = prepare(store, original)
            time.set(300)
            store.committed(row(300))
            assertTrue(store.handOff(updated))
            assertEquals(221L, store.takeOverview(original, ref)?.chart?.end)
        }
    }

    @Test
    fun handoffExpiresWhenTheRetentionCutoffRemovesChartContextBeforeTheSession() = runBlocking {
        val time = AtomicLong(75 + HISTORY_WINDOW_SECONDS)
        withStore(time, { now -> HistorySnapshot.build(listOf(row(75)) + records, now) }) { store ->
            store.warm()
            val original = ready(store)
            val prepared = prepare(store, original)
            assertEquals(75L, prepared.overview.chart.start)
            assertTrue(store.handOff(prepared))

            time.incrementAndGet()
            assertSame(original, store.current())
            assertNull(store.takeOverview(original, prepared.overview.session.ref))
            assertEquals(100L, prepare(store, original).overview.chart.start)
        }
    }

    @Test
    fun nonDestructiveMutationKeepsReadyMountedRejectsStaleReadsAndHandoffsAndRefreshes() = runBlocking {
        val time = AtomicLong(220)
        val staleReadStarted = CountDownLatch(1)
        val releaseStaleRead = CountDownLatch(1)
        val reads = AtomicInteger()
        val observed = java.util.Collections.synchronizedList(mutableListOf<HistorySnapshotStore.State>())
        try {
            withStore(time, { now ->
                when (reads.incrementAndGet()) {
                    1 -> HistorySnapshot.build(records, now)
                    2 -> {
                        staleReadStarted.countDown()
                        check(releaseStaleRead.await(5, TimeUnit.SECONDS))
                        HistorySnapshot.build(records, now)
                    }
                    else -> HistorySnapshot.build(emptyList(), now)
                }
            }) { store ->
                store.warm()
                val original = ready(store)
                val collector = launch {
                    store.states.collect { observed.add(it) }
                }
                try {
                    val session = original.snapshot.sessions.single()
                    val prepared = prepare(store, original)
                    assertTrue(store.handOff(prepared))

                    store.beginMutation(clearVisible = false)
                    assertSame(original, store.current())
                    assertNull(store.takeOverview(original, session.ref))
                    assertFalse(store.handOff(prepared))
                    assertNull(store.chartInput(original, session))
                    store.finishMutation()
                    assertTrue(staleReadStarted.await(5, TimeUnit.SECONDS))

                    store.beginMutation(clearVisible = false)
                    assertSame(original, store.current())
                    assertFalse(store.handOff(prepared))
                    store.finishMutation()
                    releaseStaleRead.countDown()

                    val refreshed = withTimeout(5000) {
                        store.states.filterIsInstance<HistorySnapshotStore.State.Ready>().first { it !== original }
                    }
                    assertNull(refreshed.snapshot.resolve(session.ref))
                    assertEquals(3, reads.get())
                    assertTrue(observed.none { it is HistorySnapshotStore.State.Loading })
                } finally {
                    collector.cancel()
                }
            }
        } finally {
            releaseStaleRead.countDown()
        }
    }

    private fun prepare(store: HistorySnapshotStore, ready: HistorySnapshotStore.State.Ready): PreparedHistoryOverview {
        val session = ready.snapshot.sessions.single()
        val input = checkNotNull(store.chartInput(ready, session))
        return PreparedHistoryOverview(ready, session, HistoryOverview(session.summary(), ready.snapshot.chart(session, input)), input)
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
            block(HistorySnapshotStore(scope, time::get) { now -> HistoryData(read(now)) })
        } finally {
            scope.cancel()
        }
    }

    private fun row(time: Long, event: Int = 0) = BatteryStatsItem(
        time, "app", 3, 50, -2000, 30, 1, if (time >= 220) 1 else 0, event, 1
    )
}
