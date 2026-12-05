package app.echo.data.remote

import app.echo.core.SourceError
import app.echo.core.model.manga.MangaCard
import app.echo.core.model.manga.MangaGallery
import app.echo.core.model.manga.MangaIndexQuery
import app.echo.core.model.manga.MangaList
import app.echo.core.model.manga.MangaListQuery
import app.echo.core.model.manga.MangaSort
import app.echo.core.model.manga.MangaTag
import app.echo.core.model.manga.MangaTagKind
import app.echo.data.model.Gallery
import app.echo.data.model.GalleryTag
import app.echo.data.model.MangaRange
import app.echo.data.model.PageImage
import app.echo.data.model.Paged
import app.echo.data.model.Tag
import app.echo.data.model.TagGalleries
import app.echo.data.model.TagKind
import app.echo.data.model.TagSort
import app.echo.data.repository.Load
import app.echo.data.repository.MangaRepository
import app.echo.services.MangaService
import kotlinx.coroutines.flow.Flow

/** Manga: 3hentai.to, through [MangaService] (which applies the content rules). */
class RemoteMangaRepository(private val service: MangaService, private val onUnexpected: (Throwable) -> Unit = {}) : MangaRepository {
    private fun <T> load(block: suspend () -> T?): Flow<Load<T>> = sourceLoad(onUnexpected, block)

    /** A language has its own list, so its pages are full. */
    override fun browse(tab: Int, language: String?, page: Int): Flow<Load<Paged<Gallery>>> = load {
        val sort = if (tab == 1) MangaSort.POPULAR else MangaSort.NEW
        val slug = LANGUAGE_SLUGS[language]
        service.list(if (slug == null) MangaListQuery.Browse(sort, page) else MangaListQuery.ByTag(MangaTagKind.LANGUAGE, slug, sort, page)).toPaged()
    }

    override fun search(query: String, language: String?, page: Int): Flow<Load<Paged<Gallery>>> = load {
        service.list(MangaListQuery.Search(query.trim() + LANGUAGE_SLUGS[language]?.let { " language:$it" }.orEmpty(), page)).toPaged()
    }

    override fun gallery(id: String): Flow<Load<Gallery>> = load { service.gallery(id).toUi() }

    override fun byTag(id: String, range: MangaRange, page: Int): Flow<Load<TagGalleries>> = load {
        val kind = MangaTagKind.fromId(id.substringBefore(':')) ?: throw SourceError.NotFound()
        val list = service.list(MangaListQuery.ByTag(kind, id.substringAfter(':'), range.sort, page))
        val galleries = list.toPaged()
        // Nothing on the first page and nothing after it: an empty list, not a title over nothing.
        TagGalleries(list.tag?.name, list.tag?.count, galleries).takeIf { galleries.items.isNotEmpty() || galleries.hasMore || page > 1 }
    }

    override fun tagIndex(kind: TagKind, letter: Char?, sort: TagSort, page: Int): Flow<Load<Paged<Tag>>> = load {
        val order = if (sort == TagSort.POPULAR) MangaIndexQuery.Sort.POPULAR else MangaIndexQuery.Sort.AZ
        val index = service.index(MangaIndexQuery(kind.source, letter?.toString(), order, page))
        Paged(index.items.map { it.toIndexTag() }, page, hasMore = (index.lastPage ?: page) > page, lastPage = index.lastPage)
    }

    override fun searchTags(kind: TagKind, query: String): Flow<Load<List<Tag>>> = load {
        service.searchIndex(kind.source, query).map { it.toIndexTag() }
    }

    private fun MangaList.toPaged() = Paged(items.map { it.toUi() }, page, hasMore, lastPage, tag?.count)

    private fun MangaCard.toUi() = Gallery(
        id = id, title = title, artist = null, pageCount = 0, language = languageCode(language), coverUrl = cover, coverFallbacks = coverFallbacks,
    )

    private fun MangaGallery.toUi(): Gallery {
        fun of(kind: MangaTagKind) = tags.filter { it.kind == kind }.map { GalleryTag("${it.kind.id}:${it.slug}", it.name) }
        val artists = of(MangaTagKind.ARTIST)
        return Gallery(
            id = id,
            title = title,
            artist = artists.firstOrNull()?.name ?: of(MangaTagKind.GROUP).firstOrNull()?.name,
            pageCount = pages.size,
            // "translated" is listed with the languages.
            language = of(MangaTagKind.LANGUAGE).firstNotNullOfOrNull { LANGUAGE_CODES[it.name.lowercase()] }.orEmpty(),
            category = of(MangaTagKind.CATEGORY).firstOrNull()?.name?.replaceFirstChar { it.uppercase() }.orEmpty(),
            coverUrl = cover,
            coverFallbacks = coverFallbacks,
            tags = of(MangaTagKind.TAG),
            addedOn = uploadedAt?.take(DATE_LENGTH).orEmpty(),
            parodies = of(MangaTagKind.PARODY),
            characters = of(MangaTagKind.CHARACTER),
            groups = of(MangaTagKind.GROUP),
            artists = artists,
            pages = pages.map { PageImage(it.n, it.url, it.thumb, it.width, it.height) },
        )
    }

    private fun MangaTag.toIndexTag() = Tag("${kind.id}:$slug", name, count ?: 0)

    companion object {
        /** "2026-11-18". */
        private const val DATE_LENGTH = 10
        private val LANGUAGE_SLUGS = mapOf("JP" to "japanese", "EN" to "english", "ZH" to "chinese")
        private val LANGUAGE_CODES = LANGUAGE_SLUGS.entries.associate { (code, name) -> name to code } + mapOf("korean" to "KO", "spanish" to "ES", "russian" to "RU", "french" to "FR")
        private val FLAGS = mapOf("jpn" to "JP", "eng" to "EN", "zho" to "ZH", "chi" to "ZH", "kor" to "KO", "spa" to "ES", "rus" to "RU", "fra" to "FR", "fre" to "FR")

        /** The site's flag code → the app's language code. */
        private fun languageCode(flag: String?): String = flag?.let { FLAGS[it] ?: it.uppercase() }.orEmpty()

        private val MangaRange.sort: MangaSort
            get() = when (this) {
                MangaRange.NEW -> MangaSort.NEW
                MangaRange.DAY -> MangaSort.DAY
                MangaRange.WEEK -> MangaSort.WEEK
                MangaRange.ALL -> MangaSort.POPULAR
            }
        private val TagKind.source: MangaTagKind get() = MangaTagKind.valueOf(name)
    }
}
