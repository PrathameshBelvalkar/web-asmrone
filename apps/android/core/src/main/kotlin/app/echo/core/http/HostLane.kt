package app.echo.core.http

import app.echo.core.Clock
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One site's request lane: one request at a time (FIFO, like `lib/mutex.ts`) and at least [gapMs]
 * between the starts of two requests, as every Node client does with its `gate` and `lastAt`.
 *
 * ```kotlin
 * lane.withLock {
 *     cache.get(key, ttl)?.let { return@withLock it }   // checked again inside the lock, no wait
 *     if (backoff.isPaused) throw SourceError.Busy(BUSY)
 *     awaitGap()                                          // waits, then stamps the start
 *     http.fetch(request)
 * }
 * ```
 */
public class HostLane(private val gapMs: Long, private val clock: Clock = Clock.System) {
    private val mutex = Mutex()
    private var lastAt = Long.MIN_VALUE

    public suspend fun <T> withLock(block: suspend Turn.() -> T): T = mutex.withLock { Turn().block() }

    /** Shorthand: wait for the gap, then run [block]. */
    public suspend fun <T> run(block: suspend () -> T): T = withLock {
        awaitGap()
        block()
    }

    public inner class Turn internal constructor() {
        /** Waits until [gapMs] has passed since the previous request started, then marks this one's start. */
        public suspend fun awaitGap() {
            if (lastAt != Long.MIN_VALUE) {
                val wait = lastAt + gapMs - clock.now()
                if (wait > 0) delay(wait)
            }
            lastAt = clock.now()
        }
    }
}
