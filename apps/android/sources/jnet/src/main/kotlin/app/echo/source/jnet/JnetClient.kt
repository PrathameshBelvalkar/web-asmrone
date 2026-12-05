package app.echo.source.jnet

import app.echo.core.Clock
import app.echo.core.SourceError
import app.echo.core.cache.TtlCache
import app.echo.core.http.BlockBackoff
import app.echo.core.http.EchoHttp
import app.echo.core.http.HostLane
import app.echo.core.http.get
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/**
 * JSON API client for jasmr.net (`extension/jnet/api/jnet.client.ts`). One request at a time with a gap between
 * them, responses cached, and a pause when the site answers with a block or bot-check page (never a way around it).
 */
public class JnetClient(
    private val http: OkHttpClient,
    gapMs: Long,
    private val cacheTtlMs: Long,
    private val clock: Clock = Clock.System,
) {
    private val lane = HostLane(gapMs, clock)
    private val cache = TtlCache<String, JsonElement>(500, clock)
    private val backoff = BlockBackoff(clock)

    /** The parsed JSON at an API path such as `/api/v1/home`. */
    public suspend fun json(path: String, cacheTtlMs: Long = this.cacheTtlMs): JsonElement {
        val url = JnetIds.SITE.toHttpUrl().resolve(path) ?: throw SourceError.BadRequest("Not an API address: $path")
        val key = url.toString()
        cache.get(key, cacheTtlMs)?.let { return it }
        return lane.withLock {
            cache.get(key, cacheTtlMs)?.let { return@withLock it }
            if (backoff.isPaused) throw SourceError.Busy(BUSY)
            awaitGap()
            val res = http.get(url, mapOf("User-Agent" to EchoHttp.APP_USER_AGENT, "Accept" to "application/json"))
            val isJson = res.header("Content-Type").orEmpty().contains("application/json")
            if (res.status == 403 || res.status == 429 || res.status == 503 || (!isJson && res.status == 200)) {
                backoff.block()
                throw SourceError.Busy(BUSY)
            }
            if (res.status != 200) throw SourceError.Upstream(res.status, "jasmr.net returned ${res.status}")
            val body = Json.parseToJsonElement(res.body)
            backoff.reset()
            cache.put(key, body)
            body
        }
    }

    private companion object {
        const val BUSY = "jasmr.net is limiting requests right now. Try again later."
    }
}
