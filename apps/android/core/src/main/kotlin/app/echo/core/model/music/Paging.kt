package app.echo.core.model.music

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// Paged lists and feeds (`models/paged-data.ts`, `models/feed.ts`): the Echo `common` PagedData and Feed, which
// every ASMR source returns its lists in.

/** One page. A null [continuation] means there are no more pages. */
public data class Page<T>(val data: List<T>, val continuation: String?)

/**
 * A paged source of items. Each instance runs its loads one at a time (a mutex), as the Kotlin and Node versions do.
 */
public abstract class PagedData<T> {
    private val mutex = Mutex()

    public suspend fun loadAll(): List<T> = mutex.withLock { loadAllInternal() }

    public suspend fun loadPage(continuation: String?): Page<T> = mutex.withLock { loadListInternal(continuation) }

    public abstract fun clear()
    public abstract fun invalidate(continuation: String?)
    protected abstract suspend fun loadAllInternal(): List<T>
    protected abstract suspend fun loadListInternal(continuation: String?): Page<T>

    public companion object {
        /** One page that is loaded once and then cached. Continuation is always null. */
        public fun <T> single(load: suspend () -> List<T>): PagedData<T> = Single(load)

        /** Pages loaded by continuation token. Each token's page is cached. */
        public fun <T> continuous(load: suspend (continuation: String?) -> Page<T>): PagedData<T> = Continuous(load)

        /**
         * Concatenates sources. Continuation is `"<sourceIndex>_<token>"`. When a source runs out of pages the next
         * source starts at `"<index+1>_"` (an empty token, as in Kotlin and Node).
         */
        public fun <T> concat(vararg sources: PagedData<T>): PagedData<T> = Concat(sources.toList())

        public fun <T> empty(): PagedData<T> = Single { emptyList() }
    }

    private class Single<T>(private val load: suspend () -> List<T>) : PagedData<T>() {
        private var loaded = false
        private val items = mutableListOf<T>()

        override fun clear() {
            items.clear()
            loaded = false
        }

        override fun invalidate(continuation: String?) = clear()
        override suspend fun loadAllInternal(): List<T> = loadList()
        override suspend fun loadListInternal(continuation: String?): Page<T> = Page(loadList(), null)

        private suspend fun loadList(): List<T> {
            if (!loaded) {
                items += load()
                loaded = true
            }
            return items.toList()
        }
    }

    private class Continuous<T>(private val load: suspend (String?) -> Page<T>) : PagedData<T>() {
        private val pages = HashMap<String?, Page<T>>()

        override fun clear() = pages.clear()

        override fun invalidate(continuation: String?) {
            pages.remove(continuation)
        }

        override suspend fun loadListInternal(continuation: String?): Page<T> =
            pages[continuation] ?: load(continuation).also { pages[continuation] = it }

        override suspend fun loadAllInternal(): List<T> {
            val all = mutableListOf<T>()
            var page = loadListInternal(null)
            all += page.data
            while (page.continuation != null) {
                page = loadListInternal(page.continuation)
                all += page.data
            }
            return all
        }
    }

    private class Concat<T>(private val sources: List<PagedData<T>>) : PagedData<T>() {
        init {
            require(sources.isNotEmpty()) { "Concat must have at least one source" }
        }

        override fun clear() = sources.forEach { it.clear() }

        override fun invalidate(continuation: String?) {
            val (index, token) = split(continuation)
            sources.getOrNull(index)?.invalidate(token)
        }

        override suspend fun loadAllInternal(): List<T> = coroutineScope {
            sources.map { async { it.loadAll() } }.awaitAll().flatten()
        }

        override suspend fun loadListInternal(continuation: String?): Page<T> {
            val (index, token) = split(continuation)
            val source = sources.getOrNull(index) ?: return Page(emptyList(), null)
            val page = source.loadPage(token)
            return if (page.continuation != null) {
                Page(page.data, "${index}_${page.continuation}")
            } else {
                Page(page.data, "${index + 1}_")
            }
        }

        /** Kotlin `substringBefore/After` with a missing `_` return the whole string. */
        private fun split(continuation: String?): Pair<Int, String?> {
            if (continuation == null) return 0 to null
            val head = continuation.substringBefore('_')
            val tail = continuation.substringAfter('_')
            return (head.takeIf { INT.matches(it) }?.toIntOrNull() ?: -1) to tail
        }

        private companion object {
            val INT = Regex("^-?\\d+$")
        }
    }
}

public data class FeedButtons(
    val showSearch: Boolean = false,
    val showSort: Boolean = false,
    val showPlayAndShuffle: Boolean = false,
    val customTrackList: List<Track>? = null,
) {
    public companion object {
        public val EMPTY: FeedButtons = FeedButtons()
    }
}

public data class FeedData<T>(
    val pagedData: PagedData<T>,
    val buttons: FeedButtons? = null,
    val background: ImageHolder? = null,
)

/** A feed: optional tabs, and a loader that returns paged data for the selected tab. */
public class Feed<T>(
    public val tabs: List<Tab>,
    public val getPagedData: suspend (tab: Tab?) -> FeedData<T>,
) {
    public val notSortTabs: List<Tab> = tabs.filter { !it.isSort }

    /** Paged data of the first non-sort tab (or the single unnamed source). */
    public suspend fun pagedDataOfFirst(): PagedData<T> = getPagedData(notSortTabs.firstOrNull()).pagedData

    /** Every item from every non-sort tab. */
    public suspend fun loadAll(): List<T> {
        if (tabs.isEmpty()) return pagedDataOfFirst().loadAll()
        return notSortTabs.flatMap { getPagedData(it).pagedData.loadAll() }
    }

    public companion object {
        /** A feed with no tabs, backed by one paged source. */
        public fun <T> of(pagedData: PagedData<T>, buttons: FeedButtons? = null, background: ImageHolder? = null): Feed<T> =
            Feed(emptyList()) { FeedData(pagedData, buttons, background) }
    }
}
