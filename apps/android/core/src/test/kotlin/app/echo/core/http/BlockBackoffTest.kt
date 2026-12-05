package app.echo.core.http

import app.echo.core.Clock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BlockBackoffTest {
    private var now = 0L
    private val backoff = BlockBackoff(Clock { now })
    private val minute = 60_000L

    /** Blocks, then returns how long the pause lasted. */
    private fun pauseAfterBlock(): Long {
        backoff.block()
        return backoff.pausedUntil - now
    }

    @Test
    fun `is not paused until a block`() {
        assertFalse(backoff.isPaused)
    }

    @Test
    fun `pauses 15 minutes, doubling each repeated block up to 2 hours`() {
        val pauses = (1..6).map { pauseAfterBlock().also { now = backoff.pausedUntil } }
        assertEquals(listOf(15, 30, 60, 120, 120, 120).map { it * minute }, pauses)
    }

    @Test
    fun `is paused until the pause ends`() {
        backoff.block()
        now += 15 * minute - 1
        assertTrue(backoff.isPaused)
        now += 1
        assertFalse(backoff.isPaused)
    }

    @Test
    fun `a normal answer starts the next block from 15 minutes again`() {
        pauseAfterBlock()
        pauseAfterBlock()
        backoff.reset()
        assertEquals(15 * minute, pauseAfterBlock())
    }
}
