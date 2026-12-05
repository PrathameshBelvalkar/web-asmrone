package app.echo.source.hentaibros

import app.echo.core.Clock
import app.echo.core.Limits
import app.echo.core.SourceError
import app.echo.core.html.rawText
import app.echo.core.model.EchoJson
import app.echo.core.http.BlockBackoff
import app.echo.core.http.Cloudflare
import app.echo.core.http.EchoHttp
import app.echo.core.http.HostLane
import app.echo.core.http.get
import app.echo.core.text.JsText
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import org.jsoup.Jsoup

/** hentaibros.net: where a Hanime title's video plays from (docs/HANIME.md §12; `extension/hentaibros/constants.ts`). */
public object HentaibrosConstants {
    public const val SITE: String = "https://hentaibros.net"
    public const val SITEMAP_INDEX: String = "$SITE/sitemap_index.xml"

    /** An episode page's slug: lower-case words and dashes (`can-can-bunny-episode-2`). */
    public val POST_SLUG: Regex = Regex("^[a-z0-9][a-z0-9-]{0,199}$")

    public fun postUrl(slug: String): String = "$SITE/$slug/"
}

/** The page's heading and the MP4 (or HLS) its player plays, with spaces and other unsafe characters escaped. */
@Serializable
public data class EpisodeVideo(val title: String, val file: String)

/** hentaibros.net's sitemaps and episode pages (`extension/hentaibros/parsers.ts`). */
public object HentaibrosParsers {
    private val LOC = Regex("<loc>\\s*([^<\\s]+)\\s*</loc>")
    private val POST_SITEMAP = Regex("^https://hentaibros\\.net/post-sitemap\\d*\\.xml$")
    private val VIDEO_PATH = Regex("\\.(mp4|m3u8)$", RegexOption.IGNORE_CASE)

    /** The post sitemaps (`post-sitemap.xml`, `post-sitemap2.xml`, …) the sitemap index lists. */
    public fun postSitemapsOf(indexXml: String): List<String> =
        LOC.findAll(indexXml).map { it.groupValues[1] }.filter { POST_SITEMAP.matches(it) }.toList()

    /** The post slugs a post sitemap lists; the home page and anything not a plain slug are left out. */
    public fun postSlugsOf(sitemapXml: String): List<String> {
        val prefix = "${HentaibrosConstants.SITE}/"
        return LOC.findAll(sitemapXml).map { it.groupValues[1] }
            .filter { it.startsWith(prefix) }
            .map { it.removePrefix(prefix).removeSuffix("/") }
            .filter { HentaibrosConstants.POST_SLUG.matches(it) }
            .toList()
    }

    /**
     * The player's video. The page's FV Player box carries it as JSON in `data-item`:
     * `{"sources":[{"src":"https://cdn.vintageporno.stream/Can%20Can%20Bunny%2002%20Sub.mp4",…}]}`. Only an https
     * MP4 or HLS address is taken. Null when the page has no player.
     */
    public fun episodeVideoOf(html: String): EpisodeVideo? {
        val doc = Jsoup.parse(html)
        val h1: org.jsoup.nodes.Element? = doc.selectFirst("h1")
        val title = h1?.let { JsText.collapse(it.rawText()) }.orEmpty()
        for (el in doc.select("[data-item]")) {
            val item = try {
                EchoJson.parseToJsonElement(el.attr("data-item")) as? JsonObject
            } catch (e: Exception) {
                null
            } ?: continue
            val sources = item["sources"] as? JsonArray ?: continue
            for (source in sources) {
                val src = ((source as? JsonObject)?.get("src") as? JsonPrimitive)?.takeIf { it.isString }?.content
                val file = videoAddress(src)
                if (file != null) return EpisodeVideo(title, file)
            }
        }
        return null
    }

    /** `new URL(src)` escapes the spaces some addresses have (`/1Ldk 08 Sub.mp4`). */
    private fun videoAddress(src: String?): String? {
        val url = src?.trim()?.toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" || !VIDEO_PATH.containsMatchIn(url.encodedPath)) return null
        return url.toString()
    }
}

/**
 * Reads hentaibros.net's post sitemaps and episode pages (`hentaibros.client.ts`), one request at a time with a gap,
 * with the app's own user agent. robots.txt allows everything. A block or bot check pauses requests for a while; it
 * never tries to get past one.
 */
public class HentaibrosClient(
    http: OkHttpClient,
    gapMs: Long = Limits.HENTAIBROS_GAP_MS,
    clock: Clock = Clock.System,
) {
    private val http = EchoHttp.source(http, Limits.HENTAIBROS_CONNECT_TIMEOUT_MS, Limits.HENTAIBROS_RESPONSE_TIMEOUT_MS)
    private val backoff = BlockBackoff(clock)
    private val lane = HostLane(gapMs, clock)

    public val isPaused: Boolean get() = backoff.isPaused

    /** Every post slug, from the sitemap index's post sitemaps. */
    public suspend fun postSlugs(): List<String> {
        val sitemaps = HentaibrosParsers.postSitemapsOf(get(HentaibrosConstants.SITEMAP_INDEX))
        if (sitemaps.isEmpty()) throw SourceError.Upstream(502, "hentaibros.net listed no posts.")
        val slugs = LinkedHashSet<String>()
        for (url in sitemaps) slugs += HentaibrosParsers.postSlugsOf(get(url))
        return slugs.toList()
    }

    /** An episode page. */
    public suspend fun episodePage(slug: String): String {
        if (!HentaibrosConstants.POST_SLUG.matches(slug)) throw SourceError.BadRequest("This is not an episode.")
        return get(HentaibrosConstants.postUrl(slug))
    }

    private suspend fun get(url: String): String = lane.withLock {
        if (backoff.isPaused) throw SourceError.Busy(BUSY)
        awaitGap()
        val res = http.get(url.toHttpUrl(), mapOf("User-Agent" to EchoHttp.APP_USER_AGENT, "Accept" to "text/html,application/xml"))
        if (Cloudflare.isBlocked(res, Cloudflare.CHALLENGE_ATTENTION_OR_VERIFY, checkHeader = true, scanChars = SCAN_CHARS)) {
            backoff.block()
            throw SourceError.Busy(BUSY)
        }
        if (res.status == 404) throw SourceError.NotFound()
        if (res.status != 200) throw SourceError.Upstream(502, "hentaibros.net returned ${res.status}")
        backoff.reset()
        res.body
    }

    private companion object {
        const val BUSY = "hentaibros.net is limiting requests right now. Try again later."
        const val SCAN_CHARS = 4000
    }
}
