package app.echo.core.model.manga

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Manga & Doujinshi (`models/manga.ts`). A gallery is a set of page images, not an audio work.

@Serializable
public enum class MangaTagKind {
    @SerialName("tag") TAG,
    @SerialName("artist") ARTIST,
    @SerialName("character") CHARACTER,
    @SerialName("parody") PARODY,
    @SerialName("group") GROUP,
    @SerialName("language") LANGUAGE,
    @SerialName("category") CATEGORY,
    ;

    /** The name on the site and in the API (`tag`, `artist`, …). */
    public val id: String get() = name.lowercase()

    /** Kinds with an A–Z index page (languages and categories are short fixed lists). */
    public val hasIndex: Boolean get() = this != LANGUAGE && this != CATEGORY

    public companion object {
        public fun fromId(id: String): MangaTagKind? = entries.firstOrNull { it.id == id }
    }
}

/** `new` everywhere; `popular` on Browse; the three popular windows on tag-style pages. */
public enum class MangaSort(public val id: String) { NEW("new"), POPULAR("popular"), DAY("24h"), WEEK("7d") }

@Serializable
public data class MangaCard(
    val id: String,
    val title: String,
    /** The site's flag code (`eng`, `jpn`, `zho`, …), or null. */
    val language: String?,
    val cover: String,
    /** Other cover addresses to try, in order, when [cover] fails. */
    val coverFallbacks: List<String>,
    /** Height divided by width, from the card's box. */
    val aspect: Double?,
    /** The site's numeric tag ids. Used for the content rules. */
    val tagIds: List<Int>,
)

@Serializable
public data class MangaTag(
    val kind: MangaTagKind,
    val slug: String,
    val name: String,
    /** Number of galleries with the tag, or null when the page doesn't say. */
    val count: Int?,
    /** The site's numeric tag id, when known. */
    val id: Int?,
)

@Serializable
public data class MangaPage(
    val n: Int,
    val url: String,
    val thumb: String,
    val width: Int?,
    val height: Int?,
)

@Serializable
public data class MangaGallery(
    val id: String,
    val title: String,
    val titleJapanese: String?,
    val prettyTitle: String?,
    val cover: String,
    /**
     * Other cover addresses to try, in order. The image host sometimes has no file for the cover the
     * gallery names, and answers with a "not found" page labelled as an image instead of a 404.
     */
    val coverFallbacks: List<String>,
    val pages: List<MangaPage>,
    val tags: List<MangaTag>,
    /** ISO 8601, or null. */
    val uploadedAt: String?,
    val scanlator: String?,
)

@Serializable
public data class MangaList(
    /** On a tag, artist or other single-name list: that name, with its gallery count. */
    val tag: MangaTag?,
    val items: List<MangaCard>,
    val page: Int,
    /** The last page number the site lists, or null. */
    val lastPage: Int?,
    val hasMore: Boolean,
)

@Serializable
public data class MangaIndex(
    val items: List<MangaTag>,
    val page: Int,
    val lastPage: Int?,
)

public sealed interface MangaListQuery {
    public val page: Int

    public data class Browse(val sort: MangaSort, override val page: Int) : MangaListQuery {
        init {
            require(sort == MangaSort.NEW || sort == MangaSort.POPULAR) { "Browse sorts by new or popular" }
        }
    }

    public data class Search(val q: String, override val page: Int) : MangaListQuery

    public data class ByTag(val kind: MangaTagKind, val slug: String, val sort: MangaSort, override val page: Int) :
        MangaListQuery
}

public data class MangaIndexQuery(
    val kind: MangaTagKind,
    /** `a`–`z`, `#` for numbers and symbols, or null for all. */
    val letter: String?,
    val sort: Sort,
    val page: Int,
) {
    init {
        require(kind.hasIndex) { "${kind.id} has no index page" }
    }

    public enum class Sort(public val id: String) { AZ("az"), POPULAR("popular") }
}

/** A source of galleries. */
public interface MangaSource {
    public suspend fun list(query: MangaListQuery): MangaList
    public suspend fun index(query: MangaIndexQuery): MangaIndex
    public suspend fun gallery(id: String): MangaGallery
}
