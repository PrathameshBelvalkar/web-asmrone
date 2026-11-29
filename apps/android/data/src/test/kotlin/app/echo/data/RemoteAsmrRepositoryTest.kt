package app.echo.data

import app.cash.turbine.test
import app.echo.core.SourceError
import app.echo.core.http.ImageHeaders
import app.echo.core.model.music.Album
import app.echo.core.model.music.AlbumFolder
import app.echo.core.model.music.PopularSearch
import app.echo.data.model.SuggestedSearch
import app.echo.core.model.music.Artist
import app.echo.core.model.music.AsmrSource
import app.echo.core.model.music.EchoMediaItem
import app.echo.core.model.music.Feed
import app.echo.core.model.music.ImageHolder
import app.echo.core.model.music.Lyric
import app.echo.core.model.music.LyricLine
import app.echo.core.model.music.Lyrics
import app.echo.core.model.music.NetworkRequest
import app.echo.core.model.music.Page
import app.echo.core.model.music.PagedData
import app.echo.core.model.music.QuickSearchItem
import app.echo.core.model.music.Shelf
import app.echo.core.model.music.SourceSettings
import app.echo.core.model.music.SourceType
import app.echo.core.model.music.StreamMedia
import app.echo.core.model.music.StreamRequest
import app.echo.core.model.music.StreamSource
import app.echo.core.model.music.Streamable
import app.echo.core.model.music.Track
import app.echo.core.model.music.itemsShelf
import app.echo.core.model.music.WorkList
import app.echo.data.model.AsmrFeedKind
import app.echo.data.model.FeedPeriod
import app.echo.data.remote.RemoteAsmrRepository
import app.echo.data.repository.ErrorKind
import app.echo.data.repository.Load
import app.echo.services.AsmrService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** RemoteAsmrRepository: source albums, tracks and streams as the screens' models, routed by source and id. */
class RemoteAsmrRepositoryTest {
    /** A source with scripted answers; unset ones are "not supported". */
    private open class Scripted : AsmrSource {
        var allAges: () -> List<Album> = { emptyList() }
        override suspend fun loadPopularForAllAges() = allAges()
        var received: SourceSettings? = null
        /** Pages of each list; null: the site answers with an error. */
        var lists: Map<WorkList, List<List<Album>>?> = emptyMap()
        var listLoads = 0
        val albums = mutableMapOf<String, Album>()
        val trackLists = mutableMapOf<String, List<Track>>()
        var albumLoads = 0
        override fun setSettings(settings: SourceSettings) { received = settings }
        override suspend fun loadHomeFeed(): Feed<Shelf> = Feed.of(PagedData.empty())
        override suspend fun loadList(list: WorkList): Feed<Shelf>? {
            if (list !in lists) return null
            listLoads++
            val pages = lists[list]
            return Feed.of(
                PagedData.continuous { continuation ->
                    if (pages == null) throw SourceError.Upstream(500, "down")
                    val at = continuation?.toInt() ?: 0
                    Page(pages[at].map { Shelf.Item(it) }, if (at < pages.lastIndex) "${at + 1}" else null)
                },
            )
        }
        override suspend fun loadSearchFeed(query: String): Feed<Shelf> =
            Feed.of(PagedData.single { albums.values.filter { query in it.title }.map { Shelf.Item(it) } })
        override suspend fun quickSearch(query: String): List<QuickSearchItem> =
            listOf(QuickSearchItem.Query("\$tag:Alpha\$  $query", false), QuickSearchItem.Media(albums.values.first(), false))
        override suspend fun loadAlbum(album: Album): Album { albumLoads++; return albums[album.id] ?: throw SourceError.NotFound() }
        override suspend fun loadAlbumFeed(album: Album): Feed<Shelf>? =
            Feed.of(PagedData.single { listOf(itemsShelf("related", "Related", albums.values.filter { it.id != album.id })) })
        override suspend fun loadAlbumTracks(album: Album): Feed<Track> = Feed.of(PagedData.single { trackLists[album.id].orEmpty() })
        val folders = mutableMapOf<String, List<AlbumFolder>>()
        override suspend fun loadAlbumFolders(album: Album): List<AlbumFolder>? = folders[album.id]
        override suspend fun popularSearches() = listOf(PopularSearch("Maid", "\$tag:Maid\$"))
        override suspend fun loadArtist(artist: Artist): Artist = artist
        override suspend fun loadArtistFeed(artist: Artist): Feed<Shelf> =
            Feed.of(PagedData.single { albums.values.filter { a -> a.artists.any { it.id == artist.id } }.map { Shelf.Item(it) } })
        override suspend fun loadTrack(track: Track): Track = track
        override suspend fun loadStreamableMedia(streamable: Streamable): StreamMedia = StreamMedia.Server(
            listOf(StreamSource.Http(NetworkRequest(streamable.id, mapOf("Referer" to "https://japaneseasmr.com/")), type = SourceType.HLS)),
        )
        override suspend fun searchTrackLyrics(track: Track): Feed<Lyrics> = Feed.of(
            PagedData.single { listOf(Lyrics(track.id, track.title, lyrics = Lyric.Timed(listOf(LyricLine("Hi", 1000, 2000)), true))) },
        )
        override fun shareUrl(item: EchoMediaItem): String = ""
    }

    private val asmrOne = Scripted()
    private val jasmr = Scripted()
    private val jnet = Scripted()
    private val hasmr = Scripted()
    private val settings = MemorySettings()
    private val headers = ImageHeaders()
    private val repo = RemoteAsmrRepository(settings, AsmrService(asmrOne, jasmr, jnet, hasmr), headers)

    private val circle = Artist(id = "jasmr:cat:%e3%81%86", name = "うさねまい")
    private val jasmrWork = Album(
        id = "jasmr:151994",
        title = "EN:Work",
        cover = ImageHolder.fromUrl("https://pic.weeabo0.xyz/RJ1_img_main.jpg", mapOf("Referer" to "https://japaneseasmr.com/")),
        artists = listOf(circle),
        subtitle = "Kosuzu Momoka, 飴屋ぺろり",
        extras = mapOf("rjCode" to "RJ01755181"),
    )
    private val chapters = listOf(
        Track(id = "jasmr:151994#0", title = "01", album = jasmrWork, duration = 265_000, streamables = listOf(Streamable.server("https://v.weeab0o.xyz/RJ1.m3u8", 0)), extras = mapOf("start" to "0", "end" to "265")),
        Track(id = "jasmr:151994#1", title = "02", album = jasmrWork, duration = 279_000, streamables = listOf(Streamable.server("https://v.weeab0o.xyz/RJ1.m3u8", 0)), extras = mapOf("start" to "265", "end" to "544")),
    )

    init {
        jasmr.albums[jasmrWork.id] = jasmrWork
        jasmr.trackLists[jasmrWork.id] = chapters
    }

    private suspend fun <T> Flow<Load<T>>.result(): Load<T> {
        var result: Load<T> = Load.Loading
        test {
            assertEquals(Load.Loading, awaitItem())
            result = awaitItem()
            cancelAndIgnoreRemainingEvents()
        }
        return result
    }

    private fun <T> Load<T>.value(): T = (this as Load.Content).value

    @Test
    fun `a jasmr work - circle and cast with their ids, chapters with their offsets, cover headers registered`() = runTest {
        val work = repo.work(jasmrWork.id).result().value()
        assertEquals("EN:Work", work.title)
        assertEquals("うさねまい", work.circle)
        assertEquals(circle.id, work.circleId)
        assertEquals(listOf("Kosuzu Momoka", "飴屋ぺろり"), work.voiceActors)
        assertEquals("RJ01755181", work.code)
        assertEquals(listOf(0L to 265_000L, 265_000L to 544_000L), work.tracks.map { it.startMs to it.endMs })
        assertEquals("jasmr", work.tracks[0].sourceId)
        assertEquals(jasmrWork.id, work.tracks[0].workId)
        assertEquals(mapOf("Referer" to "https://japaneseasmr.com/"), headers.headersFor("https://pic.weeabo0.xyz/x.jpg".toHttpUrl()))
    }

    @Test
    fun `a chapter's stream is the work's HLS with its Referer and the chapter's offsets`() = runTest {
        val track = repo.work(jasmrWork.id).result().value().tracks[1]
        val stream = repo.stream(track).result().value()
        assertEquals(
            StreamRequest("https://v.weeab0o.xyz/RJ1.m3u8", mapOf("Referer" to "https://japaneseasmr.com/"), StreamRequest.Type.HLS, 265_000, 544_000),
            stream,
        )
    }

    @Test
    fun `a track not loaded in this run (a saved playlist) finds its stream through its work`() = runTest {
        val saved = app.echo.data.model.Track("jasmr:151994#1", "jasmr:151994", "jasmr", "02", "うさねまい", durationMs = 279_000, startMs = 265_000, endMs = 544_000)
        assertEquals(265_000L, repo.stream(saved).result().value().startMs)
        assertEquals(1, jasmr.albumLoads)
        val missing = saved.copy(id = "jasmr:151994#9")
        assertEquals(Load.Error(ErrorKind.NOT_FOUND), repo.stream(missing).result())
    }

    @Test
    fun `lyrics come from the track's source`() = runTest {
        val track = repo.work(jasmrWork.id).result().value().tracks[0]
        val lyrics = repo.lyrics(track).first()
        assertEquals(listOf(app.echo.data.model.Lyric(1000, "Hi")), lyrics)
    }

    @Test
    fun `home is the active source's lists as rows, emitted as they arrive, with the tabs the site has`() = runTest {
        fun one(id: String, title: String) = listOf(Album(id = "jnet:$id", title = title))
        jnet.lists = mapOf(
            WorkList.NEW to listOf(one("RJ1", "New one")), WorkList.TRENDING to listOf(one("RJ2", "Trending one")),
            WorkList.POPULAR to listOf(one("RJ3", "Popular one")), WorkList.RANDOM to listOf(one("RJ4", "Random one")),
        )
        settings.setLastSource("jnet")
        repo.home().test {
            assertEquals(Load.Loading, awaitItem())
            val first = awaitItem().value()
            assertEquals(listOf("New one"), first.featured.map { it.title }) // no recommendations: the new works
            assertTrue(first.loading)
            var last = first
            while (last.loading) last = awaitItem().value()
            assertEquals(listOf(AsmrFeedKind.TRENDING, AsmrFeedKind.POPULAR, AsmrFeedKind.RANDOM), last.shelves.map { it.kind })
            assertEquals(listOf(AsmrFeedKind.POPULAR, AsmrFeedKind.NEW, AsmrFeedKind.RANDOM), last.tabs)
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(0, asmrOne.listLoads)
    }

    @Test
    fun `home leaves out a list that fails, and is an error only when all do`() = runTest {
        val works = listOf(listOf(Album(id = "1", title = "One")))
        asmrOne.lists = mapOf(WorkList.RECOMMENDED to null, WorkList.POPULAR to works)
        val home = repo.home().first { it is Load.Content && !it.value.loading }.value()
        assertTrue(home.featured.isEmpty())
        assertEquals(listOf(AsmrFeedKind.POPULAR), home.shelves.map { it.kind })
        asmrOne.lists = mapOf(WorkList.POPULAR to null)
        assertEquals(Load.Error(ErrorKind.BUSY), repo.home().result())
    }

    @Test
    fun `home tags picked in S2 are rows after the lists`() = runTest {
        settings.updateAsmr { copy(homeTags = setOf("Alpha")) }
        asmrOne.lists = mapOf(WorkList.POPULAR to listOf(listOf(Album(id = "1", title = "One"))))
        asmrOne.albums["2"] = Album(id = "2", title = "Has \$tag:Alpha\$")
        val home = repo.home().first { it is Load.Content && !it.value.loading }.value()
        assertEquals(listOf(null, "Alpha"), home.shelves.map { it.tag })
        assertEquals("2", home.shelves.last().items.single().id)
    }

    @Test
    fun `a feed goes on page by page, each work once, and a missing list is unsupported`() = runTest {
        settings.setLastSource("jnet")
        fun album(n: Int) = Album(id = "jnet:RJ$n", title = "W$n")
        jnet.lists = mapOf(WorkList.POPULAR to listOf(listOf(album(1), album(2)), listOf(album(2), album(3))))
        val first = repo.feed(AsmrFeedKind.POPULAR, FeedPeriod.ALL).result().value()
        assertEquals(listOf("W1", "W2"), first.items.map { it.title })
        assertTrue(first.hasMore)
        val second = repo.feed(AsmrFeedKind.POPULAR, FeedPeriod.ALL, page = 2).result().value()
        assertEquals(listOf("W3"), second.items.map { it.title })
        assertEquals(false, second.hasMore)
        assertEquals(Load.Error(ErrorKind.UNSUPPORTED), repo.feed(AsmrFeedKind.RECOMMENDED, FeedPeriod.ALL).result())
    }

    @Test
    fun `an empty home is Empty, and the source gets the user's settings`() = runTest {
        settings.updateAsmr { copy(translationLanguage = "Japanese", mirror = "asmr-300", translateTitles = false) }
        assertEquals(Load.Empty, repo.home().result())
        val sent = asmrOne.received!!
        assertEquals("ja", sent.getString("translationLanguage"))
        assertEquals("asmr-300", sent.getString("siteMirror"))
        assertEquals(false, sent.getBoolean("jasmrTranslateTitles"))
    }

    @Test
    fun `an artist page by id, named from the works seen`() = runTest {
        repo.work(jasmrWork.id).result()
        val page = repo.artist(circle.id).result().value()
        assertEquals("うさねまい", page.artist.name)
        assertEquals(app.echo.data.model.ArtistKind.CIRCLE, page.artist.kind)
        assertEquals(listOf(jasmrWork.id), page.popular.map { it.id })
    }

    @Test
    fun `search and suggestions use the active source`() = runTest {
        jnet.albums["jnet:RJ1"] = Album(id = "jnet:RJ1", title = "A Work")
        settings.setLastSource("jnet")
        val results = repo.search("Work").result().value()
        assertEquals(listOf("jnet:RJ1"), results.works.map { it.id })
        assertEquals(listOf("\$tag:Alpha\$ ra", "A Work"), repo.suggestions("ra").first())
        assertEquals(emptyList<String>(), repo.suggestions(" ").first())
    }

    @Test
    fun `a hidden source is not active, but its saved works still open`() = runTest {
        settings.setLastSource("jasmr")
        assertEquals(Load.Empty, repo.search("Work").result())
        assertEquals("EN:Work", repo.work(jasmrWork.id).result().value().title)
    }

    @Test
    fun `go to artist - by id from the track's own source, by name on asmr one`() = runTest {
        hasmr.trackLists["hasmr:rj1"] = listOf(Track(id = "hasmr:rj1#1", title = "Track 1", artists = listOf(Artist(id = "hasmr:actor:x", name = "X"))))
        hasmr.albums["hasmr:rj1"] = Album(id = "hasmr:rj1", title = "Only file", artists = listOf(Artist(id = "hasmr:actor:x", name = "X")))
        val track = repo.work("hasmr:rj1").result().value().tracks.single()
        assertEquals("Only file", track.title) // one unnamed file: the work's title
        assertEquals("hasmr:actor:x", repo.artistId(track))
        assertEquals("VA", repo.artistId(app.echo.data.model.Track("abc", "123", "asmrone", "t", "VA", durationMs = 1)))
    }

    @Test
    fun `an asmr one circle is a circle search, and sfw only leaves adult works out`() = runTest {
        asmrOne.albums["1"] = Album(id = "1", title = "One \$circle:C\$")
        asmrOne.albums["2"] = Album(id = "2", title = "Two \$circle:C\$", isExplicit = true)
        assertEquals(listOf("1", "2"), repo.artist("circle:C").result().value().popular.map { it.id })
        settings.updateAsmr { copy(sfwOnly = true) }
        assertEquals(listOf("1"), repo.artist("circle:C").result().value().popular.map { it.id })
    }

    @Test
    fun `a work whose tracks have no length shows the work's length`() = runTest {
        hasmr.albums["hasmr:rj1"] = Album(id = "hasmr:rj1", title = "W", duration = 2_508_000)
        hasmr.trackLists["hasmr:rj1"] = listOf(Track(id = "hasmr:rj1#1", title = "Track 1"))
        assertEquals(2_508_000L, repo.work("hasmr:rj1").result().value().totalDurationMs)
    }

    @Test
    fun `a work's folders, and a saved track of another folder is found again`() = runTest {
        val mp3 = Track(id = "h1", title = "1", streamables = listOf(Streamable.server("https://x/1.mp3", 0)))
        val bonus = Track(id = "h2", title = "Bonus", streamables = listOf(Streamable.server("https://x/b.mp3", 0)))
        asmrOne.albums["9"] = Album(id = "9", title = "Nine")
        asmrOne.trackLists["9"] = listOf(mp3)
        assertTrue(repo.work("9").result().value().folders.isEmpty())
        asmrOne.folders["9"] = listOf(AlbumFolder("MP3", listOf(mp3)))
        assertTrue("one folder is just the tracks", repo.work("9").result().value().folders.isEmpty())
        asmrOne.folders["9"] = listOf(AlbumFolder("MP3", listOf(mp3)), AlbumFolder("Bonus / WAV", listOf(bonus)))
        val work = repo.work("9").result().value()
        assertEquals(listOf("MP3" to listOf("1"), "Bonus / WAV" to listOf("Bonus")), work.folders.map { f -> f.title to f.tracks.map { it.title } })
        val fresh = RemoteAsmrRepository(settings, AsmrService(asmrOne, jasmr, jnet, hasmr), headers)
        assertEquals("https://x/b.mp3", fresh.stream(work.folders[1].tracks[0]).result().value().url)
    }

    @Test
    fun `welcome covers are only works for all ages, and none when the site is down`() = runTest {
        fun album(id: String, title: String, explicit: Boolean) =
            Album(id = id, title = title, cover = ImageHolder.fromUrl("https://x/$id.jpg"), isExplicit = explicit)
        asmrOne.allAges = { listOf(album("1", "Rain", false), album("2", "Rain 2", true), album("3", "loli", false)) }
        assertEquals(listOf("https://x/1.jpg"), repo.allAgesCovers())
        asmrOne.allAges = { throw SourceError.Upstream(500, "down") }
        assertEquals(emptyList<String>(), repo.allAgesCovers())
    }

    @Test
    fun `trending searches are the active site's tags, none with sfw only`() = runTest {
        assertEquals(listOf(SuggestedSearch("Maid", "\$tag:Maid\$")), repo.trendingSearches().first { it.isNotEmpty() })
        settings.updateAsmr { copy(sfwOnly = true) }
        assertEquals(emptyList<SuggestedSearch>(), repo.trendingSearches().first())
    }

    @Test
    fun `an artist's works go on page by page`() = runTest {
        (1..3).forEach { asmrOne.albums["$it"] = Album(id = "$it", title = "W$it \$circle:C\$") }
        val page = repo.artist("circle:C").result().value()
        assertEquals(false, page.hasMore)
        assertEquals(Load.Empty, repo.artistWorks("circle:C", 2).result())
    }

    @Test
    fun `similar works are the Related row`() = runTest {
        jasmr.albums["jasmr:2"] = Album(id = "jasmr:2", title = "Other")
        assertEquals(listOf("jasmr:2"), repo.similar(jasmrWork.id).result().value().map { it.id })
    }

    @Test
    fun `an asmr one work - voice actors open by name, circle from the subtitle, tags from the description`() = runTest {
        asmrOne.albums["123"] = Album(
            id = "123", title = " Title[RJ123]", subtitle = "Circle", artists = listOf(Artist(id = "uuid-1", name = "VA One")),
            description = "Tags: Tag EN, Binaural\nFull Title: x\n",
        )
        val work = repo.work("123").result().value()
        assertEquals("Circle", work.circle)
        assertEquals("Title[RJ123]", work.title)
        assertEquals("circle:Circle", work.circleId)
        assertEquals(listOf("VA One"), work.voiceActorIds)
        assertEquals(listOf("Tag EN", "Binaural"), work.tags)
    }
}
