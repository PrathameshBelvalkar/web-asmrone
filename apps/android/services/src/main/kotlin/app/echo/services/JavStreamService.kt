package app.echo.services

import app.echo.core.Clock
import app.echo.core.Limits
import app.echo.core.SourceError
import app.echo.core.cache.TtlCache
import app.echo.core.model.jav.JavKind
import app.echo.core.model.jav.JavStream
import app.echo.core.rules.ContentRules
import app.echo.source.javguru.FoundPost
import app.echo.source.javguru.JavguruClient
import app.echo.source.javguru.JavguruParsers
import app.echo.source.javguru.JavguruToken
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** How long each step of a stream lookup is remembered (`config/limits.ts`). */
public data class JavStreamTimes(val postTtlMs: Long, val missTtlMs: Long, val serversTtlMs: Long, val streamTtlMs: Long)

/**
 * Full-movie streams for the JAV section, from jav.guru's STREAM SB server (`services/jav-stream.service.ts`,
 * docs/JAV.md §11). A stream is resolved only when asked for: the movie (from javdatabase, with the content rules)
 * gives the DVD ID, the REST search gives the post, the post gives the server token, the token gives the embed file id,
 * and the embed page gives the HLS master playlist. Every step is cached, and callers asking for the same movie at the
 * same time share one lookup. The phone's player loads the master directly (no proxy), which also keeps `hls2`'s
 * same-network rule (JAV.md §11.2).
 */
public class JavStreamService(
    private val jav: JavService,
    private val client: JavguruClient,
    private val times: JavStreamTimes = DEFAULT_TIMES,
    private val clock: Clock = Clock.System,
) {
    /** A lookup's answer, null included ("no post"), so a miss is cached too. */
    private class Hit<T>(val value: T)

    private val posts = TtlCache<String, Hit<FoundPost?>>(2_000, clock)
    private val tokens = TtlCache<String, Map<String, String>>(500, clock)
    private val streams = TtlCache<String, JavStream>(200, clock)
    private val lock = Mutex()
    private val pending = HashMap<String, CompletableDeferred<JavStream>>()

    /** The embed host STREAM SB sends to. Learned again from the gateway when it stops answering. */
    @Volatile private var embedHost = JavguruClient.DEFAULT_EMBED_HOST

    /** The STREAM SB stream of a movie. */
    public suspend fun stream(kind: JavKind, slug: String): JavStream {
        val movie = jav.movie(kind, slug)
        val dvdId = movie.dvdId
        if (dvdId == null || movie.upcoming) throw noStream()
        val key = "$SERVER:${dvdId.uppercase()}"
        streams.get(key, times.streamTtlMs)?.let { return it }
        val (task, mine) = lock.withLock {
            pending[key]?.let { it to false } ?: CompletableDeferred<JavStream>().also { pending[key] = it }.let { it to true }
        }
        if (!mine) return task.await()
        try {
            val stream = resolve(dvdId)
            streams.put(key, stream)
            task.complete(stream)
            return stream
        } catch (e: Throwable) {
            task.completeExceptionally(e)
            throw e
        } finally {
            lock.withLock { pending.remove(key) }
        }
    }

    private suspend fun resolve(dvdId: String): JavStream {
        val post = postOf(dvdId) ?: throw noStream()
        if (ContentRules.BLOCKED_JAV_TITLE.containsMatchIn(post.title)) throw SourceError.Blocked("This title is not available in NekoHub.")
        val token = tokensOf(post.url)[SERVER] ?: throw noStream("This movie has no ${JavguruClient.SB_LABEL} stream.")
        val fileId = JavguruToken.fileIdOf(token) ?: throw unavailable()
        val master = mastersOf(fileId, token).firstOrNull() ?: throw unavailable()
        return JavStream(SERVER, master, clock.now() + times.streamTtlMs)
    }

    private suspend fun postOf(dvdId: String): FoundPost? {
        val key = dvdId.uppercase()
        // A post is kept a week, "no post" a day.
        posts.get(key, times.postTtlMs)?.let { hit -> if (hit.value != null) return hit.value }
        posts.get(key, times.missTtlMs)?.let { hit -> if (hit.value == null) return null }
        val post = JavguruParsers.postFor(client.search(key), key)
        posts.put(key, Hit(post))
        return post
    }

    private suspend fun tokensOf(postUrl: String): Map<String, String> {
        tokens.get(postUrl, times.serversTtlMs)?.let { return it }
        val found = HashMap<String, String>()
        for (button in JavguruParsers.serverButtons(client.post(postUrl))) {
            val token = button.gatewayUrl.queryParameter(JavguruClient.SB_PARAM)
            if (button.label == JavguruClient.SB_LABEL && token != null && SERVER !in found) found[SERVER] = token
        }
        tokens.put(postUrl, found)
        return found
    }

    /**
     * The master playlists for an embed file id. The known embed host is tried first; only when it fails is the site's
     * gateway asked where the file is now (robots.txt disallows the gateway).
     */
    private suspend fun mastersOf(fileId: String, token: String): List<String> {
        val known = "https://$embedHost/e/$fileId".toHttpUrl()
        readEmbed(known)?.let { return it }
        val target = client.gateway(JavguruToken.gatewayValue(token))
        if (target == null || target == known) return emptyList()
        val moved = readEmbed(target) ?: return emptyList()
        embedHost = target.host
        return moved
    }

    private suspend fun readEmbed(url: HttpUrl): List<String>? {
        val (status, html) = client.embed(url)
        if (status != 200) return null
        return JavguruParsers.embedLinks(html, url.toString())?.masters
    }

    public companion object {
        /** The one server NekoHub uses (STREAM SB). */
        public const val SERVER: String = "sb"

        public val DEFAULT_TIMES: JavStreamTimes = JavStreamTimes(
            Limits.JAVGURU_POST_TTL_MS, Limits.JAVGURU_MISS_TTL_MS, Limits.JAVGURU_SERVERS_TTL_MS, Limits.JAVGURU_STREAM_TTL_MS,
        )

        private fun noStream(message: String = "No stream was found for this movie.") = SourceError.NoVideo(message)
        private fun unavailable() = SourceError.Upstream(502, "The stream could not be found on its host.")

        /** The real sites on the shared [http] client. */
        public fun create(jav: JavService, http: OkHttpClient): JavStreamService = JavStreamService(jav, JavguruClient(http))
    }
}
