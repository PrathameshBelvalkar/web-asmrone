package app.echo.source.hasmr

import app.echo.core.Clock
import app.echo.core.SourceError
import app.echo.core.cache.TtlCache
import app.echo.core.http.BlockBackoff
import app.echo.core.http.Cloudflare
import app.echo.core.http.EchoHttp
import app.echo.core.http.HostLane
import app.echo.core.http.get
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/**
 * HTML client for hentaiasmr.moe (`extension/hasmr/api/hasmr.client.ts`). Requests run one at a time with a gap
 * between them, pages are cached, and a block or bot-check answer pauses requests for a while. It never tries to get
 * past a block.
 */
public class HasmrClient(
    private val http: OkHttpClient,
    gapMs: Long,
    private val cacheTtlMs: Long,
    private val clock: Clock = Clock.System,
) {
    private val lane = HostLane(gapMs, clock)
    private val cache = TtlCache<String, String>(300, clock)
    private val backoff = BlockBackoff(clock)

    /** The HTML of an address on the site. Throws for addresses outside the allow-list, before any request. */
    public suspend fun page(address: String): String {
        val url = HasmrIds.resolve(HasmrIds.SITE, address)
        if (url == null || !isAllowedAddress(url)) throw SourceError.BadRequest("This address is not part of the catalogue.")
        val key = url.toString()
        cache.get(key, cacheTtlMs)?.let { return it }
        return lane.withLock {
            cache.get(key, cacheTtlMs)?.let { return@withLock it }
            if (backoff.isPaused) throw SourceError.Busy(BUSY)
            awaitGap()
            val res = http.get(url, mapOf("User-Agent" to EchoHttp.APP_USER_AGENT, "Accept" to "text/html"))
            if (Cloudflare.isBlocked(res, Cloudflare.PLATFORM_OR_JUST_A_MOMENT, checkHeader = false)) {
                backoff.block()
                throw SourceError.Busy(BUSY)
            }
            if (res.status != 200) throw SourceError.Upstream(res.status, "hentaiasmr.moe returned ${res.status}")
            backoff.reset()
            cache.put(key, res.body)
            res.body
        }
    }

    /** A subtitle file, on one of the site's own servers (open, like its audio). */
    public suspend fun captions(address: String): String {
        val url = address.toHttpUrlOrNull()?.takeIf { isCaptions(it) } ?: throw SourceError.BadRequest("These are not the site's subtitles.")
        val key = url.toString()
        cache.get(key, cacheTtlMs)?.let { return it }
        val res = http.get(url, mapOf("User-Agent" to EchoHttp.APP_USER_AGENT, "Referer" to "${HasmrIds.SITE}/"))
        if (res.status != 200) throw SourceError.Upstream(res.status, "hentaiasmr.moe returned ${res.status}")
        cache.put(key, res.body)
        return res.body
    }

    public companion object {
        private fun isCaptions(url: HttpUrl): Boolean = url.scheme == "https" && url.port == 443 &&
            url.host.endsWith(".hentaiasmr.moe") && url.encodedPath.startsWith("/subs/") && url.encodedPath.endsWith(".vtt")

        private const val BUSY = "hentaiasmr.moe is limiting requests right now. Try again later."

        private val PATH_OK = Regex(
            "^/(?:page/\\d+/?|rj\\d+(?:-[^/]*)?\\.html|(?:category|tag|actor)/[^/]+/?(?:page/\\d+/?)?|tags/?|voice-actors/?|" +
                "%E4%BB%8A%E9%80%B1%E4%BA%BA%E6%B0%97%E3%81%AE/?)?$",
            RegexOption.IGNORE_CASE,
        )
        private val HONEYPOT = Regex("honeypot", RegexOption.IGNORE_CASE)
        private val FILTERS = setOf("latest", "popular", "most-viewed", "random")

        /**
         * Only these addresses are ever requested: listings, work pages, tags, actors and search. Anything else
         * (including the site's hidden "honeypot" pages) is refused before a request is made.
         */
        public fun isAllowedAddress(url: HttpUrl): Boolean {
            if (url.scheme != "https" || url.host != "hentaiasmr.moe" || url.port != 443) return false
            if (HONEYPOT.containsMatchIn(url.encodedPath)) return false
            if (!PATH_OK.matches(url.encodedPath)) return false
            for (i in 0 until url.querySize) {
                val key = url.queryParameterName(i)
                val value = url.queryParameterValue(i)
                if (key == "filter" && value in FILTERS) continue
                if (key == "s" || key == "page") continue
                return false
            }
            return true
        }
    }
}
