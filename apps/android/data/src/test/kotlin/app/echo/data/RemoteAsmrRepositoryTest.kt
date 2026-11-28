package app.echo.data

import app.cash.turbine.test
import app.echo.core.SourceError
import app.echo.core.http.ImageHeaders
import app.echo.core.model.music.Album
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
        var received: SourceSettings? = null
        var home: List<Shelf> = emptyList()
        var homeLoads = 0
        val albums = mutableMapOf<String, Album>()
        val trackLists = mutableMapOf<String, List<Track>>()
        var albumLoads = 0
        override fun setSettings(settings: SourceSettings) { received = settings }
        override suspend fun loadHomeFeed(): Feed<Shelf> = Feed.of(PagedData.single { homeLoads++; home })
        override suspend fun loadSearchFeed(query: String): Feed<Shelf> =
            Feed.of(PagedData.single { albums.values.filter { query in it.title }.map { Shelf.Item(it) } })
        override suspend fun quickSearch(query: String): List<QuickSearchItem> =
            listOf(QuickSearchItem.Query("\$tag:Alpha\$  $query", false), QuickSearchItem.Media(albums.values.first(), false))
        override suspend fun loadAlbum(album: Album): Album { albumLoads++; return albums[album.id] ?: throw SourceError.NotFound() }
        override suspend fun loadAlbumFeed(album: Album): Feed<Shelf>? =
            Feed.of(PagedData.single { listOf(itemsShelf("related", "Related", albums.values.filter { it.id != album.id })) })
        override suspend fun loadAlbumTracks(album: Album): Feed<Track> = Feed.of(PagedData.single { trackLists[album.id].orEmpty() })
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
    fun `home and feed come from the source picked last, and a missing feed tab is unsupported`() = runTest {
        jnet.home = listOf(itemsShelf("latest", "Latest", listOf(Album(id = "jnet:RJ1", title = "Latest one"))), itemsShelf("liked", "Most liked", listOf(Album(id = "jnet:RJ2", title = "Liked one"))))
        settings.setLastSource("jnet")
        val home = repo.home(0).result().value()
        assertEquals(listOf("Latest one"), home.featured.map { it.title })
        assertEquals(listOf("Latest", "Most liked"), home.shelves.map { it.title })
        assertTrue(home.trending.isEmpty())
        assertEquals(listOf("Liked one"), repo.feed(1, FeedPeriod.WEEK).result().value().map { it.title }) // Popular = Most liked
        assertEquals(Load.Error(ErrorKind.UNSUPPORTED), repo.feed(3, FeedPeriod.WEEK).result()) // no Recommended on jasmr.net
        assertEquals(0, asmrOne.homeLoads)
    }

    @Test
    fun `an empty home is Empty, and the source gets the user's settings`() = runTest {
        settings.updateAsmr { copy(translationLanguage = "Japanese", mirror = "asmr-300", translateTitles = false) }
        assertEquals(Load.Empty, repo.home(0).result())
        val s = asmrOne.received!!
        assertEquals("ja", s.getString("translationLanguage"))
        assertEquals("asmr-300", s.getString("siteMirror"))
        assertEquals(false, s.getBoolean("jasmrTranslateTitles"))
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
        settings.setLastSource("jasmr")
        val results = repo.search("Work").result().value()
        assertEquals(listOf(jasmrWork.id), results.works.map { it.id })
        assertEquals(listOf("\$tag:Alpha\$ ra", "EN:Work"), repo.suggestions("ra").first())
        assertEquals(emptyList<String>(), repo.suggestions(" ").first())
    }

    @Test
    fun `a work whose tracks have no length shows the work's length`() = runTest {
        hasmr.albums["hasmr:rj1"] = Album(id = "hasmr:rj1", title = "W", duration = 2_508_000)
        hasmr.trackLists["hasmr:rj1"] = listOf(Track(id = "hasmr:rj1#1", title = "Track 1"))
        assertEquals(2_508_000L, repo.work("hasmr:rj1").result().value().totalDurationMs)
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
        assertNull(work.circleId)
        assertEquals(listOf("VA One"), work.voiceActorIds)
        assertEquals(listOf("Tag EN", "Binaural"), work.tags)
    }
}
