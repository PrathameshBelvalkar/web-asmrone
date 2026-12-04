package app.echo.data.model

/*
 * What the sites return, as the screens need it. The fake catalogue fills these now; the real services (:services)
 * map their results to the same types later.
 */

// ASMR ----------------------------------------------------------------------------------------------------------

data class Work(
    val id: String,
    val title: String,
    val circle: String,
    val voiceActors: List<String> = emptyList(),
    val code: String? = null,
    val coverUrl: String? = null,
    val tags: List<String> = emptyList(),
    val description: String? = null,
    val tracks: List<Track> = emptyList(),
    val totalDurationMs: Long = tracks.sumOf { it.durationMs },
    /** The circle's and voice actors' artist ids, when the source has them (1.6 opens by id); else names are used. */
    val circleId: String? = null,
    val voiceActorIds: List<String> = emptyList(),
    /** asmr.one: every folder with audio, the main one ([tracks]) first; empty when the source has no folders. */
    val folders: List<WorkFolder> = emptyList(),
)

/** A folder of a work ("MP3 / no SE"). */
data class WorkFolder(val title: String, val tracks: List<Track>)

/** A search to offer (1.2 TRENDING): what to show, and what to search for. */
data class SuggestedSearch(val label: String, val query: String = label)

enum class ArtistKind { VOICE_ACTOR, CIRCLE }

data class Artist(
    val id: String,
    val name: String,
    val workCount: Int,
    val imageUrl: String? = null,
    val kind: ArtistKind = ArtistKind.VOICE_ACTOR,
)

/** 1.4 Feed time range. */
enum class FeedPeriod { TODAY, WEEK, MONTH, ALL }

/** A lyric line (1.10): when it starts, the translated text, and the Japanese original. */
data class Lyric(val timeMs: Long, val text: String, val original: String? = null)

/** 1.6 Artist page. */
data class ArtistPage(
    val artist: Artist,
    val popular: List<Work>,
    val latest: List<Work>,
    val appearsWith: List<Artist>,
    /** There are more works ([app.echo.data.repository.AsmrRepository.artistWorks]). */
    val hasMore: Boolean = false,
)

/** 1.3 Search results: every kind at once ("All"), each filter shows one list. */
data class AsmrSearchResults(
    val works: List<Work>,
    val artists: List<Artist>,
    val tracks: List<Track>,
    /** More works on the next page. */
    val hasMore: Boolean = false,
) {
    val isEmpty: Boolean get() = works.isEmpty() && artists.isEmpty() && tracks.isEmpty()
}

/** A list of works with its own page: 1.4 Feed's tabs (Home's tab n is the nth) and 1.1 Home's rows. */
enum class AsmrFeedKind { POPULAR, NEW, RECOMMENDED, TRENDING, RANDOM }

/** A row on 1.1 Home: one of the site's lists, or works with a tag picked in S.2 ([tag]). */
data class AsmrShelf(val items: List<Work>, val kind: AsmrFeedKind? = null, val tag: String? = null)

/** 1.1 Home. [tabs]: the lists the site has. [loading]: more rows are on their way. */
data class AsmrHome(
    val featured: List<Work>,
    val trending: List<Track>,
    val shelves: List<AsmrShelf>,
    val tabs: List<AsmrFeedKind> = listOf(AsmrFeedKind.POPULAR, AsmrFeedKind.NEW, AsmrFeedKind.RECOMMENDED),
    val loading: Boolean = false,
)

// Manga ---------------------------------------------------------------------------------------------------------

data class Gallery(
    val id: String,
    val title: String,
    val artist: String?,
    /** 0 when a list doesn't say (3hentai's don't). */
    val pageCount: Int,
    /** "JP", "EN", "ZH" …; empty when unknown. */
    val language: String,
    val category: String = "Doujinshi",
    val coverUrl: String? = null,
    val tags: List<GalleryTag> = emptyList(),
    val addedOn: String = "2026-11-18",
    val parodies: List<GalleryTag> = emptyList(),
    val characters: List<GalleryTag> = emptyList(),
    val groups: List<GalleryTag> = emptyList(),
    val artists: List<GalleryTag> = listOfNotNull(artist?.let { GalleryTag("artist:$it", it) }),
    /** Covers to try when [coverUrl] isn't there (3hentai sometimes answers with a page instead of the image). */
    val coverFallbacks: List<String> = emptyList(),
    /** The page images, when the source lists them with the gallery (3hentai does). */
    val pages: List<PageImage> = emptyList(),
)

/** A tag, artist, series … of a gallery. [id] opens its list (2.4): "tag:big-breasts", "artist:orita". */
data class GalleryTag(val id: String, val name: String)

/** 2.4: one tag's (artist's, …) galleries, a page at a time. */
data class TagGalleries(val name: String?, val count: Int?, val galleries: Paged<Gallery>)

/** 2.4 New · 24h · 7 days · All time. */
enum class MangaRange { NEW, DAY, WEEK, ALL }

/** One page of a gallery (2.6 reader, 2.9 thumbnails). Sizes are in pixels, when the source gives them. */
data class PageImage(val number: Int, val url: String, val thumbUrl: String, val width: Int? = null, val height: Int? = null)

data class Tag(val id: String, val name: String, val count: Int)

/** The 2.3 / 2.11 index pages: which names, in which order, from which letter. */
enum class TagKind { TAG, ARTIST, CHARACTER, PARODY, GROUP }

enum class TagSort { AZ, POPULAR }

// JAV -----------------------------------------------------------------------------------------------------------

/**
 * A movie, on a card or on its page (3.6). On a card only the first fields are set; the page fills the rest. Real ids
 * are `<kind>:<slug>` (`censored:savr-1268`), so a saved movie opens again.
 */
data class Movie(
    val id: String,
    /** `SAVR-1268`; "" for uncensored movies, which have none. */
    val code: String,
    val title: String,
    /** The studio's name, or "" when the source doesn't say. */
    val studio: String,
    /** `YYYY-MM-DD`, or "" when the source doesn't say. */
    val releaseDate: String,
    val durationMin: Int? = null,
    val idols: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val coverUrl: String? = null,
    /** Sample stills, small; [sampleFull] are the same stills full size. */
    val sampleImages: List<String?> = emptyList(),
    val director: String? = null,
    /** 3.3 / 3.4 / 3.11 Censored · Uncensored. */
    val censored: Boolean = true,
    /** Announced but not out yet (3.3 Upcoming); hidden when S.5 "Hide upcoming movies" is on. */
    val upcoming: Boolean = false,
    /** For the fake catalogue's sorts (Most favorited, Top rated). */
    val views: Int = 0,
    val rating: Float = 0f,
    /** The fake catalogue's stand-in stream; real streams come from [app.echo.data.repository.JavRepository.stream]. */
    val videoUrl: String? = null,
    /** The movie's address on the source (`savr-1268`); with [kind] it opens the movie again. */
    val slug: String = id,
    /** `SAVR-1268`; uncensored movies have none. jav.guru streams are looked up by it. */
    val dvdId: String? = code.ifBlank { null },
    /** 3.5 list filters: `studio:<slug>`, `director:<slug>`. */
    val studioId: String? = null,
    val directorId: String? = null,
    /** The genres with their 3.5 list filters (`genre:<slug>`). */
    val genreTags: List<Tag> = emptyList(),
    /** The cast, with photos when the source has them. */
    val cast: List<Idol> = emptyList(),
    val sampleFull: List<String> = emptyList(),
    /** The trailer on the studio's host; the player loads it directly. */
    val trailerUrl: String? = null,
    val coverFullUrl: String? = null,
    val series: String? = null,
    /** "More like this" from the source. */
    val similar: List<Movie> = emptyList(),
) {
    val kind: MovieKind get() = if (censored) MovieKind.CENSORED else MovieKind.UNCENSORED
}

enum class MovieKind { CENSORED, UNCENSORED }

/** The 3.4 sorts (the source's: release date, most favorited, top rated). */
enum class MovieOrder { NEWEST, MOST_FAVORITED, TOP_RATED }

data class Idol(
    val id: String,
    val name: String,
    /** How many movies, when the source says (fake catalogue only). */
    val movieCount: Int = 0,
    val imageUrl: String? = null,
    val debutYear: Int? = null,
    val age: Int? = null,
    /** Cup size (`g`), for the 3.8 filter; null when the source doesn't say. */
    val cup: String? = null,
)

/** 3.9: an idol's profile and one page of her movies. */
data class IdolProfile(
    val idol: Idol,
    val photoFullUrl: String? = null,
    val nameJapanese: String? = null,
    val altNames: List<String> = emptyList(),
    /** `YYYY-MM-DD`. */
    val born: String? = null,
    val debut: String? = null,
    val heightCm: Int? = null,
    val measurements: String? = null,
    val cup: String? = null,
    val blood: String? = null,
    val birthplace: String? = null,
    val hair: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val bio: String? = null,
    val censoredCount: Int? = null,
    val uncensoredCount: Int? = null,
    val related: List<Idol> = emptyList(),
    val movies: Paged<Movie> = Paged(emptyList(), 1, hasMore = false),
)

/** 3.8 idol filters, as the source's facets: content type, age group, cup, body, hair length, hair colour. */
enum class IdolFacet {
    CONTENT_TYPE, AGE_GROUP, CUP_SIZE, BODY_TYPE, HAIR_LENGTH, HAIR_COLOR;

    /** The values the source accepts, in its order. */
    val values: List<String> get() = app.echo.core.model.jav.JavIdolFacet.valueOf(name).values
}

/** The 3.8 sorts (the source's: newest debut, name, top rated, most favorited, recently added). */
enum class IdolOrder { NEWEST_DEBUT, NAME, TOP_RATED, MOST_FAVORITED, RECENTLY_ADDED }

/** What 3.8 asks for: an order, facet values (any of each facet's values), and debut years (both ends included). */
data class IdolFilter(
    val order: IdolOrder = IdolOrder.NEWEST_DEBUT,
    val facets: Map<IdolFacet, Set<String>> = emptyMap(),
    val debutYears: IntRange? = null,
) {
    /** The badge on the Filters button: every choice that isn't the default. */
    val count: Int get() = facets.values.sumOf { it.size } + (if (debutYears != null) 1 else 0) + (if (order != IdolOrder.NEWEST_DEBUT) 1 else 0)
}

/** A 3.10 genre group ("Theme", "Sex Acts" …) and its genres (ids are 3.5 list filters, `genre:<slug>`). */
data class GenreGroup(val name: String, val genres: List<Tag>)

/** What a 3.5 movie list shows. */
enum class MovieListKind { STUDIO, GENRE, DIRECTOR }

/** One page of a 3.5 movie list: a studio's, a genre's or a director's movies. */
data class MovieList(val title: String, val kind: MovieListKind, val movies: Paged<Movie>)

/** The source's news categories (javdatabase's blog). */
enum class NewsCategory { TOP_MOVIES, NEW_DEBUTS, TOP_IDOLS, IDOL_UPDATES, SITE_UPDATES }

/** A 3.1 story, and on 3.2 the whole post. */
data class NewsPost(
    /** The post's path on the source (`2026/11/13/top-jav-movies-…`). */
    val id: String,
    val headline: String,
    val category: NewsCategory?,
    /** `YYYY-MM-DD`. */
    val published: String,
    val imageUrl: String? = null,
    /** 3.1: the first lines of the post. */
    val summary: String = "",
    /** 3.2: the post's first paragraph. */
    val intro: String = "",
    /** 3.2: the weekly posts' ranking; empty for other posts. */
    val ranked: List<RankedEntry> = emptyList(),
    /** The post on the source, for Share and Open. */
    val url: String? = null,
)

/** One place in a weekly ranking: a movie or an idol. */
sealed interface RankedEntry {
    val rank: Int

    data class MovieEntry(override val rank: Int, val movie: Movie) : RankedEntry
    data class IdolEntry(override val rank: Int, val idol: Idol) : RankedEntry
}

// Hentai --------------------------------------------------------------------------------------------------------

data class HentaiTitle(
    val id: String,
    val title: String,
    val studio: String,
    val year: Int,
    val views: Long,
    val isNew: Boolean = false,
    val uncensored: Boolean = false,
    val coverUrl: String? = null,
    val posterUrl: String? = null,
    val episodes: List<Episode> = emptyList(),
    val tags: List<String> = emptyList(),
    /** H.7 stats: rating in percent. */
    val rating: Int = 0,
    val likes: Long = 0,
    val downloads: Long = 0,
    /** "2024-08-09". [added] is when the source uploaded it (H.3 "Newest upload"). */
    val released: String = "",
    val added: String = "",
    val synopsis: String = "",
    val altNames: List<String> = emptyList(),
    /** H.5 shelf: "Fall 2025". */
    val season: String = "",
    /** H.7 "More from <series>". */
    val series: String? = null,
    /** H.7 badges; null until the source says (hanime: the title's page, [HentaiRepository.details]). */
    val quality: String? = "FHD 1080p",
    val subtitles: String? = "EN",
    val dub: String? = "JP",
    /** H.7 / H.8 storyboard frames. */
    val frames: Int = 14,
    /** H.3 "Trending": views per day. */
    val trending: Int = 0,
    /** H.8: the sprite the Preview frames are cut from; null until [HentaiRepository.details] reads it. */
    val storyboard: Storyboard? = null,
    /** This title's own episode, when the source lists each episode as a title of its own (hanime); null: the first. */
    val episode: Int? = null,
    /** The title on the source's site (H.7 "Open site"); null: the site's home page. */
    val siteUrl: String? = null,
    /** H.7 Similar as the source ranks it (title ids); empty: the screen picks titles that share tags. */
    val similarIds: List<String> = emptyList(),
    /** Upload and release time (epoch ms) for sorting; 0 when only the dates are known. */
    val addedMs: Long = 0,
    val releasedMs: Long = 0,
    /** H.3 Rating sort as the source ranks it (titles with few votes below the rest); null: [rating]. */
    val ratingRank: Double? = null,
)

/** A sprite of [columns] × [rows] frames, the first [tiles] used (H.8 storyboard). */
data class Storyboard(val url: String, val columns: Int, val rows: Int, val tiles: Int)

/** What only the title's page on the site has (H.7 badges and other names, H.8 storyboard). */
data class HentaiDetails(
    val durationMs: Long? = null,
    /** `FHD 1080p`, `23 min`, `Sub EN`, `Dub JP`. */
    val badges: List<String> = emptyList(),
    val altNames: List<String> = emptyList(),
    val synopsis: List<String> = emptyList(),
    val storyboard: Storyboard? = null,
)

enum class HentaiOrder { UPLOADED, RELEASED, VIEWS, LIKES, RATING, DOWNLOADS, TRENDING, NAME, RELEVANCE }

/** H.3 / H.4 / H.6: the catalogue query the source answers (tags and/or, exclusions, studios, years, sort). */
data class HentaiFilter(
    val query: String? = null,
    val includeTags: Set<String> = emptySet(),
    /** Included tags must all match (true) or any of them (false). */
    val matchAll: Boolean = true,
    val excludeTags: Set<String> = emptySet(),
    val studios: Set<String> = emptySet(),
    /** null: both; true: uncensored only; false: censored only. */
    val uncensored: Boolean? = null,
    val years: IntRange? = null,
    /** H.7 series grouping ("More from <series>"). */
    val series: String? = null,
    val order: HentaiOrder = HentaiOrder.UPLOADED,
    val descending: Boolean = true,
)

data class Episode(
    val number: Int,
    val title: String,
    val durationMs: Long,
    val videoUrl: String? = null,
    val released: String = "",
    /** The title this episode is, when each episode is its own title (hanime). */
    val titleId: String? = null,
    /** A 16:9 still for the episode list (hanime: the episode's poster). */
    val imageUrl: String? = null,
)

/** H.2 / H.4 tag groups. */
enum class HentaiTagCategory { FORMAT, STORY, CHARACTERS, PAIRING, ACTS, FETISH, OTHER }

/** A Hentai tag with its group and how many titles carry it (H.2 "HD · 2,014 titles"). */
data class HentaiTag(
    val name: String,
    val category: HentaiTagCategory,
    val count: Int,
    /** The source's one-line description and tall picture (H.2 tag cards). */
    val description: String? = null,
    val imageUrl: String? = null,
)

// Shared --------------------------------------------------------------------------------------------------------

/** A titled row of items on a home screen ("Continue listening", "Trending this week"…). */
data class Shelf<T>(val title: String, val items: List<T>, val key: String? = null)

/** One page of a longer list. [page] starts at 1; [lastPage] and [total] when the source says. */
data class Paged<T>(val items: List<T>, val page: Int, val hasMore: Boolean, val lastPage: Int? = null, val total: Int? = null)

/**
 * A video or audio stream and what the player needs to open it (headers such as a Referer; for one chapter of a long
 * file, where it starts and ends). [expiresAtMs]: ask again after this (jav.guru links expire).
 */
data class VideoStream(val request: app.echo.core.model.music.StreamRequest, val expiresAtMs: Long? = null)
