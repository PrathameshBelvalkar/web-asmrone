package app.echo.data.repository

import app.echo.data.model.ArtistPage
import app.echo.data.model.FeedPeriod
import app.echo.data.model.GenreGroup
import app.echo.data.model.HentaiTag
import app.echo.data.model.Lyric
import app.echo.data.model.MovieList
import app.echo.data.model.AsmrFeedKind
import app.echo.data.model.AsmrHome
import app.echo.data.model.AsmrSearchResults
import app.echo.data.model.Gallery
import app.echo.data.model.MangaRange
import app.echo.data.model.TagGalleries
import app.echo.data.model.HentaiTitle
import app.echo.data.model.Idol
import app.echo.data.model.IdolProfile
import app.echo.data.model.MovieKind
import app.echo.data.model.MovieOrder
import app.echo.data.model.Movie
import app.echo.data.model.NewsCategory
import app.echo.data.model.NewsPost
import app.echo.data.model.Shelf
import app.echo.data.model.SuggestedSearch
import app.echo.data.model.Tag
import app.echo.data.model.Track
import app.echo.data.model.Work
import app.echo.core.model.music.StreamRequest
import app.echo.data.model.HentaiDetails
import app.echo.data.model.HentaiFilter
import app.echo.data.model.IdolFilter
import app.echo.data.model.Paged
import app.echo.data.model.TagKind
import app.echo.data.model.TagSort
import app.echo.data.model.VideoStream
import kotlinx.coroutines.flow.Flow

/*
 * One repository per section (design.md §5.3). Each call is a cold Flow that emits Loading, then Content / Empty /
 * Error. The fake implementations serve FakeCatalog; the real ones will wrap the :services scrapers.
 */

interface AsmrRepository {
    /** Emits again as rows arrive. */
    fun home(): Flow<Load<AsmrHome>>
    fun work(id: String): Flow<Load<Work>>
    /** By id or by name (work chips carry names). */
    fun artist(id: String): Flow<Load<ArtistPage>>
    /** 1.6: the pages of works after the one in [artist] (2, 3 …, in order). */
    fun artistWorks(id: String, page: Int): Flow<Load<Paged<Work>>>
    /** 1.3: a page of results (the first is 1; the next ones in order). */
    fun search(query: String, page: Int = 1): Flow<Load<AsmrSearchResults>>
    /** Whether [search] finds single tracks (the real sites list works only). */
    val searchesTracks: Boolean
    /** 1.2 TRENDING chips. */
    fun trendingSearches(): Flow<List<SuggestedSearch>>
    /** 1.2 SUGGESTIONS while typing. */
    fun suggestions(query: String): Flow<List<String>>
    /** 1.4 Feed: a page of a list (the first is 1; the next ones in order). */
    fun feed(kind: AsmrFeedKind, period: FeedPeriod, page: Int = 1): Flow<Load<Paged<Work>>>
    /** Whether [feed] can be limited to a period (no real site can). */
    val feedHasPeriods: Boolean
    /** The artist page of a track ("Go to artist"), or null when its site has none. */
    suspend fun artistId(track: Track): String?
    /** 1.10 synced lyrics of a track; empty when it has none. */
    fun lyrics(track: Track): Flow<List<Lyric>>
    /** 1.5 "More like this". */
    fun similar(workId: String): Flow<Load<List<Work>>>
    /**
     * What the player opens for a track (resolved lazily, one item ahead; PLAN.md §10.3). The whole [track], so a
     * track saved in a playlist can be found again through its work.
     */
    fun stream(track: Track): Flow<Load<StreamRequest>>
}

interface MangaRepository {
    /** 2.1: tab 0 New · 1 Popular, in one [language] ("JP", "EN", "ZH"; null for all). Pages start at 1. */
    fun browse(tab: Int, language: String?, page: Int): Flow<Load<Paged<Gallery>>>
    fun search(query: String, language: String?, page: Int): Flow<Load<Paged<Gallery>>>
    fun gallery(id: String): Flow<Load<Gallery>>
    /** 2.4: the galleries of a tag, artist, … by [GalleryTag.id]. */
    fun byTag(id: String, range: MangaRange, page: Int): Flow<Load<TagGalleries>>
    /** 2.3 / 2.11 index pages: names of one [kind], from [letter] (`a`–`z`, `#`; null for all). [page] starts at 1. */
    fun tagIndex(kind: TagKind, letter: Char?, sort: TagSort, page: Int): Flow<Load<Paged<Tag>>>
    /** Names of [kind] that contain [query], best first. */
    fun searchTags(kind: TagKind, query: String): Flow<Load<List<Tag>>>
}

/**
 * JAV (javdatabase for the catalogue, jav.guru for streams). Lists come a page at a time ([page] starts at 1), already
 * filtered and sorted by the source, with the content rules applied.
 */
interface JavRepository {
    /** 3.1: the blog, or one category of it. */
    fun news(category: NewsCategory?, page: Int): Flow<Load<Paged<NewsPost>>>

    /** 3.2: a whole post, with the weekly ranking. */
    fun newsPost(id: String): Flow<Load<NewsPost>>

    /** 3.3: released movies newest first, or ([upcoming]) announced ones soonest first. */
    fun latest(kind: MovieKind, upcoming: Boolean, page: Int): Flow<Load<Paged<Movie>>>

    /** 3.4: every movie of one kind, in the source's order. */
    fun movies(kind: MovieKind, order: MovieOrder, page: Int): Flow<Load<Paged<Movie>>>

    /** 3.5: the movies of a list. [filter] is `genre:<slug>`, `studio:<slug>` or `director:<slug>`. */
    fun movieList(filter: String, page: Int): Flow<Load<MovieList>>

    /** 3.6: the whole movie. */
    fun movie(id: String): Flow<Load<Movie>>

    /** 3.8 with the filter sheet. */
    fun idols(filter: IdolFilter, page: Int): Flow<Load<Paged<Idol>>>

    /** 3.9: the profile and a page of her movies; [solo] only those where she is the one actress. */
    fun idol(id: String, solo: Boolean, page: Int): Flow<Load<IdolProfile>>

    /** 3.10: genres in their groups. */
    fun genreGroups(): Flow<Load<List<GenreGroup>>>

    /** 3.11 Movies. */
    fun search(query: String, kind: MovieKind, page: Int): Flow<Load<Paged<Movie>>>

    /** 3.11 Idols. */
    fun searchIdols(query: String, page: Int): Flow<Load<Paged<Idol>>>

    /** 3.7 Theater: the full-movie stream. Resolved only when Watch is pressed. */
    fun stream(movieId: String): Flow<Load<VideoStream>>
}

interface HentaiRepository {
    fun home(): Flow<Load<List<Shelf<HentaiTitle>>>>
    fun titles(page: Int): Flow<Load<List<HentaiTitle>>>
    fun title(id: String): Flow<Load<HentaiTitle>>
    fun search(query: String): Flow<Load<List<HentaiTitle>>>
    fun seasons(): Flow<Load<List<Shelf<HentaiTitle>>>>
    /** H.3 / H.4: the whole catalogue; the screen sorts and filters it. */
    fun catalog(): Flow<Load<List<HentaiTitle>>>
    /** H.2 / H.4 tags with their groups and counts. */
    fun tags(): Flow<Load<List<HentaiTag>>>
    /** H.2 "Studios & brands", H.6 STUDIOS: studio names with title counts. */
    fun studios(): Flow<Load<List<Tag>>>
    /** H.7 / H.8: what only the title's page has (storyboard, other names, badges). */
    fun details(id: String): Flow<Load<HentaiDetails>>
    /** H.3 / H.4 / H.6: one page of the catalogue, filtered and sorted by the source. [page] starts at 1. */
    fun filtered(filter: HentaiFilter, page: Int): Flow<Load<Paged<HentaiTitle>>>
    /** H.11 Theater: an episode's video. [episode] starts at 1. */
    fun stream(id: String, episode: Int): Flow<Load<VideoStream>>
    /** H.1 "3 new titles": how many titles each catalogue update added, as updates arrive. */
    fun newTitles(): Flow<Int>
}
