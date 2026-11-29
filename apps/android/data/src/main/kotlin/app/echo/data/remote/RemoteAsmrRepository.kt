package app.echo.data.remote

import app.echo.core.SourceError
import app.echo.core.SourceId
import app.echo.core.cache.LruCache
import app.echo.core.http.ImageHeaders
import app.echo.core.model.music.Album
import app.echo.core.model.music.Feed
import app.echo.core.model.music.ImageHolder
import app.echo.core.model.music.Lyric as SourceLyric
import app.echo.core.model.music.Shelf as SourceShelf
import app.echo.core.model.music.SourceSettings
import app.echo.core.model.music.SourceType
import app.echo.core.model.music.StreamMedia
import app.echo.core.model.music.StreamRequest
import app.echo.core.model.music.StreamSource
import app.echo.core.model.music.Track as SourceTrack
import app.echo.core.model.music.QuickSearchItem
import app.echo.core.model.music.SettingKeys
import app.echo.core.text.decodeURIComponent
import app.echo.data.model.Artist
import app.echo.data.model.ArtistKind
import app.echo.data.model.ArtistPage
import app.echo.data.model.AsmrHome
import app.echo.data.model.AsmrSearchResults
import app.echo.data.model.FeedPeriod
import app.echo.data.model.Lyric
import app.echo.data.model.Settings
import app.echo.data.model.Shelf
import app.echo.data.model.Track
import app.echo.data.model.Work
import app.echo.data.repository.AsmrRepository
import app.echo.data.repository.Load
import app.echo.data.repository.SettingsRepository
import app.echo.services.AsmrService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * ASMR from the four real sites (asmr.one, japaneseasmr.com, jasmr.net, hentaiasmr.moe), through [AsmrService].
 * Feeds (home, search, feed tabs, suggestions) come from the source picked last in 0.1; a work, artist, track or
 * stream goes to the source that owns its id. Source albums and tracks become the screens' [Work] and [Track].
 *
 * @param imageHeaders where cover headers are registered (jasmr's covers need its Referer), so Coil sends them.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteAsmrRepository(
    private val settings: SettingsRepository,
    private val service: AsmrService,
    private val imageHeaders: ImageHeaders? = null,
    private val onUnexpected: (Throwable) -> Unit = {},
) : AsmrRepository {
    /** Source tracks by id, from the works loaded, so the player can resolve a track's stream and lyrics. */
    private val tracks = LruCache<String, SourceTrack>(2_000)

    /** Artist names by id, from the works seen (the artist page opens by id). */
    private val artistNames = LruCache<String, String>(2_000)

    private val active: Flow<SourceId> = settings.settings.map { AsmrRouting.active(it.lastSourceId) }.distinctUntilChanged()

    private fun <T> load(block: suspend () -> T?): Flow<Load<T>> = sourceLoad(onUnexpected) {
        service.setSettings(sourceSettings(settings.settings.first()))
        block()
    }

    private fun <T> loadFromActive(block: suspend (SourceId) -> T?): Flow<Load<T>> = active.flatMapLatest { source -> load { block(source) } }

    // 1.1 Home and 1.4 Feed

    override fun home(tab: Int): Flow<Load<AsmrHome>> = loadFromActive { source ->
        val shelves = firstPages(service.forSource(source).loadHomeFeed(), HOME_PAGES)
        val rows = shelves.filterIsInstance<SourceShelf.Items>().mapNotNull { shelf ->
            val works = shelf.list.filterIsInstance<Album>().map { toWork(it) }
            if (works.isEmpty()) null else shelf.id to Shelf(shelf.title, works)
        }
        if (rows.isEmpty()) return@loadFromActive null
        val featured = rows.firstOrNull { it.first == "featured" } ?: rows.first()
        // No source lists single tracks on its front page: Trending tracks stays hidden.
        AsmrHome(featured = featured.second.items, trending = emptyList(), shelves = rows.map { it.second })
    }

    /** Tab 1 Popular · 2 New · 3 Recommended: the source's own row for it, with its See all page. */
    override fun feed(tab: Int, period: FeedPeriod): Flow<Load<List<Work>>> = loadFromActive { source ->
        val id = FEED_ROWS[source]?.getOrNull(tab - 1) ?: throw SourceError.NotSupported("feed tab $tab on ${source.id}")
        val feed = service.forSource(source).loadHomeFeed()
        val shelf = firstPages(feed, HOME_PAGES).filterIsInstance<SourceShelf.Items>().firstOrNull { it.id == id }
            ?: throw SourceError.NotSupported("feed tab $tab on ${source.id}")
        val more = shelf.more?.load(1)?.shelves.orEmpty().mapNotNull { (it as? SourceShelf.Item)?.media as? Album }
        (shelf.list.filterIsInstance<Album>() + more).distinctBy { it.id }.map { toWork(it) }
    }

    // 1.5 Work

    override fun work(id: String): Flow<Load<Work>> = load {
        val album = service.loadAlbum(Album(id = id, title = ""))
        val list = service.loadAlbumTracks(album)?.pagedDataOfFirst()?.loadAll().orEmpty()
        list.forEach { tracks[it.id] = it }
        toWork(album, list)
    }

    override fun similar(workId: String): Flow<Load<List<Work>>> = load {
        val feed = service.loadAlbumFeed(Album(id = workId, title = "")) ?: return@load emptyList()
        firstPages(feed, 1).filterIsInstance<SourceShelf.Items>().firstOrNull { it.id == "related" }
            ?.list?.filterIsInstance<Album>()?.map { toWork(it) }.orEmpty()
    }

    // 1.6 Artist

    override fun artist(id: String): Flow<Load<ArtistPage>> = load {
        val name = artistNames[id] ?: nameFromId(id)
        val feed = service.loadArtistFeed(app.echo.core.model.music.Artist(id = id, name = name))
        val works = firstPages(feed, 1).albums().map { toWork(it) }
        if (works.isEmpty()) return@load null
        val kind = if (":cat:" in id || ":circle:" in id) ArtistKind.CIRCLE else ArtistKind.VOICE_ACTOR
        val others = works.flatMap { w ->
            listOfNotNull(w.circleId?.let { it to w.circle }) + w.voiceActorIds.zip(w.voiceActors)
        }.filter { it.first != id }.distinctBy { it.first }.take(APPEARS_WITH)
        ArtistPage(
            artist = Artist(id, artistNames[id] ?: name, works.size, kind = kind),
            // The sites list an artist's works newest first, with no separate popular order.
            popular = works,
            latest = works,
            appearsWith = others.map { (otherId, otherName) -> Artist(otherId, otherName, works.count { otherId in it.voiceActorIds || it.circleId == otherId }) },
        )
    }

    // 1.2 / 1.3 Search

    override fun search(query: String): Flow<Load<AsmrSearchResults>> = loadFromActive { source ->
        val works = firstPages(service.forSource(source).loadSearchFeed(query), 1).albums().map { toWork(it) }
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        val artists = works.flatMap { w -> w.voiceActorIds.zip(w.voiceActors) + listOfNotNull(w.circleId?.let { it to w.circle }) }
            .distinctBy { it.first }
            .filter { (_, name) -> words.any { it in name.lowercase() } }
            .map { (artistId, name) -> Artist(artistId, name, works.count { artistId in it.voiceActorIds || it.circleId == artistId }) }
        AsmrSearchResults(works = works, artists = artists, tracks = emptyList())
    }

    override fun trendingSearches(): Flow<List<String>> = flow { emit(emptyList()) }

    override fun suggestions(query: String): Flow<List<String>> = active.flatMapLatest { source ->
        flow {
            if (query.isBlank()) {
                emit(emptyList())
                return@flow
            }
            service.setSettings(sourceSettings(settings.settings.first()))
            val items = service.forSource(source).quickSearch(query)
            emit(
                items.map { item ->
                    when (item) {
                        is QuickSearchItem.Query -> item.query.replace(SPACES, " ").trim()
                        is QuickSearchItem.Media -> (item.media as? Album)?.title ?: item.media.id
                    }
                }.filter { it.isNotEmpty() }.distinct().take(SUGGESTIONS),
            )
        }.catch { e -> if (e is CancellationException) throw e else emit(emptyList()) }
    }

    // 1.10 Lyrics and the player's streams

    override fun lyrics(track: Track): Flow<List<Lyric>> = flow {
        val source = sourceTrack(track)
        val found = service.searchTrackLyrics(source).pagedDataOfFirst().loadAll().firstOrNull()
        val lyrics = found?.let { if (it.lyrics == null) service.loadLyrics(it) else it }?.lyrics
        emit((lyrics as? SourceLyric.Timed)?.list.orEmpty().map { Lyric(it.startTime, it.text) })
    }.catch { e -> if (e is CancellationException) throw e else emit(emptyList()) }

    override fun stream(track: Track): Flow<Load<StreamRequest>> = load {
        val source = sourceTrack(track)
        val streamable = source.streamables.firstOrNull() ?: throw SourceError.NoVideo("No stream for this track.")
        val media = service.loadStreamableMedia(streamable) as? StreamMedia.Server ?: throw SourceError.NoVideo()
        val http = media.sources.filterIsInstance<StreamSource.Http>().firstOrNull() ?: throw SourceError.NoVideo()
        StreamRequest(
            url = http.request.url,
            headers = http.request.headers,
            type = if (http.type == SourceType.HLS) StreamRequest.Type.HLS else StreamRequest.Type.PROGRESSIVE,
            startMs = track.startMs ?: source.extras["start"]?.toDoubleOrNull()?.let { (it * 1000).toLong() },
            endMs = track.endMs ?: source.extras["end"]?.toDoubleOrNull()?.let { (it * 1000).toLong() },
        )
    }

    // helpers

    /** The source track for a UI track: from the works loaded, else by loading its work again. */
    private suspend fun sourceTrack(track: Track): SourceTrack {
        tracks[track.id]?.let { return it }
        service.setSettings(sourceSettings(settings.settings.first()))
        val album = Album(id = track.workId, title = "")
        val list = service.loadAlbumTracks(service.loadAlbum(album))?.pagedDataOfFirst()?.loadAll().orEmpty()
        list.forEach { tracks[it.id] = it }
        return list.firstOrNull { it.id == track.id } ?: throw SourceError.NotFound("track ${track.id}")
    }

    /** Shelves from the first [pages] pages of a feed (some sources add one row per page). */
    private suspend fun firstPages(feed: Feed<SourceShelf>, pages: Int): List<SourceShelf> {
        val paged = feed.pagedDataOfFirst()
        val out = mutableListOf<SourceShelf>()
        var continuation: String? = null
        repeat(pages) {
            val page = paged.loadPage(continuation)
            out += page.data
            continuation = page.continuation ?: return out
        }
        return out
    }

    private fun List<SourceShelf>.albums(): List<Album> = mapNotNull { (it as? SourceShelf.Item)?.media as? Album }

    /** A source album (and its tracks) as the screens' work. */
    private fun toWork(album: Album, list: List<SourceTrack> = emptyList()): Work {
        val owner = AsmrRouting.ownerOf(album.id)
        val circleArtist = album.artists.firstOrNull { ":cat:" in it.id || ":circle:" in it.id }
        val castArtists = album.artists.filter { it != circleArtist }
        val circle = when {
            circleArtist != null -> circleArtist.name
            owner == SourceId.ASMRONE -> album.subtitle?.takeUnless { STARS.matches(it) }.orEmpty()
            else -> ""
        }
        // asmr.one's artists are its voice actors, opened by name ($va:name$); the other sites have artist ids.
        val cast = when {
            owner == SourceId.ASMRONE -> castArtists.map { it.name to it.name }
            castArtists.isNotEmpty() -> castArtists.map { it.id to it.name }
            owner == SourceId.JASMR -> album.subtitle?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }?.map { it to it }.orEmpty()
            else -> emptyList()
        }
        (listOfNotNull(circleArtist) + castArtists).forEach { artistNames[it.id] = it.name }
        val cover = coverUrl(album.cover)
        val tags = when (owner) {
            SourceId.ASMRONE -> album.description?.lineSequence()?.firstOrNull { it.startsWith("Tags: ") }
                ?.removePrefix("Tags: ")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            SourceId.JNET -> album.subtitle?.split(" · ").orEmpty()
            else -> emptyList()
        }
        val code = album.extras["rjCode"] ?: album.extras["slug"]?.let { RJ_CODE.find(it) }?.value?.uppercase()
        val uiTracks = list.map { toTrack(it, album, owner, cover) }
        return Work(
            id = album.id,
            title = album.title,
            circle = circle,
            voiceActors = cast.map { it.second },
            code = code,
            coverUrl = cover,
            tags = tags,
            description = album.description,
            tracks = uiTracks,
            // hentaiasmr.moe gives the work's length but not each MP3's: use the work's when the tracks don't add up.
            totalDurationMs = uiTracks.sumOf { it.durationMs }.takeIf { it > 0 } ?: album.duration ?: 0,
            circleId = circleArtist?.id,
            voiceActorIds = cast.map { it.first },
        )
    }

    private fun toTrack(track: SourceTrack, album: Album, owner: SourceId, cover: String?): Track = Track(
        id = track.id,
        workId = album.id,
        sourceId = owner.id,
        title = track.title,
        artist = album.artists.firstOrNull()?.name ?: album.subtitle.orEmpty(),
        coverUrl = coverUrl(track.cover) ?: cover,
        durationMs = track.duration ?: 0,
        startMs = track.extras["start"]?.toDoubleOrNull()?.let { (it * 1000).toLong() },
        endMs = track.extras["end"]?.toDoubleOrNull()?.let { (it * 1000).toLong() },
    )

    /** The image's address; its headers (a Referer) go to [imageHeaders] for its host. */
    private fun coverUrl(image: ImageHolder?): String? {
        val network = image as? ImageHolder.Network ?: return null
        val url = network.request.url
        if (network.request.headers.isNotEmpty()) url.toHttpUrlOrNull()?.host?.let { imageHeaders?.register(it, network.request.headers) }
        return url
    }

    /** A readable name from an artist id, for an artist page opened before its works were seen. */
    private fun nameFromId(id: String): String = when {
        id.startsWith("jnet:circle:") -> decodeURIComponent(id.removePrefix("jnet:circle:"))
        ":cat:" in id || ":actor:" in id -> decodeURIComponent(id.substringAfterLast(':')).replace('-', ' ')
        else -> id
    }

    companion object {
        /** Home rows: enough feed pages for the sources that add one row per page (hentaiasmr.moe). */
        private const val HOME_PAGES = 4
        private const val APPEARS_WITH = 12
        private const val SUGGESTIONS = 8
        private val STARS = Regex("^[★☆]+$")
        private val SPACES = Regex("\\s+")
        private val RJ_CODE = Regex("^rj\\d+", RegexOption.IGNORE_CASE)

        /** The home row behind 1.4's tabs (Popular, New, Recommended) on each source; null: not offered. */
        private val FEED_ROWS: Map<SourceId, List<String?>> = mapOf(
            SourceId.ASMRONE to listOf("popular", "all", "recommended"),
            SourceId.JNET to listOf("liked", "latest", null),
            SourceId.HASMR to listOf("popular", "latest", null),
            SourceId.JASMR to listOf(null, "latest", "featured"),
        )

        /** S.2's language names → translation codes. */
        private val LANGUAGE_CODES = mapOf("English" to "en", "Japanese" to "ja", "Chinese" to "zh-cn", "Korean" to "ko")

        /** The user's ASMR settings as the sources read them (the Node extension's setting keys). */
        fun sourceSettings(s: Settings): SourceSettings = SourceSettings.of(
            mapOf(
                SettingKeys.TRANSLATION_LANGUAGE to (LANGUAGE_CODES[s.asmr.translationLanguage] ?: "en"),
                SettingKeys.TRANSLATE_TITLES to s.asmr.translateTitles,
                "siteMirror" to s.asmr.mirror,
                "onlyShowSubtitled" to s.asmr.subtitlesOnly,
                "onlyShowSfw" to s.asmr.sfwOnly,
                "showTags" to s.asmr.homeTags,
            ),
        )
    }
}
