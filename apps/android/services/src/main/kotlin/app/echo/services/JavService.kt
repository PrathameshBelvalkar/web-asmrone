package app.echo.services

import app.echo.core.Clock
import app.echo.core.Limits
import app.echo.core.SourceError
import app.echo.core.model.jav.JavGenreGroup
import app.echo.core.model.jav.JavIdol
import app.echo.core.model.jav.JavIdolCard
import app.echo.core.model.jav.JavIdolQuery
import app.echo.core.model.jav.JavKind
import app.echo.core.model.jav.JavList
import app.echo.core.model.jav.JavMovie
import app.echo.core.model.jav.JavMovieCard
import app.echo.core.model.jav.JavMovieList
import app.echo.core.model.jav.JavMovieQuery
import app.echo.core.model.jav.JavMovieSort
import app.echo.core.model.jav.JavNewsCategory
import app.echo.core.model.jav.JavNewsItem
import app.echo.core.model.jav.JavNewsPost
import app.echo.core.model.jav.JavRankedEntry
import app.echo.core.model.jav.JavSource
import app.echo.core.rules.ContentRules
import app.echo.source.javdatabase.JavdatabaseConstants
import app.echo.source.javdatabase.JavdatabaseSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap

/**
 * JAV (`services/jav.service.ts`). Applies the content rules to everything the source returns and works out which
 * movies are still to come. Nothing reaches a screen around this class. The phone loads images directly, so Node's
 * issued-URL bookkeeping for its proxy has no counterpart here.
 */
public class JavService(
    private val source: JavSource,
    private val boundaryTtlMs: Long = Limits.JAV_BOUNDARY_TTL_MS,
    private val clock: Clock = Clock.System,
) {
    private class Boundary(val page: Int, val at: Long)

    /** Movies refused by genre or title, so their cards drop out of later lists too. */
    private val blockedMovies: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val boundaries = ConcurrentHashMap<JavKind, Boundary>()
    private val scanLock = Mutex()
    private val scans = HashMap<JavKind, CompletableDeferred<Int>>()

    public suspend fun movies(query: JavMovieQuery): JavMovieList {
        if (query is JavMovieQuery.Search && isBlockedQuery(query.q)) return JavMovieList(emptyList(), query.page, query.page, false, null)
        if (query is JavMovieQuery.By && query.by == app.echo.core.model.jav.JavListBy.GENRE && isBlockedGenre(query.slug)) throw unavailable()
        val list = source.movies(query)
        return list.copy(items = allowedCards(list.items))
    }

    /** Released movies, newest first: the release list from the page where released movies start. */
    public suspend fun latest(kind: JavKind, page: Int): JavList<JavMovieCard> {
        val start = boundary(kind)
        val list = source.movies(JavMovieQuery.All(kind, JavMovieSort.RELEASE, start + page - 1))
        return JavList(
            items = allowedCards(list.items).filterNot { it.upcoming },
            page = page,
            lastPage = list.lastPage?.let { it - start + 1 },
            hasMore = list.hasMore,
        )
    }

    /**
     * Announced movies, soonest first. The release list is newest first, so this reads it backwards from the page
     * where released movies start: page 1 is that page (or the one before it, when it holds no announced movies),
     * page 2 the one before, and so on up to the site's first page.
     */
    public suspend fun upcoming(kind: JavKind, page: Int): JavList<JavMovieCard> {
        val start = boundary(kind)
        val atStart = source.movies(JavMovieQuery.All(kind, JavMovieSort.RELEASE, start))
        val top = if (allowedCards(atStart.items).any { it.upcoming }) start else start - 1
        val sitePage = top - page + 1
        if (sitePage < 1) return emptyList(page)
        val list = if (sitePage == start) atStart else source.movies(JavMovieQuery.All(kind, JavMovieSort.RELEASE, sitePage))
        val items = allowedCards(list.items).filter { it.upcoming }.sortedBy { it.releaseDate.orEmpty() }
        return JavList(items, page, maxOf(top, 1), sitePage > 1)
    }

    public suspend fun movie(kind: JavKind, slug: String): JavMovie {
        if ("${kind.id}:$slug" in blockedMovies) throw unavailable()
        val movie = source.movie(kind, slug)
        if (movie.genres.any { isBlockedGenre(it.slug) } || ContentRules.BLOCKED_JAV_TITLE.containsMatchIn(movie.title)) {
            blockedMovies += "${kind.id}:$slug"
            throw unavailable()
        }
        return movie.copy(upcoming = isUpcoming(movie.releaseDate), similar = allowedCards(movie.similar))
    }

    public suspend fun idols(query: JavIdolQuery): JavList<JavIdolCard> = source.idols(query)

    public suspend fun searchIdols(q: String, page: Int): JavList<JavIdolCard> =
        if (isBlockedQuery(q)) emptyList(page) else source.searchIdols(q, page)

    public suspend fun idol(slug: String, page: Int, solo: Boolean = false): JavIdol {
        val idol = source.idol(slug, page, solo)
        return idol.copy(movies = idol.movies.copy(items = allowedCards(idol.movies.items)))
    }

    public suspend fun genres(): List<JavGenreGroup> = source.genres()
        .map { group -> group.copy(genres = group.genres.filterNot { isBlockedGenre(it.slug) }) }
        .filter { it.genres.isNotEmpty() }

    public suspend fun news(category: JavNewsCategory?, page: Int): JavList<JavNewsItem> = source.news(category, page)

    public suspend fun newsPost(path: String): JavNewsPost {
        val post = source.newsPost(path)
        val ranked = post.ranked.mapNotNull { entry ->
            when (entry) {
                is JavRankedEntry.Idol -> entry
                is JavRankedEntry.Movie -> allowedCards(listOf(entry.movie)).firstOrNull()?.let { entry.copy(movie = it) }
            }
        }
        return post.copy(ranked = ranked)
    }

    /** Today's date in Japan, where release dates are set (`YYYY-MM-DD`). */
    public fun today(): String = Instant.ofEpochMilli(clock.now() + JAPAN_OFFSET_MS).atOffset(ZoneOffset.UTC).toLocalDate().toString()

    /**
     * The first page of the release list that holds a released movie. The pages before it hold only announced movies.
     * Found by checking the page remembered last time and its neighbour, or else by doubling the page number until a
     * released movie shows up and then halving the gap; about a dozen pages the first time, two after that. Pages are
     * cached by the client. Callers asking at the same time share one scan.
     */
    private suspend fun boundary(kind: JavKind): Int {
        val known = boundaries[kind]
        if (known != null && clock.now() - known.at < boundaryTtlMs) return known.page
        val (scan, mine) = scanLock.withLock {
            scans[kind]?.let { it to false } ?: CompletableDeferred<Int>().also { scans[kind] = it }.let { it to true }
        }
        if (!mine) return scan.await()
        try {
            val page = findBoundary(kind, known?.page ?: 1)
            boundaries[kind] = Boundary(page, clock.now())
            scan.complete(page)
            return page
        } catch (e: Throwable) {
            scan.completeExceptionally(e)
            throw e
        } finally {
            scanLock.withLock { scans.remove(kind) }
        }
    }

    private suspend fun findBoundary(kind: JavKind, hint: Int): Int {
        val today = today()
        var lastPage = BOUNDARY_MAX_PAGE
        suspend fun isPast(page: Int): Boolean {
            val list = source.movies(JavMovieQuery.All(kind, JavMovieSort.RELEASE, page))
            list.lastPage?.let { lastPage = minOf(lastPage, it) }
            return list.items.any { it.releaseDate != null && it.releaseDate!! <= today } || !list.hasMore
        }
        // `before` is a page known to hold only announced movies (0: none known); `after` one past the start.
        var before: Int
        var after: Int
        if (isPast(hint)) {
            if (hint == 1 || !isPast(hint - 1)) return hint
            before = 0
            after = hint - 1
        } else {
            before = hint
            var step = 1
            after = minOf(hint + step, lastPage)
            while (!isPast(after)) {
                if (after >= lastPage) return lastPage
                before = after
                step *= 2
                after = minOf(before + step, lastPage)
            }
        }
        while (after - before > 1) {
            val mid = (before + after) / 2
            if (isPast(mid)) after = mid else before = mid
        }
        return after
    }

    /** Cards the content rules allow, marked as announced or released. */
    private fun allowedCards(cards: List<JavMovieCard>): List<JavMovieCard> = cards
        .filter { "${it.kind.id}:${it.slug}" !in blockedMovies && !ContentRules.BLOCKED_JAV_TITLE.containsMatchIn(it.title) }
        .map { it.copy(upcoming = isUpcoming(it.releaseDate)) }

    private fun isUpcoming(releaseDate: String?): Boolean = releaseDate != null && releaseDate > today()

    private fun isBlockedGenre(slug: String): Boolean =
        slug.lowercase() in JavdatabaseConstants.BLOCKED_GENRES || ContentRules.BLOCKED_WORD.containsMatchIn(slug)

    /** A search that names a blocked genre, or reads like a blocked title. */
    private fun isBlockedQuery(q: String): Boolean {
        val normal = normalName(q)
        return ContentRules.BLOCKED_WORD.containsMatchIn(normal) || ContentRules.BLOCKED_JAV_TITLE.containsMatchIn(normal) ||
            normal in BLOCKED_GENRE_NAMES
    }

    public companion object {
        private const val JAPAN_OFFSET_MS = 9 * 60 * 60_000L

        /** The release list is newest first and starts with a few months of announced titles; never look further. */
        private const val BOUNDARY_MAX_PAGE = 2_000

        private val BLOCKED_GENRE_NAMES = JavdatabaseConstants.BLOCKED_GENRES.map { it.replace('-', ' ') }.toSet()
        private val SEPARATORS = Regex("[-_+]+")
        private val SPACES = Regex("${app.echo.core.text.JsText.SPACE}+")

        private fun normalName(name: String): String =
            app.echo.core.text.JsText.trim(name.lowercase().replace(SEPARATORS, " ").replace(SPACES, " "))

        private fun unavailable() = SourceError.Blocked("This title is not available in NekoHub.")
        private fun <T> emptyList(page: Int) = JavList<T>(emptyList(), page, page, false)

        /** The real source on the shared [http] client. */
        public fun create(http: OkHttpClient): JavService = JavService(JavdatabaseSource(http))
    }
}
