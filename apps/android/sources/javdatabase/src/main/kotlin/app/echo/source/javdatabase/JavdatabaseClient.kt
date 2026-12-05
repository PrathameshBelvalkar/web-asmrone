package app.echo.source.javdatabase

import app.echo.core.Clock
import app.echo.core.SourceError
import app.echo.core.cache.TtlCache
import app.echo.core.http.BlockBackoff
import app.echo.core.http.Cloudflare
import app.echo.core.http.EchoHttp
import app.echo.core.http.HostLane
import app.echo.core.http.get
import app.echo.core.model.jav.JavIdolFacet
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** The gap between two requests to the site, and how long each kind of page is kept. */
public data class JavdatabaseTimes(val gapMs: Long, val listingTtlMs: Long, val detailTtlMs: Long, val staticTtlMs: Long)

/**
 * HTML client for javdatabase.com (`extension/javdatabase/api/javdatabase.client.ts`). Requests run one at a time with
 * a gap between them, pages are cached, and a block or bot-check answer pauses requests for a while. It never tries to
 * get past a block.
 */
public class JavdatabaseClient(
    private val http: OkHttpClient,
    private val times: JavdatabaseTimes,
    clock: Clock = Clock.System,
) {
    private val lane = HostLane(times.gapMs, clock)
    private val cache = TtlCache<String, String>(500, clock)
    private val backoff = BlockBackoff(clock)

    /** The HTML of an address on the site. Throws for addresses outside the allow-list, before any request. */
    public suspend fun page(address: String): String {
        val url = SITE_URL.resolve(address)
        if (url == null || !isAllowedAddress(url)) throw SourceError.BadRequest("This address is not part of the catalogue.")
        val key = url.toString()
        val ttl = ttlFor(url)
        cache.get(key, ttl)?.let { return it }
        return lane.withLock {
            cache.get(key, ttl)?.let { return@withLock it }
            if (backoff.isPaused) throw SourceError.Busy(BUSY)
            awaitGap()
            val res = http.get(url, mapOf("User-Agent" to EchoHttp.APP_USER_AGENT, "Accept" to "text/html"))
            // Every page loads Cloudflare's background bot script and movie pages load Turnstile for the comment
            // form, so those alone don't mean a block (docs/JAV.md §3.10).
            if (Cloudflare.isBlocked(res, Cloudflare.CHALLENGE_PAGE)) {
                backoff.block()
                throw SourceError.Busy(BUSY)
            }
            if (res.status == 404) throw SourceError.NotFound()
            if (res.status != 200) throw SourceError.Upstream(res.status, "javdatabase.com returned ${res.status}")
            backoff.reset()
            cache.put(key, res.body)
            res.body
        }
    }

    private fun ttlFor(url: HttpUrl): Long {
        val path = url.encodedPath
        return when {
            path == "/genres/" || DATED.containsMatchIn(path) -> times.staticTtlMs
            DETAIL.matches(path) -> times.detailTtlMs
            else -> times.listingTtlMs
        }
    }

    public companion object {
        public const val SITE: String = JavdatabaseConstants.SITE
        private val SITE_URL = SITE.toHttpUrl()
        private const val BUSY = "javdatabase.com is limiting requests right now. Try again later."

        private const val SLUG = "[a-z0-9][a-z0-9%._-]*"
        private const val PAGE = "(?:page/[0-9]{1,6}/)?"
        private val PATH_OK = Regex(
            "^(?:" + listOf(
                "/$PAGE",
                "/blog/",
                "/category/$SLUG/$PAGE",
                "/[0-9]{4}/[0-9]{2}/[0-9]{2}/$SLUG/",
                "/(?:movies|uncensored|idols)/$PAGE",
                "/(?:movies|uncensored|idols)/$SLUG/",
                "/genres/",
                "/(?:genres|studios|directors)/$SLUG/$PAGE",
            ).joinToString("|") + ")$",
            RegexOption.IGNORE_CASE,
        )
        private val NUMBER = Regex("^[0-9]{1,6}$")
        private val RANGE = Regex("^[0-9]{4}\\.00,[0-9]{4}\\.00$")
        private val POST_TYPES = setOf("movies,uncensored", "movies", "uncensored", "idols")
        private val SORTS = setOf("oldest", "top_rated", "most_favorited", "newest")
        private val ROOT = Regex("^/(?:page/[0-9]+/)?$")
        private val IDOLS = Regex("^/idols/(?:page/[0-9]+/)?$")
        private val IDOL = Regex("^/idols/[^/]+/$")
        private val DATED = Regex("^/[0-9]{4}/")
        private val DETAIL = Regex("^/(?:movies|uncensored|idols)/(?!page/)[^/]+/$")
        private val FACETS = JavIdolFacet.entries.associateBy { it.id }

        /**
         * Only these addresses are ever requested: the blog and its posts, the movie, idol, genre, studio and director
         * pages, and search, with their paging, sort and idol filter options, and an idol page's Featured Actress
         * filter. Anything else (the REST API, admin-ajax, login, comments, favourites) is refused before a request.
         */
        public fun isAllowedAddress(url: HttpUrl): Boolean {
            if (url.scheme != SITE_URL.scheme || url.host != SITE_URL.host || url.port != SITE_URL.port) return false
            val path = url.encodedPath
            if (!PATH_OK.matches(path) || ".." in path) return false
            // Search lives at the site root (`/?s=…`, `/page/2/?s=…`); the root is allowed for nothing else.
            val isRoot = ROOT.matches(path)
            val isIdols = IDOLS.matches(path)
            val isIdol = !isIdols && IDOL.matches(path)
            val names = (0 until url.querySize).map { url.queryParameterName(it) }
            if (isRoot && "s" !in names) return false
            for (i in 0 until url.querySize) {
                val key = url.queryParameterName(i)
                val value = url.queryParameterValue(i).orEmpty()
                val ok = when {
                    key == "s" && isRoot && value.length <= 200 -> true
                    key == "post_type" && isRoot && value in POST_TYPES -> true
                    (key == "paged" || key == "ipage") && NUMBER.matches(value) -> true
                    key == "_sort_" && value in SORTS -> true
                    isIdols && key.startsWith("_") && isAllowedFacet(key.drop(1), value) -> true
                    isIdols && key == "_debut_year" && RANGE.matches(value) -> true
                    isIdol && key == "_genre" && value == JavdatabaseConstants.SOLO_GENRE -> true
                    else -> false
                }
                if (!ok) return false
            }
            return true
        }

        private fun isAllowedFacet(name: String, value: String): Boolean {
            val facet = FACETS[name] ?: return false
            return value.split(',').all { it in facet.values }
        }
    }
}
