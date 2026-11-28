package app.echo.core.http

import app.echo.core.Clock
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class HostLaneTest {
    // Ported from tests/unit/stores.test.ts › Mutex.
    @Test
    fun `runs turns one at a time, in order`() = runTest {
        val lane = HostLane(0, Clock { testScheduler.currentTime })
        val order = mutableListOf<String>()
        fun task(name: String, ms: Long) = async {
            lane.withLock {
                order += "start $name"
                delay(ms)
                order += "end $name"
            }
        }
        listOf(task("a", 20), task("b", 1)).awaitAll()
        assertEquals(listOf("start a", "end a", "start b", "end b"), order)
    }

    @Test
    fun `keeps running after a turn fails`() = runTest {
        val lane = HostLane(0, Clock { testScheduler.currentTime })
        assertFailsWith<IllegalStateException> { lane.run { error("boom") } }
        assertEquals(42, lane.run { 42 })
    }

    @Test
    fun `starts requests at least the gap apart, first one at once`() = runTest {
        val lane = HostLane(3_000, Clock { testScheduler.currentTime })
        val starts = mutableListOf<Long>()
        (1..3).map { async { lane.run { starts += testScheduler.currentTime } } }.awaitAll()
        assertEquals(listOf(0L, 3_000L, 6_000L), starts)
    }

    @Test
    fun `waits only for what is left of the gap`() = runTest {
        val lane = HostLane(1_000, Clock { testScheduler.currentTime })
        lane.run { }
        delay(700)
        lane.run { assertEquals(1_000L, testScheduler.currentTime) }
        delay(5_000)
        lane.run { assertEquals(6_000L, testScheduler.currentTime) } // gap long past: no wait
    }

    @Test
    fun `a turn that answers from cache does not wait or count as a request`() = runTest {
        val lane = HostLane(1_000, Clock { testScheduler.currentTime })
        lane.run { }
        lane.withLock { } // cache hit inside the lock: no awaitGap()
        assertEquals(0L, testScheduler.currentTime)
        lane.run { assertEquals(1_000L, testScheduler.currentTime) }
    }
}
