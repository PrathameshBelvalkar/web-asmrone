@file:OptIn(ExperimentalSerializationApi::class)

package app.echo.core.model.hanime

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

// Hanime (`models/hanime.ts`): a catalog of hentai titles from hanime.tv, kept on the phone
// (docs/HANIME.md); videos come from hentaibros.net (HanimeStream).

/** A tag or a studio. [count] is how many titles have it, when a list asks for it. */
public interface HanimeRefInfo {
    public val slug: String
    public val name: String
    public val count: Int?
}

@Serializable
public data class HanimeRef(
    override val slug: String,
    override val name: String,
    override val count: Int? = null,
) : HanimeRefInfo

@Serializable
public enum class HanimeCensorship {
    @SerialName("censored") CENSORED,
    @SerialName("uncensored") UNCENSORED,
}

/** One title as NekoHub keeps it: the catalog's fields, cleaned up. */
@Serializable
public data class HanimeRecord(
    val id: Int,
    val slug: String,
    val name: String,
    /** The title in other languages and scripts (Japanese, Korean, Chinese, …), without the name. */
    val altTitles: List<String>,
    /** Every title the site gives, in every language, for search. */
    val searchText: String,
    val description: List<String>,
    val poster: String,
    val cover: String,
    val studio: HanimeRef,
    /** Tag names, as the site writes them (`blow job`). */
    val tags: List<String>,
    val releasedAt: String,
    val uploadedAt: String,
    val views: Long,
    val likes: Long,
    val dislikes: Long,
    val downloads: Long,
)

/** The fields a title has on a list and on its page. */
public interface HanimeCardInfo {
    public val id: Int
    public val slug: String
    public val name: String
    public val poster: String
    public val cover: String
    public val studio: HanimeRef
    public val releasedAt: String
    public val uploadedAt: String
    public val views: Long
    public val likes: Long
    public val censorship: HanimeCensorship?
    public val episode: Int?

    /** Uploaded in the last 7 days. */
    public val isNew: Boolean
}

/** A title on a list. */
@Serializable
public data class HanimeCard(
    override val id: Int,
    override val slug: String,
    override val name: String,
    override val poster: String,
    override val cover: String,
    override val studio: HanimeRef,
    override val releasedAt: String,
    override val uploadedAt: String,
    override val views: Long,
    override val likes: Long,
    override val censorship: HanimeCensorship?,
    override val episode: Int?,
    override val isNew: Boolean,
) : HanimeCardInfo

@Serializable
public data class HanimeSeries(val key: String, val name: String)

@Serializable
public data class HanimeTitle(
    override val id: Int,
    override val slug: String,
    override val name: String,
    override val poster: String,
    override val cover: String,
    override val studio: HanimeRef,
    override val releasedAt: String,
    override val uploadedAt: String,
    override val views: Long,
    override val likes: Long,
    override val censorship: HanimeCensorship?,
    override val episode: Int?,
    override val isNew: Boolean,
    val altTitles: List<String>,
    val description: List<String>,
    val tags: List<HanimeRef>,
    val dislikes: Long,
    val downloads: Long,
    /** likes ÷ (likes + dislikes), or null without votes. */
    val rating: Double?,
    val series: HanimeSeries?,
    val episodes: List<HanimeCard>,
    val similar: List<HanimeCard>,
    val siteUrl: String,
) : HanimeCardInfo

@Serializable
public data class HanimeList<T>(
    val items: List<T>,
    val page: Int,
    val lastPage: Int,
    val total: Int,
    val hasMore: Boolean,
)

@Serializable
public data class HanimeShelf(
    val key: String,
    val title: String,
    /** Where "See all" goes: Browse query values. */
    val browse: Map<String, String>,
    val items: List<HanimeCard>,
)

/** A tag on the Browse page: its count, and the site's one-line description and picture. */
@Serializable
public data class HanimeTagRef(
    override val slug: String,
    override val name: String,
    override val count: Int? = null,
    val description: String?,
    val image: String?,
) : HanimeRefInfo

@Serializable
public data class HanimeTagGroup(val group: String, val tags: List<HanimeTagRef>)

/** A tag's art on the Browse page (`parseBrowseTags`, keyed by tag name). */
@Serializable
public data class HanimeTagArt(val description: String?, val image: String?)

/** The sprite the Preview frames are cut from: [columns] × [rows] frames, the first [tiles] used. */
@Serializable
public data class HanimeStoryboard(val url: String, val columns: Int, val rows: Int, val tiles: Int)

/** What only the title's page on the site has (read when the title is opened). */
@Serializable
public data class HanimeDetails(
    val durationSec: Int?,
    /** `FHD 1080p`, `23 min`, `Sub EN`, `Dub JP`. */
    val badges: List<String>,
    val altNames: List<String>,
    val synopsis: List<String>,
    val storyboard: HanimeStoryboard?,
)

@Serializable
public enum class HanimeSeasonName { Winter, Spring, Summer, Fall }

@Serializable
public data class HanimeSeason(val season: HanimeSeasonName, val items: List<HanimeCard>)

/** One year's releases by season, newest season first. */
@Serializable
public data class HanimeSeasons(val years: List<Int>, val year: Int, val seasons: List<HanimeSeason>)

@Serializable
@JsonClassDiscriminator("type")
public sealed interface HanimeSuggestion {
    @Serializable
    @SerialName("title")
    public data class Title(val card: HanimeCard) : HanimeSuggestion

    @Serializable
    @SerialName("series")
    public data class Series(val key: String, val name: String, val count: Int, val poster: String) :
        HanimeSuggestion

    @Serializable
    @SerialName("tag")
    public data class Tag(val ref: HanimeRef) : HanimeSuggestion

    @Serializable
    @SerialName("studio")
    public data class Studio(val ref: HanimeRef) : HanimeSuggestion
}

@Serializable
public enum class HanimeChangeKind {
    @SerialName("added") ADDED,
    @SerialName("updated") UPDATED,
    @SerialName("removed") REMOVED,
}

@Serializable
public data class HanimeChange(
    val at: String,
    val kind: HanimeChangeKind,
    val id: Int,
    val slug: String,
    val name: String,
    val poster: String,
    /** For [HanimeChangeKind.UPDATED]: which fields changed. */
    val fields: List<String>? = null,
)

@Serializable
public data class HanimeStatus(
    val titles: Int,
    val lastCheckedAt: String?,
    val lastChangedAt: String?,
    val syncing: Boolean,
    val paused: Boolean,
    val error: String?,
)

/** What one sync changed. */
@Serializable
public data class HanimeSyncResult(val added: Int, val updated: Int, val removed: Int, val at: String)

public enum class HanimeSort(public val id: String) {
    UPLOADED("uploaded"),
    RELEASED("released"),
    VIEWS("views"),
    LIKES("likes"),
    RATING("rating"),
    DOWNLOADS("downloads"),
    TRENDING("trending"),
    NAME("name"),
    RELEVANCE("relevance"),
    ;

    public companion object {
        public fun fromId(id: String?): HanimeSort? = entries.firstOrNull { it.id == id }
    }
}

public data class HanimeQuery(
    val q: String? = null,
    /** Tag slugs. */
    val tags: List<String> = emptyList(),
    val tagMode: TagMode = TagMode.AND,
    val exclude: List<String> = emptyList(),
    /** Studio slugs. */
    val studios: List<String> = emptyList(),
    val censorship: HanimeCensorship? = null,
    /** Release years, both ends included. */
    val years: IntRange? = null,
    val series: String? = null,
    val sort: HanimeSort,
    val order: Order,
    val page: Int,
    val size: Int,
) {
    public enum class TagMode { AND, OR }

    public enum class Order { ASC, DESC }
}

/** A title's video on hentaibros.net (docs/HANIME.md §12). */
@Serializable
public data class HanimeStream(
    /** The MP4 (or HLS playlist) the player plays from its host. */
    val file: String,
    /** The episode page it was read from. */
    val page: String,
    /** The page's heading. */
    val title: String,
)
