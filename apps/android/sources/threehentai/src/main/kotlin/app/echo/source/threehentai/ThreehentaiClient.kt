package app.echo.source.threehentai

import app.echo.core.Clock
import app.echo.core.SourceError
import app.echo.core.cache.TtlCache
import app.echo.core.http.BlockBackoff
import app.echo.core.http.Cloudflare
import app.echo.core.http.EchoHttp
import app.echo.core.http.HostLane
import app.echo.core.http.get
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** How long each kind of page is kept, and the gap between two requests to the site. */
public data class ThreehentaiTimes(val gapMs: Long, val listingTtlMs: Long, val galleryTtlMs: Long, val indexTtlMs: Long)

/**
 * HTML client for 3hentai.to (`extension/threehentai/api/threehentai.client.ts`). Requests run one at a time with a gap
 * between them, pages are cached, and a block or bot-check answer pauses requests for a while. It never tries to get
 * past a block.
 */
public class ThreehentaiClient(
    private val http: OkHttpClient,
    private val times: ThreehentaiTimes,
    clock: Clock = Clock.System,
) {
    private val lane = HostLane(times.gapMs, clock)
    private val cache = TtlCache<String, String>(500, clock)
    private val backoff = BlockBackoff(clock)

    /** The HTML of an address on the site. Throws for addresses outside the allow-list, before any request. */
    public suspend fun page(address: String): String {
        val url = SITE.toHttpUrl().resolve(address)
        if (url == null || !isAllowedAddress(url)) throw SourceError.BadRequest("This address is not part of the catalogue.")
        val key = url.toString()
        val ttl = ttlFor(url)
        cache.get(key, ttl)?.let { return it }
        return lane.withLock {
            cache.get(key, ttl)?.let { return@withLock it }
            if (backoff.isPaused) throw SourceError.Busy(BUSY)
            awaitGap()
            val res = http.get(url, mapOf("User-Agent" to EchoHttp.APP_USER_AGENT, "Accept" to "text/html"))
            if (Cloudflare.isBlocked(res, Cloudflare.PLATFORM_OR_JUST_A_MOMENT, checkHeader = false)) {
                backoff.block()
                throw SourceError.Busy(BUSY)
            }
            if (res.status == 404) throw SourceError.NotFound()
            if (res.status != 200) throw SourceError.Upstream(res.status, "3hentai.to returned ${res.status}")
            backoff.reset()
            cache.put(key, res.body)
            res.body
        }
    }

    private fun ttlFor(url: HttpUrl): Long = when {
        url.encodedPath.startsWith("/d/") -> times.galleryTtlMs
        INDEX_PATH.matches(url.encodedPath) -> times.indexTtlMs
        else -> times.listingTtlMs
    }

    public companion object {
        public const val SITE: String = "https://3hentai.to"
        private const val BUSY = "3hentai.to is limiting requests right now. Try again later."

        private val PATH_OK = Regex(
            "^/(?:kai/?|search/?|d/\\d+/(?:\\d+/)?|(?:tag|artist|character|parody|group|language|category)/[^/?#.][^/?#]*/?|" +
                "(?:tags|artists|characters|parodies|groups)/?)$",
            RegexOption.IGNORE_CASE,
        )
        private val INDEX_PATH = Regex("^/(?:tags|artists|characters|parodies|groups)/?$")
        private val SORTS = setOf("popular", "popular-24h", "popular-7d")
        private val PAGE = Regex("^\\d{1,6}$")
        private val LETTER = Regex("^(?:[a-z]|#)$")

        /**
         * Only these addresses are ever requested: listings, search, galleries, reader pages and the A–Z indexes, with
         * their paging, sort and letter options. Anything else (the site's internal /api, login, comments) is refused
         * before a request is made.
         */
        public fun isAllowedAddress(url: HttpUrl): Boolean {
            if (url.scheme != "https" || url.host != "3hentai.to" || url.port != 443) return false
            if (!PATH_OK.matches(url.encodedPath) || ".." in url.encodedPath) return false
            for (i in 0 until url.querySize) {
                val key = url.queryParameterName(i)
                val value = url.queryParameterValue(i).orEmpty()
                val ok = when (key) {
                    "page" -> PAGE.matches(value)
                    "sort" -> value in SORTS
                    "letter" -> LETTER.matches(value)
                    "q" -> url.encodedPath.startsWith("/search")
                    else -> false
                }
                if (!ok) return false
            }
            return true
        }
    }
}
