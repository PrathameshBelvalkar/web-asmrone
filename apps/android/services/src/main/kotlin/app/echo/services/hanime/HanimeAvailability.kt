package app.echo.services.hanime

import app.echo.core.Clock
import app.echo.core.Limits
import app.echo.core.model.hanime.HanimeRecord
import app.echo.services.hanime.StreamMatch.StreamPost
import app.echo.source.hanime.HanimeMappers
import app.echo.source.hentaibros.HentaibrosClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Which Hanime titles have a video on hentaibros.net (docs/HANIME.md §12.5; `services/hanime/availability.service.ts`).
 * The site's post list (its sitemaps, read once a day and kept on disk) is matched against the catalog by name and
 * episode ([StreamMatch]); the app lists only the titles that find a post. The match is worked out once for each
 * catalog and post list. Until the list is first read, and while the site can't be reached with no saved copy, every
 * title is listed rather than none.
 */
public class HanimeAvailability(
    private val sync: HanimeSync,
    private val client: HentaibrosClient,
    private val store: HanimeStore,
    /** Background reads of the post list run here. */
    private val scope: CoroutineScope,
    private val clock: Clock = Clock.System,
    private val postsTtlMs: Long = Limits.HENTAIBROS_POSTS_TTL_MS,
    private val retryMs: Long = Limits.HENTAIBROS_POSTS_RETRY_MS,
    private val onWarning: (String, Throwable) -> Unit = { _, _ -> },
) {
    private class Timed(val at: Long, val value: StreamMatch.PostIndex)

    private class Matched(
        val source: HanimeCatalog,
        val posts: StreamMatch.PostIndex,
        /** Only the titles with a post. */
        val catalog: HanimeCatalog,
        val bySlug: Map<String, StreamPost>,
    )

    @Volatile private var posts: Timed? = null
    @Volatile private var failedAt: Long? = null
    private var pending: Deferred<Unit>? = null
    private val pendingLock = Any()
    private val loadGate = Mutex()
    private var loaded = false
    private val matchGate = Mutex()
    @Volatile private var matched: Matched? = null

    /** The catalog with only the titles that have a video. */
    public suspend fun catalog(): HanimeCatalog {
        val all = sync.catalog
        val list = postList() ?: return all
        return match(all, list).catalog
    }

    /** The title's episode page on hentaibros.net, or null when it has none. */
    public suspend fun post(slug: String): StreamPost? {
        val list = postList() ?: return null
        return match(sync.catalog, list).bySlug[slug.lowercase()]
    }

    /** Loads the saved list and reads the site's when that's missing or old. Called at start. */
    public suspend fun warm() {
        postList()
    }

    private suspend fun match(source: HanimeCatalog, list: StreamMatch.PostIndex): Matched {
        matched?.takeIf { it.source === source && it.posts === list }?.let { return it }
        return matchGate.withLock {
            matched?.takeIf { it.source === source && it.posts === list }?.let { return@withLock it }
            withContext(Dispatchers.Default) {
                val bySlug = HashMap<String, StreamPost>()
                for (e in source.entries) StreamMatch.matchPost(e.record.matchable(), list)?.let { bySlug[e.slug] = it }
                Matched(source, list, source.only { it.slug in bySlug }, bySlug)
            }.also { matched = it }
        }
    }

    /**
     * The site's posts, or null when there are none to go by. An old list is used while a new one is read in the
     * background; with no list at all, the request waits for the read.
     */
    private suspend fun postList(): StreamMatch.PostIndex? {
        if (!loaded) {
            loadGate.withLock {
                if (!loaded) {
                    loadSaved()
                    loaded = true
                }
            }
        }
        val now = clock.now()
        val canRetry = failedAt?.let { now - it >= retryMs } ?: true
        posts?.let { current ->
            if (now - current.at >= postsTtlMs && canRetry) refresh()
            return current.value
        }
        if (!canRetry) return null
        refresh().await()
        return posts?.value
    }

    private fun refresh(): Deferred<Unit> = synchronized(pendingLock) {
        pending?.takeIf { it.isActive }?.let { return it }
        scope.async {
            try {
                val slugs = client.postSlugs()
                val at = clock.now()
                posts = Timed(at, index(slugs))
                try {
                    store.writePosts(HanimePostsFile(HanimeMappers.isoOfMillis(at), slugs))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onWarning("hentaibros: saving the post list failed", e)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A failed read keeps using the list it has.
                failedAt = clock.now()
                onWarning("hentaibros: reading the post list failed", e)
            }
        }.also { pending = it }
    }

    private suspend fun loadSaved() {
        val file = store.readPosts() ?: return
        val at = runCatching { parseIso(file.fetchedAt) }.getOrNull() ?: return
        posts = Timed(at, index(file.slugs))
    }

    private suspend fun index(slugs: List<String>) =
        withContext(Dispatchers.Default) { StreamMatch.PostIndex(slugs.map(StreamMatch::streamPost)) }
}

/** A record as [StreamMatch] compares it. */
internal fun HanimeRecord.matchable(): StreamMatch.MatchableTitle {
    val r = this
    return object : StreamMatch.MatchableTitle {
        override val slug: String get() = r.slug
        override val name: String get() = r.name
        override val altTitles: List<String> get() = r.altTitles
    }
}
