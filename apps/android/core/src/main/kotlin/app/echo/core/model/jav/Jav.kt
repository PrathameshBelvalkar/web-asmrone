@file:OptIn(ExperimentalSerializationApi::class)

package app.echo.core.model.jav

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

// JAV (`models/jav.ts`). A movie here is metadata; streams come from jav.guru (JavStream).
// Where TypeScript writes `interface B extends A`, Kotlin has an interface for A's fields and two flat
// data classes, so the JSON is the same shape.

@Serializable
public enum class JavKind {
    @SerialName("censored") CENSORED,
    @SerialName("uncensored") UNCENSORED,
    ;

    public val id: String get() = name.lowercase()

    public companion object {
        public fun fromId(id: String): JavKind? = entries.firstOrNull { it.id == id }
    }
}

/** Lists of movies that belong to one name. */
public enum class JavListBy(public val id: String) { GENRE("genre"), STUDIO("studio"), DIRECTOR("director") }

public enum class JavMovieSort(public val id: String) {
    RELEASE("release"),
    MOST_FAVORITED("most_favorited"),
    TOP_RATED("top_rated"),
}

public enum class JavIdolSort(public val id: String) {
    DEBUT("debut"),
    NAME("name"),
    TOP_RATED("top_rated"),
    MOST_FAVORITED("most_favorited"),
    NEWEST("newest"),
}

public enum class JavNewsCategory(public val id: String) {
    TOP_JAV_MOVIES("top-jav-movies"),
    NEW_JAV_DEBUTS("new-jav-debuts"),
    TOP_JAV_IDOLS("top-jav-idols"),
    IDOL_UPDATES("idol-updates"),
    SITE_UPDATES("site-updates"),
}

/** A genre, studio, director, series or category: its slug on the site and its name. */
@Serializable
public data class JavRef(val slug: String, val name: String)

/** The fields every movie has, on a card and on its page. */
public interface JavMovieInfo {
    public val slug: String
    public val kind: JavKind

    /** `SAVR-1268`. Uncensored movies have none. */
    public val dvdId: String?
    public val title: String

    /** `YYYY-MM-DD`, or null. */
    public val releaseDate: String?

    /** Release date after today in Japan. Set by the service, which knows the date. */
    public val upcoming: Boolean
    public val cover: String?
    public val studio: JavRef?
}

@Serializable
public data class JavMovieCard(
    override val slug: String,
    override val kind: JavKind,
    override val dvdId: String?,
    override val title: String,
    override val releaseDate: String?,
    override val upcoming: Boolean,
    override val cover: String?,
    override val studio: JavRef?,
) : JavMovieInfo

@Serializable
public data class JavSample(val thumb: String, val full: String)

@Serializable
public data class JavMovie(
    override val slug: String,
    override val kind: JavKind,
    override val dvdId: String?,
    override val title: String,
    override val releaseDate: String?,
    override val upcoming: Boolean,
    override val cover: String?,
    override val studio: JavRef?,
    val contentId: String?,
    val coverFull: String?,
    val runtimeMin: Int?,
    val series: JavRef?,
    val director: JavRef?,
    val genres: List<JavRef>,
    val idols: List<JavIdolCard>,
    val samples: List<JavSample>,
    /** Trailer address on the studio's or DMM's host. The player loads it directly. */
    val trailer: String?,
    val similar: List<JavMovieCard>,
) : JavMovieInfo {
    public fun card(): JavMovieCard = JavMovieCard(slug, kind, dvdId, title, releaseDate, upcoming, cover, studio)
}

public interface JavIdolInfo {
    public val slug: String
    public val name: String
    public val photo: String?
    public val age: Int?
}

@Serializable
public data class JavIdolCard(
    override val slug: String,
    override val name: String,
    override val photo: String?,
    override val age: Int?,
) : JavIdolInfo

@Serializable
public data class JavIdol(
    override val slug: String,
    override val name: String,
    override val photo: String?,
    override val age: Int?,
    val photoFull: String?,
    val nameJapanese: String?,
    val altNames: List<String>,
    val dob: String?,
    val debut: String?,
    val debutAge: Int?,
    val birthplace: String?,
    val sign: String?,
    val blood: String?,
    val measurements: String?,
    val cup: String?,
    val heightCm: Int?,
    val shoeSize: String?,
    val hairLength: List<String>,
    val hairColor: List<String>,
    val tags: List<String>,
    val bio: String?,
    val censoredCount: Int?,
    val uncensoredCount: Int?,
    /** One page of the idol's movies. */
    val movies: JavList<JavMovieCard>,
    val related: List<JavIdolCard>,
) : JavIdolInfo

@Serializable
public data class JavGenreGroup(val name: String, val genres: List<JavRef>)

@Serializable
public data class JavNewsItem(
    /** `2026/11/13/top-jav-movies-2026-week-45`: the post's address on the site, without slashes around it. */
    val path: String,
    val url: String,
    val title: String,
    /** `YYYY-MM-DD`, from the address. */
    val date: String,
    val categories: List<JavRef>,
    val summary: String,
    val image: String?,
)

/** One place in a weekly ranking: `{ rank, type: "movie", movie }` or `{ rank, type: "idol", idol }`. */
@Serializable
@JsonClassDiscriminator("type")
public sealed interface JavRankedEntry {
    public val rank: Int

    @Serializable
    @SerialName("movie")
    public data class Movie(override val rank: Int, val movie: JavMovieCard) : JavRankedEntry

    @Serializable
    @SerialName("idol")
    public data class Idol(override val rank: Int, val idol: JavIdolCard) : JavRankedEntry
}

@Serializable
public data class JavNewsPost(
    val path: String,
    val url: String,
    val title: String,
    val date: String,
    /** The first paragraph, as plain text. */
    val intro: String,
    /** The ranked list of the weekly posts. Empty for any other post. */
    val ranked: List<JavRankedEntry>,
)

@Serializable
public data class JavList<T>(
    val items: List<T>,
    val page: Int,
    /** The last page number the site lists, or null. */
    val lastPage: Int?,
    val hasMore: Boolean,
)

@Serializable
public data class JavMovieList(
    val items: List<JavMovieCard>,
    val page: Int,
    val lastPage: Int?,
    val hasMore: Boolean,
    /** On a genre, studio or director list: its name, read from the page heading. */
    val heading: String?,
)

public sealed interface JavMovieQuery {
    public val page: Int

    public data class All(val kind: JavKind, val sort: JavMovieSort, override val page: Int) : JavMovieQuery

    public data class By(val by: JavListBy, val slug: String, override val page: Int) : JavMovieQuery

    /** [kind] null searches both kinds. */
    public data class Search(val q: String, val kind: JavKind?, override val page: Int) : JavMovieQuery
}

/** Idol filters, keyed by the site's facet name without its `_` prefix. */
public enum class JavIdolFacet(public val id: String, public val values: List<String>) {
    CONTENT_TYPE("content_type", listOf("censored", "uncensored")),
    AGE_GROUP("age_group", listOf("teen", "twenties", "milf", "mature")),
    CUP_SIZE(
        "cup_size",
        listOf("a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m", "n", "o", "p", "q", "s", "t"),
    ),
    BODY_TYPE(
        "body_type",
        listOf(
            "big-tits", "slim", "small-tits", "curvy", "big-ass", "trans", "gal", "tall", "chubby", "fat",
            "athletic", "tattoo", "caucasian", "half-japanese", "foreigner", "twin", "taiwanese", "korean",
            "pregnant",
        ),
    ),
    HAIR_LENGTH("hair_length", listOf("long", "medium", "short")),
    HAIR_COLOR(
        "hair_color",
        listOf("black", "brown", "blonde", "red", "pink", "auburn", "purple", "blue", "grey", "silver"),
    ),
}

public data class JavIdolQuery(
    val sort: JavIdolSort,
    val facets: Map<JavIdolFacet, List<String>>,
    /** Debut years, both ends included. */
    val debutYear: IntRange?,
    val page: Int,
)

/**
 * A full-movie stream (docs/JAV.md §11). [master] is an HLS master playlist the player loads directly;
 * its video segments load from their own host.
 */
@Serializable
public data class JavStream(
    val server: String = "sb",
    val master: String,
    /** Epoch ms after which the client should ask again. */
    val expiresAt: Long,
)

/** A source of JAV metadata. */
public interface JavSource {
    public suspend fun movies(query: JavMovieQuery): JavMovieList
    public suspend fun movie(kind: JavKind, slug: String): JavMovie
    public suspend fun idols(query: JavIdolQuery): JavList<JavIdolCard>
    public suspend fun searchIdols(q: String, page: Int): JavList<JavIdolCard>

    /** [solo]: only the movies where she is the one actress. */
    public suspend fun idol(slug: String, page: Int, solo: Boolean = false): JavIdol
    public suspend fun genres(): List<JavGenreGroup>
    public suspend fun news(category: JavNewsCategory?, page: Int): JavList<JavNewsItem>
    public suspend fun newsPost(path: String): JavNewsPost
}
