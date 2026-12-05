package app.echo.core.http

import app.echo.core.Clock

/**
 * Pauses requests to a site after it answers with a block or bot-check page (`lib/block-backoff.ts`).
 * The first pause is [FIRST_PAUSE_MS]; each repeated block doubles it, up to [MAX_PAUSE_MS]. A normal
 * answer resets it. This never tries to get past a block: it only stops asking for a while.
 */
public class BlockBackoff(private val clock: Clock = Clock.System) {
    private var blockedUntil = 0L
    private var pauseMs = FIRST_PAUSE_MS

    /** True while the site has asked us to stop. */
    @get:Synchronized
    public val isPaused: Boolean get() = clock.now() < blockedUntil

    /** When the current pause ends (epoch ms), or 0. */
    @get:Synchronized
    public val pausedUntil: Long get() = blockedUntil

    /** Record a block: pause, and make the next pause longer. */
    @Synchronized
    public fun block() {
        blockedUntil = clock.now() + pauseMs
        pauseMs = minOf(pauseMs * 2, MAX_PAUSE_MS)
    }

    /** A normal answer came back: the next block starts from the first pause again. */
    @Synchronized
    public fun reset() {
        pauseMs = FIRST_PAUSE_MS
    }

    public companion object {
        public const val FIRST_PAUSE_MS: Long = 15 * 60_000L
        public const val MAX_PAUSE_MS: Long = 2 * 60 * 60_000L
    }
}
