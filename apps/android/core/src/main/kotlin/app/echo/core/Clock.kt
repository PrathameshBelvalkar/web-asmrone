package app.echo.core

/**
 * Wall-clock milliseconds, injectable so TTLs, gaps and back-off can be tested without sleeping
 * (`lib/clock.ts`). In coroutine tests pass `Clock { testScheduler.currentTime }`: waits use `delay`,
 * so virtual time and the clock move together.
 */
public fun interface Clock {
    public fun now(): Long

    public companion object {
        public val System: Clock = Clock { java.lang.System.currentTimeMillis() }
    }
}
