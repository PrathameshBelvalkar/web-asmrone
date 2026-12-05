package app.echo.services.hanime

import app.echo.core.Clock
import app.echo.core.Limits
import app.echo.core.SourceError
import app.echo.core.cache.LruCache
import app.echo.core.model.hanime.HanimeStream
import app.echo.core.rules.ContentRules
import app.echo.source.hanime.HanimeClient
import app.echo.source.hanime.HanimeConstants
import app.echo.source.hentaibros.HentaibrosClient
import app.echo.source.hentaibros.HentaibrosConstants
import app.echo.source.hentaibros.HentaibrosParsers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import okhttp3.OkHttpClient
import java.io.File

/**
 * A Hanime title's video, from its episode page on hentaibros.net (docs/HANIME.md §12;
 * `services/hanime/stream.service.ts`). The title goes through the catalog first (content rules: 451, unknown: 404);
 * its page is found among the site's posts by name and episode ([HanimeAvailability]); the page's player gives the
 * MP4, which the phone plays straight from its host. Every step is cached; requests for one title at once share them.
 */
public class HanimeStreamService(
    private val hanime: HanimeService,
    private val available: HanimeAvailability,
    private val client: HentaibrosClient,
    scope: CoroutineScope,
    private val clock: Clock = Clock.System,
    private val streamTtlMs: Long = Limits.HENTAIBROS_STREAM_TTL_MS,
    private val missTtlMs: Long = Limits.HENTAIBROS_MISS_TTL_MS,
) {
    /** A found video, or null for "the site has none". */
    private class Timed(val at: Long, val value: HanimeStream?)

    private val streams = LruCache<String, Timed>(STREAM_CACHE)
    private val pending = InFlight<String, HanimeStream?>(scope)

    public suspend fun stream(slug: String): HanimeStream {
        val title = hanime.title(slug)
        streams[title.slug]?.let { hit ->
            val ttl = if (hit.value == null) missTtlMs else streamTtlMs
            if (clock.now() - hit.at < ttl) return hit.value ?: throw SourceError.NoVideo(HanimeService.NO_VIDEO)
        }
        val value = pending.get(title.slug) {
            resolve(title.slug).also { streams[title.slug] = Timed(clock.now(), it) }
        }
        return value ?: throw SourceError.NoVideo(HanimeService.NO_VIDEO)
    }

    private suspend fun resolve(slug: String): HanimeStream? {
        val post = available.post(slug) ?: return null
        // The content rules again, on the other site's names.
        if (HanimeConstants.BLOCKED_SERIES.containsMatchIn(post.slug.replace('-', ' ')) || ContentRules.BLOCKED_WORD.containsMatchIn(post.slug)) {
            throw SourceError.Blocked(UNAVAILABLE)
        }
        val video = HentaibrosParsers.episodeVideoOf(client.episodePage(post.slug)) ?: return null
        if (HanimeConstants.BLOCKED_SERIES.containsMatchIn(video.title) || ContentRules.BLOCKED_WORD.containsMatchIn(video.title)) {
            throw SourceError.Blocked(UNAVAILABLE)
        }
        return HanimeStream(video.file, HentaibrosConstants.postUrl(post.slug), video.title)
    }

    private companion object {
        const val STREAM_CACHE = 1_000
        const val UNAVAILABLE = "This title isn’t available in Echo."
    }
}

/** Requests for the same key at once share one lookup. The lookup runs in [scope], so one caller leaving doesn't cancel it for the rest. */
internal class InFlight<K : Any, V>(private val scope: CoroutineScope) {
    private val running = HashMap<K, Deferred<V>>()

    suspend fun get(key: K, block: suspend () -> V): V {
        val task = synchronized(running) {
            running[key] ?: scope.async { block() }.also { d ->
                running[key] = d
                d.invokeOnCompletion { synchronized(running) { if (running[key] === d) running.remove(key) } }
            }
        }
        return task.await()
    }
}

/** The Hentai section's backend, built once: the catalog sync, the video list, the catalog service and the streams. */
public class Hanime(
    public val sync: HanimeSync,
    public val available: HanimeAvailability,
    public val service: HanimeService,
    public val streams: HanimeStreamService,
) {
    public companion object {
        /**
         * [dir] holds the catalog files ([HanimeStore]); [seed] may fill it before the first read. Background work (post
         * lists, shared lookups) runs in [scope].
         */
        public fun create(
            http: OkHttpClient,
            dir: File,
            seed: (File) -> Unit = {},
            scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            clock: Clock = Clock.System,
            onWarning: (String, Throwable) -> Unit = { _, _ -> },
        ): Hanime {
            val store = HanimeStore(dir, seed)
            val hanimeClient = HanimeClient(http, clock = clock)
            val brosClient = HentaibrosClient(http, clock = clock)
            val sync = HanimeSync(hanimeClient, store, clock, onWarning)
            val available = HanimeAvailability(sync, brosClient, store, scope, clock, onWarning = onWarning)
            val service = HanimeService(sync, hanimeClient, available, scope, clock)
            return Hanime(sync, available, service, HanimeStreamService(service, available, brosClient, scope, clock))
        }
    }
}
