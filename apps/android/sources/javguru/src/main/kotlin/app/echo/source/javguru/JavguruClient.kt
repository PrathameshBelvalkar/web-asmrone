package app.echo.source.javguru

import app.echo.core.Clock
import app.echo.core.Limits
import app.echo.core.SourceError
import app.echo.core.http.BlockBackoff
import app.echo.core.http.Cloudflare
import app.echo.core.http.EchoHttp
import app.echo.core.http.HostLane
import app.echo.core.http.HttpResponse
import app.echo.core.http.get
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/** The gap between two requests to jav.guru, and between two to the embed host. */
public data class JavguruTimes(val siteGapMs: Long, val embedGapMs: Long)

/**
 * Client for jav.guru and its STREAM SB embed host (`extension/javguru/javguru.client.ts`). It finds posts through the
 * REST API (the site's `/?s=` search is rate-limited), reads posts, reads one gateway redirect when needed, and reads
 * embed pages. Requests are spaced out, nothing is retried, and a block or bot check pauses all requests to that site.
 * It never tries to get past a block. Redirects are not followed: the gateway's answer is the redirect itself.
 */
public class JavguruClient(
    http: OkHttpClient,
    times: JavguruTimes = DEFAULT_TIMES,
    clock: Clock = Clock.System,
) {
    private val http = EchoHttp.source(http, Limits.JAVGURU_CONNECT_TIMEOUT_MS, Limits.JAVGURU_RESPONSE_TIMEOUT_MS, followRedirects = false)
    private val site = Lane(times.siteGapMs, clock)
    private val embedLane = Lane(times.embedGapMs, clock)

    /** One site's request lane: one request at a time, a gap between them, and a pause after a block. */
    private class Lane(gapMs: Long, clock: Clock) {
        private val lane = HostLane(gapMs, clock)
        private val backoff = BlockBackoff(clock)

        suspend fun run(send: suspend () -> HttpResponse): HttpResponse = lane.withLock {
            if (backoff.isPaused) throw SourceError.Busy(BUSY)
            awaitGap()
            val res = send()
            if (Cloudflare.isBlocked(res, Cloudflare.CHALLENGE_PAGE)) {
                backoff.block()
                throw SourceError.Busy(BUSY)
            }
            backoff.reset()
            res
        }
    }

    /** The REST API's post search for a DVD ID: id, link and title of up to 10 posts. */
    public suspend fun search(dvdId: String): JsonElement {
        val url = SITE_URL.newBuilder().encodedPath("/wp-json/wp/v2/posts")
            .addQueryParameter("search", dvdId)
            .addQueryParameter("_fields", "id,link,title")
            .addQueryParameter("per_page", "10")
            .build()
        val res = site.run { get(url, "application/json") }
        if (res.status != 200) throw SourceError.Upstream(res.status, "jav.guru returned ${res.status}")
        return try {
            Json.parseToJsonElement(res.body)
        } catch (e: SerializationException) {
            throw SourceError.Upstream(502, "jav.guru search did not answer with JSON")
        }
    }

    /** A post's HTML. Only `/{id}/{slug}/` addresses on the site are read. */
    public suspend fun post(address: String): String {
        val url = address.toHttpUrlOrNull()
        if (url == null || !JavguruParsers.isSite(url) || !JavguruParsers.POST_PATH.matches(url.encodedPath) || url.encodedQuery != null) {
            throw SourceError.BadRequest("This address is not a jav.guru post.")
        }
        val res = site.run { get(url, "text/html") }
        if (res.status == 404 || res.status in 300..399) throw SourceError.NotFound()
        if (res.status != 200) throw SourceError.Upstream(res.status, "jav.guru returned ${res.status}")
        return res.body
    }

    /**
     * Where the gateway sends a STREAM SB token (`/searcho/?xr={value}`): the embed address, or null when it doesn't
     * answer with an embed. robots.txt disallows `/searcho/`, so the service calls this only when the known embed host
     * has stopped working.
     */
    public suspend fun gateway(value: String): HttpUrl? {
        if (!GATEWAY_VALUE.matches(value)) throw SourceError.BadRequest("Not a gateway value.")
        val url = SITE_URL.newBuilder().encodedPath("/searcho/").addQueryParameter("xr", value).build()
        val res = site.run { get(url, "text/html") }
        val location = res.header("location")
        if (res.status !in 300..399 || location == null) return null
        val target = url.resolve(location) ?: return null
        return target.takeIf { it.scheme == "https" && EMBED_PATH.matches(it.encodedPath) }
    }

    /** An embed page, asked for with the site as Referer (without it the host leaves the player out). */
    public suspend fun embed(url: HttpUrl): Pair<Int, String> {
        if (url.scheme != "https" || !EMBED_PATH.matches(url.encodedPath)) throw SourceError.BadRequest("Not an embed address.")
        val res = embedLane.run { get(url, "text/html", referer = "${JavguruParsers.SITE}/") }
        return res.status to res.body
    }

    private suspend fun get(url: HttpUrl, accept: String, referer: String? = null): HttpResponse = http.get(
        url,
        buildMap {
            put("User-Agent", EchoHttp.APP_USER_AGENT)
            put("Accept", accept)
            referer?.let { put("Referer", it) }
        },
    )

    public companion object {
        public val DEFAULT_TIMES: JavguruTimes = JavguruTimes(Limits.JAVGURU_REQUEST_GAP_MS, Limits.JAVGURU_EMBED_GAP_MS)

        /**
         * The StreamSB-style host that STREAM SB currently sends to. NekoHub goes straight to it and asks the site's
         * gateway (`/searcho/`, which robots.txt disallows) only when this host stops answering.
         */
        public const val DEFAULT_EMBED_HOST: String = "javclan.com"

        /** The button label of the server NekoHub uses, and the gateway parameter that carries its token. */
        public const val SB_LABEL: String = "STREAM SB"
        public const val SB_PARAM: String = "xd"

        private val SITE_URL = JavguruParsers.SITE.toHttpUrl()
        private const val BUSY = "The stream source is limiting requests right now. Try again later."
        private val EMBED_PATH = Regex("^/e/[a-z0-9]{8,16}$", RegexOption.IGNORE_CASE)
        private val GATEWAY_VALUE = Regex("^[0-9a-f]{16,32}$", RegexOption.IGNORE_CASE)
    }
}
