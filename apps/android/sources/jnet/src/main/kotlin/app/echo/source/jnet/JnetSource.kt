package app.echo.source.jnet

import app.echo.core.Clock
import app.echo.core.Limits
import app.echo.core.SourceError
import app.echo.core.http.EchoHttp
import app.echo.core.model.music.Album
import app.echo.core.model.music.Artist
import app.echo.core.model.music.AsmrSource
import app.echo.core.model.music.EchoMediaItem
import app.echo.core.model.music.Feed
import app.echo.core.model.music.NetworkRequest
import app.echo.core.model.music.Page
import app.echo.core.model.music.PagedData
import app.echo.core.model.music.QuickSearchItem
import app.echo.core.model.music.SettingKeys
import app.echo.core.model.music.Shelf
import app.echo.core.model.music.SourceSettings
import app.echo.core.model.music.SourceType
import app.echo.core.model.music.StreamMedia
import app.echo.core.model.music.StreamSource
import app.echo.core.model.music.Streamable
import app.echo.core.model.music.PopularSearch
import app.echo.core.model.music.Track
import app.echo.core.model.music.WorkList
import app.echo.core.model.music.browseCategory
import app.echo.core.model.music.categoriesShelf
import app.echo.core.model.music.itemShelf
import app.echo.core.model.music.itemsShelf
import app.echo.core.text.encodeURIComponent
import app.echo.core.translation.Languages
import app.echo.core.translation.TitleTranslator
import okhttp3.OkHttpClient

/**
 * jasmr.net as an ASMR source, through its JSON API (`extension/jnet/jnet.extension.ts`). Works are albums, tracks
 * are chapters of the work's one audio file, circles are artists. No login, library, playlists, likes, radio or
 * lyrics.
 *
 * @param http the shared client; this source makes its own copy with jasmr.net's timeouts.
 * @param translate the shared list translator (null: titles stay as the site gives them).
 */
public class JnetSource(
    http: OkHttpClient,
    translate: (suspend (List<String>, app.echo.core.translation.TranslationLanguage) -> Map<String, String>?)?,
    gapMs: Long = Limits.JNET_REQUEST_GAP_MS,
    cacheTtlMs: Long = Limits.JNET_CACHE_TTL_MS,
    clock: Clock = Clock.System,
) : AsmrSource {
    @Volatile private var settings: SourceSettings? = null

    private val client = JnetClient(
        EchoHttp.source(http, Limits.JNET_CONNECT_TIMEOUT_MS, Limits.JNET_RESPONSE_TIMEOUT_MS),
        gapMs,
        cacheTtlMs,
        clock,
    )
    private val translator = TitleTranslator({ settings }, translate ?: { _, _ -> null })

    override fun setSettings(settings: SourceSettings) {
        this.settings = settings
    }

    // feeds

    override suspend fun loadHomeFeed(): Feed<Shelf> = Feed.of(PagedData.single { homeShelves() })

    override suspend fun loadSearchFeed(query: String): Feed<Shelf> = searchFeed(SearchParams(query, Sort.RELEVANCE))

    override suspend fun loadList(list: WorkList): Feed<Shelf>? = when (list) {
        WorkList.TRENDING -> searchFeed(SearchParams(null, Sort.VIEWS, "month"))
        WorkList.POPULAR -> searchFeed(SearchParams(null, Sort.LIKES))
        WorkList.NEW -> searchFeed(SearchParams(null, Sort.DATE))
        WorkList.RANDOM -> randomFeed()
        WorkList.RECOMMENDED -> null
    }

    override suspend fun quickSearch(query: String): List<QuickSearchItem> =
        searchPage(SearchParams(query, Sort.RELEVANCE), 1, QUICK_SEARCH_LIMIT).albums.map { QuickSearchItem.Media(it, searched = false) }

    override suspend fun popularSearches(): List<PopularSearch> {
        val top = JnetSchemas.tags(client.json("/api/v1/tags")).sortedByDescending { it.videoCount ?: 0 }.take(QUICK_SEARCH_LIMIT + 2)
        return texts(top.map { it.name }).filter { it.isNotEmpty() }.map { PopularSearch(it, it) }
    }

    // albums and artists

    override suspend fun loadAlbum(album: Album): Album = work(JnetIds.workCodeOf(album.id)).album

    override suspend fun loadAlbumFeed(album: Album): Feed<Shelf>? {
        val related = video(JnetIds.workCodeOf(album.id)).related.orEmpty()
        if (related.isEmpty()) return null
        val albums = summaryAlbums(related)
        return Feed.of(PagedData.single { listOf(itemsShelf("related", "Related", albums)) })
    }

    override suspend fun loadAlbumTracks(album: Album): Feed<Track> = Feed.of(
        PagedData.single {
            val (video, work, titles) = work(JnetIds.workCodeOf(album.id))
            JnetMappers.videoToTracks(video, work, titles)
        },
    )

    override suspend fun loadArtist(artist: Artist): Artist = artist

    override suspend fun loadArtistFeed(artist: Artist): Feed<Shelf> {
        val name = JnetIds.circleNameOf(artist.id) ?: return Feed.of(PagedData.empty())
        return searchFeed(SearchParams("+\"$name\"", Sort.DATE))
    }

    // tracks and streams

    override suspend fun loadTrack(track: Track): Track = track

    override suspend fun loadStreamableMedia(streamable: Streamable): StreamMedia {
        val url = JnetIds.decodeStreamId(streamable.id) ?: throw SourceError.BadRequest("This stream cannot be opened.")
        return StreamMedia.Server(
            listOf(
                StreamSource.Http(
                    NetworkRequest(url, mapOf("User-Agent" to EchoHttp.APP_USER_AGENT)),
                    type = SourceType.Progressive,
                ),
            ),
        )
    }

    override fun shareUrl(item: EchoMediaItem): String =
        "${JnetIds.SITE}/search?q=${encodeURIComponent(JnetIds.workCodeOf(item.id))}"

    // helpers

    private enum class Sort(val id: String) {
        RELEVANCE("relevanceDescending"),
        DATE("dateDescending"),
        LIKES("likesDescending"),
        VIEWS("viewsDescending"),
    }

    private data class SearchParams(val search: String?, val sort: Sort, val date: String = "alltime")

    private data class SearchResult(val albums: List<Album>, val total: Long)

    private data class Work(val video: Video, val album: Album, val trackTitles: List<String>)

    private fun languageCode(): String = Languages.forCode(settings?.getString(SettingKeys.TRANSLATION_LANGUAGE)).code

    /**
     * The text to show for each localized value, in order. Pieces the site doesn't translate into the chosen
     * language go through the shared translator, in one batch.
     */
    private suspend fun texts(values: List<Localized?>): List<String> {
        val code = languageCode()
        val picks = values.map { JnetMappers.pickText(it, code) }
        val pending = picks.filter { it.needsTranslation }.map { it.text }
        val translated: (String) -> String = if (pending.isNotEmpty()) translator.lookup(pending) else { s -> s }
        return picks.map { if (it.needsTranslation) translated(it.text) else it.text }
    }

    private suspend fun homeShelves(): List<Shelf> {
        val home = JnetSchemas.home(client.json("/api/v1/home"))
        val shelves = mutableListOf<Shelf>()
        for (bucket in home.buckets) {
            val albums = summaryAlbums(bucket.videos)
            if (albums.isNotEmpty()) shelves += itemsShelf("bucket:${bucket.key}", bucket.title, albums)
        }
        val latest = SearchParams(null, Sort.DATE)
        val liked = SearchParams(null, Sort.LIKES)
        shelves += itemsShelf("latest", "Latest", searchPage(latest, 1).albums, searchFeed(latest))
        shelves += itemsShelf("liked", "Most liked", searchPage(liked, 1).albums, searchFeed(liked))

        val tags = JnetSchemas.tags(client.json("/api/v1/tags"))
        // Stable sort, most used first (Array.prototype.sort is stable too).
        val top = tags.sortedByDescending { it.videoCount ?: 0 }.take(HOME_TAGS)
        val titles = texts(top.map { it.name })
        val categories = top.mapIndexed { i, tag ->
            val title = titles[i].ifEmpty { "Tag ${tag.id}" }
            browseCategory(
                "tag:${tag.id}",
                title,
                searchFeed(SearchParams(titles[i], Sort.RELEVANCE)),
                "${tag.videoCount ?: 0}",
            )
        }
        if (categories.isNotEmpty()) shelves += categoriesShelf("tags", "Tags", categories, "By number of works")
        return shelves
    }

    /** A continuous feed of search results, one item per work. */
    private fun searchFeed(params: SearchParams): Feed<Shelf> = Feed.of(
        PagedData.continuous { continuation ->
            val page = continuation?.toIntOrNull() ?: 1
            val (albums, total) = searchPage(params, page)
            Page(albums.map(::itemShelf), if (page.toLong() * PAGE_SIZE < total) (page + 1).toString() else null)
        },
    )

    /** The site has no shuffle: its whole list, a random page at a time, each page shuffled. */
    private fun randomFeed(): Feed<Shelf> {
        val all = SearchParams(null, Sort.DATE)
        var pages: List<Int>? = null
        return Feed.of(
            PagedData.continuous { continuation ->
                val order = pages ?: (1..((searchPage(all, 1).total + PAGE_SIZE - 1) / PAGE_SIZE).toInt().coerceAtLeast(1)).shuffled().also { pages = it }
                val at = continuation?.toIntOrNull() ?: 0
                val albums = searchPage(all, order[at]).albums.shuffled()
                Page(albums.map(::itemShelf), if (at + 1 < order.size) (at + 1).toString() else null)
            },
        )
    }

    private suspend fun searchPage(params: SearchParams, page: Int, limit: Int = PAGE_SIZE): SearchResult {
        val query = listOf(
            "page" to page.toString(),
            "limit" to limit.toString(),
            "r18" to "true",
            "r15" to "true",
            "all" to "true",
            "type" to "video",
            "date" to params.date,
            "min" to "0",
            "max" to "6000",
            "tracks" to "false",
            "exclude" to "",
            "search" to (params.search ?: ""),
            "sort" to params.sort.id,
        ).joinToString("&") { (k, v) -> "$k=${formEncode(v)}" }
        val result = JnetSchemas.search(client.json("/api/v1/search?$query"))
        return SearchResult(summaryAlbums(result.results), result.totalCount)
    }

    /** Works from a list as albums, with their titles in the chosen language. */
    private suspend fun summaryAlbums(works: List<WorkSummary>): List<Album> {
        val titles = texts(works.map { it.title })
        return works.mapIndexed { i, work ->
            JnetMappers.summaryToAlbum(
                work,
                AlbumText(
                    title = titles[i].ifEmpty { work.rjCode },
                    originalTitle = work.title?.japanese?.ifEmpty { null } ?: titles[i].ifEmpty { work.rjCode },
                ),
            )
        }
    }

    private suspend fun video(code: String): Video = JnetSchemas.video(client.json("/api/v1/videos?code=${encodeURIComponent(code)}"))

    /** A work with its album (localized title, description) and the titles of its tracks. */
    private suspend fun work(code: String): Work {
        val video = video(code)
        val all = texts(listOf(video.title, video.description) + video.tracks.orEmpty().map { it.title })
        val shown = all[0].ifEmpty { video.rjCode }
        val album = JnetMappers.videoToAlbum(
            video,
            AlbumText(shown, video.title.japanese?.ifEmpty { null } ?: shown),
            JnetMappers.plainDescription(all[1]).ifEmpty { null },
        )
        return Work(video, album, all.drop(2))
    }

    public companion object {
        /** Works per page of search results (the site's own page size). */
        public const val PAGE_SIZE: Int = 24

        /** Tags shown on the home screen, most used first. */
        public const val HOME_TAGS: Int = 40
        public const val QUICK_SEARCH_LIMIT: Int = 8

        /** `URLSearchParams` encoding: space as `+`, everything but `*-._` and alphanumerics escaped. */
        internal fun formEncode(value: String): String = java.net.URLEncoder.encode(value, Charsets.UTF_8)
    }
}
