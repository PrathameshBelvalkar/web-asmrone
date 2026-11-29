package app.echo.services

import app.echo.core.SourceError
import app.echo.core.model.manga.MangaCard
import app.echo.core.model.manga.MangaGallery
import app.echo.core.model.manga.MangaIndex
import app.echo.core.model.manga.MangaIndexQuery
import app.echo.core.model.manga.MangaList
import app.echo.core.model.manga.MangaListQuery
import app.echo.core.model.manga.MangaSource
import app.echo.core.model.manga.MangaTag
import app.echo.core.model.manga.MangaTagKind
import app.echo.core.rules.ContentRules
import app.echo.core.text.decodeURIComponent
import app.echo.source.threehentai.ThreehentaiSource
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

/**
 * Manga & Doujinshi (`services/manga.service.ts`). Applies the content rules to everything the source returns: nothing
 * reaches a screen around this class. The rules are fixed in the code, not settings.
 */
public class MangaService(private val source: MangaSource) {
    private val blockedIds: MutableSet<Int> = ConcurrentHashMap.newKeySet<Int>().apply { addAll(BLOCKED_TAG_IDS) }
    private val blockedNames: Set<String> = BLOCKED_TAG_NAMES.map(::normalName).toSet()

    public suspend fun list(query: MangaListQuery): MangaList {
        if (query is MangaListQuery.Search && isBlockedQuery(query.q)) return emptyList(query.page)
        if (query is MangaListQuery.ByTag && isBlockedName(query.slug)) throw unavailable()
        val list = source.list(query)
        if (list.tag?.let(::isBlockedTag) == true) throw unavailable()
        return list.copy(items = list.items.filterNot(::isBlockedCard))
    }

    public suspend fun index(query: MangaIndexQuery): MangaIndex {
        val index = source.index(query)
        return index.copy(items = index.items.filterNot(::isBlockedTag))
    }

    /**
     * Tags (or artists, characters, …) whose name contains [q]. The site has no name search, and its A–Z lists are
     * split by first letter, so this reads every page of the query's first letter (cached for a day after the first
     * time) and filters them. Names that start with [q] come first, then the ones with the most galleries.
     */
    public suspend fun searchIndex(kind: MangaTagKind, q: String): List<MangaTag> {
        val needle = normalName(q)
        if (needle.isEmpty() || isBlockedQuery(needle)) return emptyList()
        val letter = needle[0].takeIf { it in 'a'..'z' }?.toString() ?: "#"
        val all = mutableListOf<MangaTag>()
        var page = 1
        var lastPage = 1
        do {
            val index = source.index(MangaIndexQuery(kind, letter, MangaIndexQuery.Sort.AZ, page))
            all += index.items
            lastPage = minOf(index.lastPage ?: page, SEARCH_MAX_PAGES)
            page++
        } while (page <= lastPage)
        return all
            .filter { !isBlockedTag(it) && needle in normalName(it.name) }
            .sortedWith(compareBy<MangaTag> { if (normalName(it.name).startsWith(needle)) 0 else 1 }.thenByDescending { it.count ?: 0 })
            .take(SEARCH_MAX_RESULTS)
    }

    public suspend fun gallery(id: String): MangaGallery {
        val gallery = source.gallery(id)
        val titles = listOf(gallery.title, gallery.titleJapanese.orEmpty(), gallery.prettyTitle.orEmpty())
        if (gallery.tags.any(::isBlockedTag) || titles.any { ContentRules.BLOCKED_TITLE.containsMatchIn(it) }) {
            // Remember the ids of blocked tags met by name, so listings drop those cards too.
            for (tag in gallery.tags) tag.id?.takeIf { isBlockedName(tag.name) }?.let(blockedIds::add)
            throw unavailable()
        }
        return gallery
    }

    private fun isBlockedCard(card: MangaCard): Boolean =
        card.tagIds.any { it in blockedIds } || ContentRules.BLOCKED_TITLE.containsMatchIn(card.title)

    private fun isBlockedTag(tag: MangaTag): Boolean =
        tag.id?.let { it in blockedIds } == true || isBlockedName(tag.name) || isBlockedName(tag.slug)

    private fun isBlockedName(name: String): Boolean =
        normalName(name).let { it in blockedNames || ContentRules.BLOCKED_WORD.containsMatchIn(it) }

    private fun isBlockedQuery(q: String): Boolean = ContentRules.BLOCKED_WORD.containsMatchIn(decodeSafe(q))

    public companion object {
        /**
         * Galleries with any of these tags are never shown, opened or searched for. This is a fixed list, not a setting.
         */
        public val BLOCKED_TAG_NAMES: List<String> =
            listOf("lolicon", "shotacon", "toddlercon", "low lolicon", "low shotacon", "oppai loli")

        /** The site's ids for the tags above, found from their tag pages on 2026-11-15. */
        public val BLOCKED_TAG_IDS: List<Int> = listOf(4, 30, 540, 10340, 3625)

        /** A letter of a big list (artists starting with S) runs to a dozen pages; more is never read. */
        private const val SEARCH_MAX_PAGES = 30
        private const val SEARCH_MAX_RESULTS = 60
        private val SEPARATORS = Regex("[-_+]+")
        private val SPACES = Regex("\\s+")

        private fun normalName(name: String): String =
            decodeSafe(name).lowercase().replace(SEPARATORS, " ").replace(SPACES, " ").trim()

        private fun decodeSafe(value: String): String = try {
            decodeURIComponent(value)
        } catch (e: IllegalArgumentException) {
            value
        }

        private fun unavailable() = SourceError.Blocked("This gallery is not available in NekoHub.")
        private fun emptyList(page: Int) = MangaList(tag = null, items = emptyList(), page = page, lastPage = page, hasMore = false)

        /** The real source on the shared [http] client. */
        public fun create(http: OkHttpClient): MangaService = MangaService(ThreehentaiSource(http))
    }
}
