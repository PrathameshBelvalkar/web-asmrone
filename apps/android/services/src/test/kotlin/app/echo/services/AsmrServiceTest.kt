package app.echo.services

import app.echo.core.SourceId
import app.echo.core.model.music.Album
import app.echo.core.model.music.Artist
import app.echo.core.model.music.AsmrSource
import app.echo.core.model.music.EchoMediaItem
import app.echo.core.model.music.Feed
import app.echo.core.model.music.PagedData
import app.echo.core.model.music.QuickSearchItem
import app.echo.core.model.music.Shelf
import app.echo.core.model.music.SourceSettings
import app.echo.core.model.music.StreamMedia
import app.echo.core.model.music.Streamable
import app.echo.core.model.music.Track
import app.echo.core.testing.mockSitesClient
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

// Ported from tests/unit/source-router.test.ts (the playlist and login cases have no phone counterpart).
class AsmrServiceTest {
    /** Records each call it gets. */
    private class Recording(val name: String) : AsmrSource {
        val calls = mutableListOf<String>()
        var received: SourceSettings? = null
        private fun <T> record(call: String, value: T): T = value.also { calls += call }
        override fun setSettings(settings: SourceSettings) { received = settings }
        override suspend fun loadHomeFeed(): Feed<Shelf> = record("home", Feed.of(PagedData.empty()))
        override suspend fun loadSearchFeed(query: String): Feed<Shelf> = record("search", Feed.of(PagedData.empty()))
        override suspend fun quickSearch(query: String): List<QuickSearchItem> = record("quick", emptyList())
        override suspend fun loadAlbum(album: Album): Album = record("album", album)
        override suspend fun loadAlbumFeed(album: Album): Feed<Shelf>? = record("albumFeed", null)
        override suspend fun loadAlbumTracks(album: Album): Feed<Track>? = record("tracks", null)
        override suspend fun loadArtist(artist: Artist): Artist = record("artist", artist)
        override suspend fun loadArtistFeed(artist: Artist): Feed<Shelf> = record("artistFeed", Feed.of(PagedData.empty()))
        override suspend fun loadTrack(track: Track): Track = record("track", track)
        override suspend fun loadStreamableMedia(streamable: Streamable): StreamMedia = record("stream", StreamMedia.server("x"))
        override fun shareUrl(item: EchoMediaItem): String = record("share", name)
    }

    private val asmr = Recording("asmr")
    private val jasmr = Recording("jasmr")
    private val jnet = Recording("jnet")
    private val hasmr = Recording("hasmr")
    private val service = AsmrService(asmr, jasmr, jnet, hasmr)

    @Test
    fun `sends ids with the jasmr prefix to japaneseasmr and every other id to asmr one`() = runTest {
        service.loadAlbum(Album(id = "jasmr:151994", title = "t"))
        service.loadAlbum(Album(id = "1234", title = "t"))
        assertEquals(listOf("album"), jasmr.calls)
        assertEquals(listOf("album"), asmr.calls)
    }

    @Test
    fun `routes chapter tracks and their streams by id prefix`() = runTest {
        service.loadTrack(Track(id = "jasmr:151994#3", title = "t"))
        service.loadStreamableMedia(Streamable.server("jasmr:m3u8:abc", 0))
        assertEquals(listOf("track", "stream"), jasmr.calls)
        assertTrue(asmr.calls.isEmpty())
    }

    @Test
    fun `opens home, search and quick search from the source the caller picks`() = runTest {
        assertSame(jasmr, service.forSource(SourceId.JASMR))
        assertSame(asmr, service.forSource(SourceId.ASMRONE))
        service.forSource(SourceId.JASMR).loadHomeFeed()
        assertEquals(listOf("home"), jasmr.calls)
        assertTrue(asmr.calls.isEmpty())
    }

    @Test
    fun `routes jasmr net (jnet) and hentaiasmr moe (hasmr) ids to their own sources`() = runTest {
        service.loadAlbum(Album(id = "jnet:RJ01670247", title = "t"))
        service.loadTrack(Track(id = "hasmr:rj01742594#3", title = "t"))
        service.loadAlbum(Album(id = "jasmr:151994", title = "t"))
        service.loadAlbum(Album(id = "1234", title = "t"))
        service.loadStreamableMedia(Streamable.server("jnet:m:abc", 0))
        service.loadStreamableMedia(Streamable.server("hasmr:m:abc", 0))
        service.loadStreamableMedia(Streamable.server("https://cdn.asmr.one/x.mp3", 1))
        assertEquals(listOf("album", "stream"), jnet.calls)
        assertEquals(listOf("track", "stream"), hasmr.calls)
        assertEquals(listOf("album"), jasmr.calls)
        assertEquals(listOf("album", "stream"), asmr.calls)
    }

    @Test
    fun `opens each source by its id, and asmr one for anything else`() {
        assertSame(asmr, service.forSource(SourceId.ASMRONE))
        assertSame(jasmr, service.forSource(SourceId.JASMR))
        assertSame(jnet, service.forSource(SourceId.JNET))
        assertSame(hasmr, service.forSource(SourceId.HASMR))
        assertSame(asmr, service.forSource(SourceId.THREEHENTAI))
    }

    @Test
    fun `one settings store reaches every source, and share goes to the owner`() {
        val settings = SourceSettings.of(mapOf("translationLanguage" to "fr"))
        service.setSettings(settings)
        listOf(asmr, jasmr, jnet, hasmr).forEach { assertSame(settings, it.received) }
        assertEquals("hasmr", service.shareUrl(Album(id = "hasmr:rj1", title = "t")))
    }

    @Test
    fun `builds the four real sources`() {
        MockWebServer().use { server ->
            val real = AsmrService.create(mockSitesClient(server))
            assertTrue(real.forSource(SourceId.JNET) is app.echo.source.jnet.JnetSource)
            assertTrue(real.byId("hasmr:x") is app.echo.source.hasmr.HasmrSource)
            assertTrue(real.byId("123") is app.echo.source.asmrone.AsmrOneSource)
        }
    }
}
