package app.echo.source.hanime

import app.echo.core.Clock
import app.echo.core.Limits
import app.echo.core.SourceError
import app.echo.core.http.BlockBackoff
import app.echo.core.http.Cloudflare
import app.echo.core.http.EchoHttp
import app.echo.core.http.HostLane
import app.echo.core.http.get
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/**
 * Downloads hanime's catalog, and reads a title's page and the Browse page (`extension/hanime/hanime.client.ts`).
 * Only those addresses (and the home page, to find a moved catalog) are ever requested, never with a query string: a
 * query string skips Cloudflare's cache. Pages are read one at a time with a gap between them. A block or bot-check
 * answer pauses requests for a while. It never tries to get past a block.
 *
 * gzip is asked for and unzipped by OkHttp. The daily sitemap check of the Node server (it only writes a log line) is
 * not done on the phone.
 */
public class HanimeClient(
    http: OkHttpClient,
    pageGapMs: Long = Limits.HANIME_PAGE_GAP_MS,
    clock: Clock = Clock.System,
) {
    private val http = EchoHttp.source(http, Limits.HANIME_CONNECT_TIMEOUT_MS, Limits.HANIME_RESPONSE_TIMEOUT_MS)
    private val backoff = BlockBackoff(clock)
    private val lane = HostLane(pageGapMs, clock)

    public val isPaused: Boolean get() = backoff.isPaused

    /** The catalog answer's text. 404 throws [SourceError.NotFound] so the caller can look for a new address. */
    public suspend fun catalog(url: String = HanimeConstants.CATALOG_URL): String {
        if (!isCatalogAddress(url)) throw SourceError.BadRequest("This address is not hanime’s catalog.")
        return get(url, "application/json")
    }

    /** A title's page (`/videos/hentai/{slug}`): the storyboard, length, badges and other names. */
    public suspend fun titlePage(slug: String): String {
        if (!SLUG.matches(slug)) throw SourceError.BadRequest("This is not a title.")
        return page("${HanimeConstants.SITE}/videos/hentai/$slug")
    }

    /** The Browse page: the tags' pictures and descriptions. */
    public suspend fun browsePage(): String = page("${HanimeConstants.SITE}/browse")

    private suspend fun page(url: String): String = lane.run { get(url, "text/html") }

    /** The catalog address the home page names now (`window.AppConfig.search_hvs_url`), if it's allowed. */
    public suspend fun discoverCatalogUrl(): String? {
        val html = get("${HanimeConstants.SITE}/", "text/html")
        val url = SEARCH_HVS_URL.find(html)?.groupValues?.get(1)?.replace("\\/", "/")
        return url?.takeIf(::isCatalogAddress)
    }

    private suspend fun get(url: String, accept: String): String {
        if (backoff.isPaused) throw SourceError.Busy(BUSY)
        val res = http.get(url.toHttpUrl(), mapOf("User-Agent" to EchoHttp.APP_USER_AGENT, "Accept" to accept))
        if (Cloudflare.isBlocked(res, Cloudflare.CHALLENGE_OR_ATTENTION, checkHeader = true, scanChars = SCAN_CHARS)) {
            backoff.block()
            throw SourceError.Busy(BUSY)
        }
        if (res.status == 404) throw SourceError.NotFound()
        if (res.status != 200) throw SourceError.Upstream(502, "hanime returned ${res.status}")
        backoff.reset()
        return res.body
    }

    public companion object {
        private const val BUSY = "hanime is limiting requests right now. Echo keeps its copy and tries again later."
        private const val SCAN_CHARS = 4000
        private val SLUG = Regex("^[a-z0-9][a-z0-9-]{0,199}$")
        private val SEARCH_HVS_URL = Regex("\"search_hvs_url\"\\s*:\\s*\"([^\"]+)\"")
        private val CATALOG_PATH = Regex("^/api/v\\d+/search_hvs$")

        /** The catalog may only be read from an https address on an allowed host, without a query string. */
        public fun isCatalogAddress(address: String): Boolean {
            val url = address.toHttpUrlOrNull() ?: return false
            return url.scheme == "https" &&
                url.host in HanimeConstants.CATALOG_HOSTS &&
                url.encodedQuery == null && '?' !in address &&
                url.encodedFragment == null && '#' !in address &&
                CATALOG_PATH.matches(url.encodedPath)
        }
    }
}
