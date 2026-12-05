package app.echo.source.jasmr

import app.echo.core.Clock
import app.echo.core.SourceError
import app.echo.core.cache.TtlCache
import app.echo.core.http.HostLane
import app.echo.core.http.get
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/**
 * Fetches japaneseasmr.com pages as HTML (`extension/jasmr/api/jasmr.client.ts`). Requests run one at a time with at
 * least [crawlDelayMs] between them (robots.txt's `Crawl-delay`), and pages are cached. A Cloudflare bot check is
 * reported as an error; the client never tries to get around it.
 */
public class JasmrClient(
    private val http: OkHttpClient,
    crawlDelayMs: Long,
    private val cacheTtlMs: Long,
    clock: Clock = Clock.System,
) {
    private val lane = HostLane(crawlDelayMs, clock)
    private val cache = TtlCache<String, String>(300, clock)

    /** HTML of a site path such as `/` or `/page/2/`. [cacheTtlMs] keeps this page longer (slow-changing index pages). */
    public suspend fun page(path: String, cacheTtlMs: Long = this.cacheTtlMs): String {
        val url = JasmrIds.SITE.toHttpUrl().resolve(path) ?: throw SourceError.BadRequest("Not a page address: $path")
        val key = url.toString()
        cache.get(key, cacheTtlMs)?.let { return it }
        return lane.withLock {
            // Another request may have filled the cache while this one waited.
            cache.get(key, cacheTtlMs)?.let { return@withLock it }
            awaitGap()
            val res = http.get(url, mapOf("User-Agent" to JasmrIds.USER_AGENT, "Accept" to "text/html"))
            if ((res.status == 403 || res.status == 503) && CHALLENGE.containsMatchIn(res.body)) {
                throw SourceError.Busy("japaneseasmr.com is showing a bot check. Try again later.")
            }
            if (res.status != 200) throw SourceError.Upstream(res.status, "japaneseasmr.com returned ${res.status}")
            cache.put(key, res.body)
            res.body
        }
    }

    private companion object {
        val CHALLENGE = Regex("cdn-cgi/challenge-platform|Just a moment")
    }
}
