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
import app.echo.core.model.music.PagedData
import app.echo.core.model.music.QuickSearchItem
import app.echo.core.model.music.WorkList
import app.echo.core.model.music.SettingKeys
import app.echo.core.rules.ContentRules
import app.echo.core.text.decodeURIComponent
import app.echo.data.model.Artist
import app.echo.data.model.ArtistKind
import app.echo.data.model.ArtistPage
import app.echo.data.model.AsmrFeedKind
import app.echo.data.model.AsmrShelf
import app.echo.data.model.Paged
import app.echo.data.model.AsmrHome
import app.echo.data.model.AsmrSearchResults
import app.echo.data.model.AsmrSettings
import app.echo.data.model.FeedPeriod
import app.echo.data.model.Lyric
import app.echo.data.model.Settings
import app.echo.data.model.SuggestedSearch
import app.echo.data.model.Track
import app.echo.data.model.Work
import app.echo.data.model.WorkFolder
import app.echo.data.repository.AsmrRepository
import app.echo.data.repository.ErrorKind
import app.echo.data.repository.Load
import app.echo.data.repository.SettingsRepository
import app.echo.services.AsmrService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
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

    /** The active source and the S.2 settings its lists depend on: Home is loaded again when one changes. */
    private val activeWithSettings: Flow<Pair<SourceId, AsmrSettings>> =
        settings.settings.map { AsmrRouting.active(it.lastSourceId) to it.asmr.copy(musicSource = "") }.distinctUntilChanged()

    private fun <T> load(block: suspend () -> T?): Flow<Load<T>> = sourceLoad(onUnexpected) {
        service.setSettings(sourceSettings(settings.settings.first()))
        block()
    }

    private fun <T> loadFromActive(block: suspend (SourceId) -> T?): Flow<Load<T>> = active.flatMapLatest { source -> load { block(source) } }

    // 1.1 Home and 1.4 Feed

    /**
     * The site's lists as rows, emitted as they arrive: hentaiasmr.moe answers one request every 3 s. The carousel is
     * the site's recommendations, or its new works where it has none. A list that fails is left out; only when none
     * could be loaded is Home an error.
     */
    override fun home(): Flow<Load<AsmrHome>> = activeWithSettings.flatMapLatest { (source, _) ->
        flow<Load<AsmrHome>> {
            emit(Load.Loading)
            val current = settings.settings.first()
            service.setSettings(sourceSettings(current))
            val site = service.forSource(source)
            val offered = HOME_LISTS.mapNotNull { list -> site.loadList(list)?.let { list to it } }
            val carousel = (offered.firstOrNull { it.first == WorkList.RECOMMENDED } ?: offered.firstOrNull { it.first == WorkList.NEW })?.first
            val lists = offered.sortedByDescending { it.first == carousel }
            val tagRows = if (source == SourceId.ASMRONE) current.asmr.homeTags.toList() else emptyList()
            val tabs = tabs(lists.map { it.first })
            channelFlow {
                val rows = lists.map { (list, feed) -> async { list to runCatchingSource { firstPage(feed) } } }
                val tagged = tagRows.map { tag -> async { tag to runCatchingSource { firstPage(site.loadSearchFeed("\$tag:$tag\$")) } } }
                var featured = emptyList<Work>()
                val shelves = mutableListOf<AsmrShelf>()
                var failure: Throwable? = null
                val total = rows.size + tagged.size
                var done = 0
                suspend fun add(result: Result<List<Work>>, place: (List<Work>) -> Unit) {
                    done++
                    result.onSuccess { if (it.isNotEmpty()) place(it) }.onFailure { failure = failure ?: it }
                    if (featured.isNotEmpty() || shelves.isNotEmpty()) send(Result.success(AsmrHome(featured, emptyList(), shelves.toList(), tabs, loading = done < total)))
                }
                rows.forEach { row ->
                    val (list, result) = row.await()
                    add(result) { works ->
                        if (list == carousel) featured = works.take(FEATURED) else shelves += AsmrShelf(works, list.kind())
                    }
                }
                tagged.forEach { row -> row.await().let { (tag, result) -> add(result) { works -> shelves += AsmrShelf(works, tag = tag) } } }
                if (featured.isEmpty() && shelves.isEmpty()) send(Result.failure(failure ?: EmptyHome()))
            }.collect { result ->
                result.fold(
                    onSuccess = { emit(Load.Content(it)) },
                    onFailure = { e ->
                        when (e) {
                            is EmptyHome -> emit(Load.Empty)
                            is SourceError -> emit(Load.Error(e.toErrorKind()))
                            else -> { onUnexpected(e); emit(Load.Error(ErrorKind.BUSY)) }
                        }
                    },
                )
            }
        }
    }

    private class EmptyHome : Exception()

    private suspend fun <T> runCatchingSource(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun firstPage(feed: Feed<SourceShelf>): List<Work> = OpenFeed(feed.pagedDataOfFirst()).more()

    /** Home's tabs: Popular, New, and Recommended (Random where the site has no recommendations). */
    private fun tabs(lists: List<WorkList>): List<AsmrFeedKind> = listOfNotNull(
        AsmrFeedKind.POPULAR.takeIf { WorkList.POPULAR in lists },
        AsmrFeedKind.NEW.takeIf { WorkList.NEW in lists },
        AsmrFeedKind.RECOMMENDED.takeIf { WorkList.RECOMMENDED in lists } ?: AsmrFeedKind.RANDOM.takeIf { WorkList.RANDOM in lists },
    )

    override suspend fun allAgesCovers(): List<String> = try {
        service.forSource(SourceId.ASMRONE).loadPopularForAllAges()
            .filterNot { it.isExplicit || ContentRules.BLOCKED_WORD.containsMatchIn(it.title) || ContentRules.BLOCKED_TITLE.containsMatchIn(it.title) }
            .mapNotNull { coverUrl(it.cover) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList() // decoration only
    }

    override val feedHasPeriods: Boolean = false

    /** A list opened in 1.4 or a search, where it has got to. */
    private inner class OpenFeed(private val paged: PagedData<SourceShelf>) {
        private var next: String? = null
        private val seen = mutableSetOf<String>()
        var hasMore = true
            private set

        /**
         * The next works. Lists move while you scroll (and "random" repeats), so each work comes once; a page
         * "Only SFW works" leaves (nearly) empty is followed by the next, a few at most.
         */
        suspend fun more(): List<Work> {
            val out = mutableListOf<Work>()
            var pages = 0
            val enough = if (settings.settings.first().asmr.sfwOnly) ENOUGH else 1
            while (hasMore && out.size < enough && pages < MAX_PAGES) {
                val loaded = paged.loadPage(next)
                pages++
                next = loaded.continuation
                hasMore = next != null
                out += loaded.data.albums().filter { seen.add(it.id) }.map { toWork(it) }
            }
            return out
        }
    }

    private val openFeeds = LruCache<String, OpenFeed>(20)

    /** The feed opened under [key], or a new one for its first page. */
    private suspend fun openFeed(key: String, page: Int, open: suspend () -> Feed<SourceShelf>): OpenFeed =
        openFeeds[key]?.takeIf { page > 1 } ?: OpenFeed(open().pagedDataOfFirst()).also { openFeeds[key] = it }

    override fun feed(kind: AsmrFeedKind, period: FeedPeriod, page: Int): Flow<Load<Paged<Work>>> = loadFromActive { source ->
        val open = openFeed("${source.id} list $kind", page) {
            service.forSource(source).loadList(kind.list()) ?: throw SourceError.NotSupported("$kind on ${source.id}")
        }
        Paged(open.more(), page, hasMore = open.hasMore)
    }

    // 1.5 Work

    override fun work(id: String): Flow<Load<Work>> = load {
        val album = service.loadAlbum(Album(id = id, title = ""))
        val list = service.loadAlbumTracks(album)?.pagedDataOfFirst()?.loadAll().orEmpty()
        list.forEach { tracks[it.id] = it }
        val work = toWork(album, list)
        val folders = service.loadAlbumFolders(album).orEmpty()
        folders.forEach { f -> f.tracks.forEach { tracks[it.id] = it } }
        // One folder is just the work's tracks.
        if (folders.size < 2) work else work.copy(folders = folders.map { f -> WorkFolder(f.title, f.tracks.map { toTrack(it, album, AsmrRouting.ownerOf(album.id), work.coverUrl) }) })
    }

    override fun similar(workId: String): Flow<Load<List<Work>>> = load {
        val feed = service.loadAlbumFeed(Album(id = workId, title = "")) ?: return@load emptyList()
        firstPages(feed, 1).filterIsInstance<SourceShelf.Items>().firstOrNull { it.id == "related" }
            ?.list?.filterIsInstance<Album>()?.map { toWork(it) }.orEmpty()
    }

    // 1.6 Artist

    override fun artist(id: String): Flow<Load<ArtistPage>> = load {
        val name = artistNames[id] ?: nameFromId(id)
        val open = openFeed("artist $id", page = 1) { artistFeed(id, name) }
        val works = open.more()
        if (works.isEmpty()) return@load null
        val kind = if (":cat:" in id || ":circle:" in id || id.startsWith(CIRCLE)) ArtistKind.CIRCLE else ArtistKind.VOICE_ACTOR
        val others = works.flatMap { w ->
            listOfNotNull(w.circleId?.let { it to w.circle }) + w.voiceActorIds.zip(w.voiceActors)
        }.filter { it.first != id }.distinctBy { it.first }.take(APPEARS_WITH)
        ArtistPage(
            artist = Artist(id, artistNames[id] ?: name, works.size, kind = kind),
            // The sites list an artist's works newest first, with no separate popular order.
            popular = works,
            latest = works,
            appearsWith = others.map { (otherId, otherName) -> Artist(otherId, otherName, works.count { otherId in it.voiceActorIds || it.circleId == otherId }) },
            hasMore = open.hasMore,
        )
    }

    private suspend fun artistFeed(id: String, name: String): Feed<SourceShelf> = when {
        id.startsWith(CIRCLE) -> service.forSource(SourceId.ASMRONE).loadSearchFeed("\$circle:${id.removePrefix(CIRCLE)}\$")
        else -> service.loadArtistFeed(app.echo.core.model.music.Artist(id = id, name = name))
    }

    override fun artistWorks(id: String, page: Int): Flow<Load<Paged<Work>>> = load {
        val open = openFeed("artist $id", page) { artistFeed(id, artistNames[id] ?: nameFromId(id)) }
        Paged(open.more(), page, hasMore = open.hasMore)
    }

    override suspend fun artistId(track: Track): String? = when (AsmrRouting.ownerOf(track.id).takeIf { it != SourceId.ASMRONE } ?: AsmrRouting.ownerOf(track.workId)) {
        // asmr.one's artists open by name.
        SourceId.ASMRONE -> track.artist.ifEmpty { null }
        else -> try {
            sourceTrack(track).artists.firstOrNull()?.also { artistNames[it.id] = it.name }?.id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    // 1.2 / 1.3 Search

    override val searchesTracks: Boolean = false

    override fun search(query: String, page: Int): Flow<Load<AsmrSearchResults>> = loadFromActive { source ->
        val open = openFeed("${source.id} search $query", page) { service.forSource(source).loadSearchFeed(query) }
        val works = open.more()
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        val artists = works.flatMap { w -> w.voiceActorIds.zip(w.voiceActors) + listOfNotNull(w.circleId?.let { it to w.circle }) }
            .distinctBy { it.first }
            .filter { (_, name) -> words.any { it in name.lowercase() } }
            .map { (artistId, name) -> Artist(artistId, name, works.count { artistId in it.voiceActorIds || it.circleId == artistId }) }
        AsmrSearchResults(works = works, artists = artists, tracks = emptyList(), hasMore = open.hasMore)
    }

    /** The site's most used tags; none with "Only SFW works" (they are mostly adult) or when they can't be read. */
    override fun trendingSearches(): Flow<List<SuggestedSearch>> = activeWithSettings.flatMapLatest { (source, asmr) ->
        flow {
            emit(emptyList())
            if (asmr.sfwOnly) return@flow
            service.setSettings(sourceSettings(settings.settings.first()))
            // Never offers what the content rules name.
            val offered = service.forSource(source).popularSearches().filterNot { ContentRules.BLOCKED_WORD.containsMatchIn(it.label) }
            emit(offered.map { SuggestedSearch(it.label, it.query) })
        }.catch { e -> if (e is CancellationException) throw e }
    }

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
        emit((lyrics as? SourceLyric.Timed)?.list.orEmpty().map { Lyric(it.startTime, it.text.trim()) })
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
        list.firstOrNull { it.id == track.id }?.let { return it }
        // A track of another folder (asmr.one).
        service.loadAlbumFolders(album)?.forEach { f -> f.tracks.forEach { tracks[it.id] = it } }
        return tracks[track.id] ?: throw SourceError.NotFound("track ${track.id}")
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

    /** The works of a list; "Only SFW works" (S.2) leaves out the ones marked adult. */
    private suspend fun List<SourceShelf>.albums(): List<Album> {
        val sfwOnly = settings.settings.first().asmr.sfwOnly
        return mapNotNull { (it as? SourceShelf.Item)?.media as? Album }.filterNot { sfwOnly && it.isExplicit }
    }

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
            owner == SourceId.ASMRONE -> castArtists.filter { it.name != NO_NAME }.map { it.name to it.name }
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
        val uiTracks = list.map { toTrack(it, album, owner, cover) }.let { all ->
            // A work that is one unnamed file: its title says more than "Track 1".
            all.singleOrNull()?.takeIf { NUMBERED.matches(it.title) }?.let { listOf(it.copy(title = album.title.trim())) } ?: all
        }
        return Work(
            id = album.id,
            title = album.title.trim(),
            circle = circle,
            voiceActors = cast.map { it.second },
            code = code,
            coverUrl = cover,
            tags = tags,
            description = album.description,
            tracks = uiTracks,
            // hentaiasmr.moe gives the work's length but not each MP3's: use the work's when the tracks don't add up.
            totalDurationMs = uiTracks.sumOf { it.durationMs }.takeIf { it > 0 } ?: album.duration ?: 0,
            // asmr.one finds a circle by name ($circle:name$).
            circleId = circleArtist?.id ?: circle.takeIf { owner == SourceId.ASMRONE && it.isNotEmpty() }?.let { CIRCLE + it },
            voiceActorIds = cast.map { it.first },
        )
    }

    private fun toTrack(track: SourceTrack, album: Album, owner: SourceId, cover: String?): Track = Track(
        id = track.id,
        workId = album.id,
        sourceId = owner.id,
        title = track.title.trim(),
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
        id.startsWith(CIRCLE) -> id.removePrefix(CIRCLE)
        id.startsWith("jnet:circle:") -> decodeURIComponent(id.removePrefix("jnet:circle:"))
        ":cat:" in id || ":actor:" in id -> decodeURIComponent(id.substringAfterLast(':')).replace('-', ' ')
        else -> id
    }

    companion object {
        /** Home's rows, in order (one of them is the carousel). */
        private val HOME_LISTS = listOf(WorkList.TRENDING, WorkList.POPULAR, WorkList.RANDOM, WorkList.NEW, WorkList.RECOMMENDED)
        private const val FEATURED = 10

        private fun WorkList.kind() = AsmrFeedKind.valueOf(name)
        private fun AsmrFeedKind.list() = WorkList.valueOf(name)

        /** Works a filtered page should bring, and how many of the source's pages may be read for them. */
        private const val ENOUGH = 6
        private const val MAX_PAGES = 4
        private const val APPEARS_WITH = 12
        private const val SUGGESTIONS = 8
        /** asmr.one circles: opened by name, like its voice actors. */
        private const val CIRCLE = "circle:"

        /** asmr.one's "no voice actor". */
        private const val NO_NAME = "N/A"
        private val STARS = Regex("^[★☆]+$")
        private val NUMBERED = Regex("^Track \\d+$")
        private val SPACES = Regex("\\s+")
        private val RJ_CODE = Regex("^rj\\d+", RegexOption.IGNORE_CASE)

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
