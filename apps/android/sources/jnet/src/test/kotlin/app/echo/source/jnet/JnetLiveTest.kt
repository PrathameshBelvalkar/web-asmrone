package app.echo.source.jnet

import app.echo.core.http.EchoHttp
import app.echo.core.model.music.Album
import app.echo.core.model.music.SourceSettings
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Tag
import kotlin.test.Test
import kotlin.test.assertTrue

/** Against the real site: ./gradlew :source-jnet:test -PliveTests (by hand, not in CI). */
@Tag("live")
class JnetLiveTest {
    @Test
    fun `opens a work and its tracks and related works`() = runBlocking {
        val source = JnetSource(EchoHttp.shared(), translate = null)
        source.setSettings(SourceSettings.of(mapOf("translationLanguage" to "en")))
        fun <T> timed(label: String, block: () -> T): T {
            val t = System.nanoTime()
            return block().also { println("$label: ${(System.nanoTime() - t) / 1_000_000} ms") }
        }
        val album = timed("loadAlbum") { runBlocking { source.loadAlbum(Album(id = "jnet:RJ01378349", title = "")) } }
        val tracks = timed("loadAlbumTracks") { runBlocking { source.loadAlbumTracks(album).pagedDataOfFirst().loadAll() } }
        val related = timed("loadAlbumFeed") { runBlocking { source.loadAlbumFeed(album)?.pagedDataOfFirst()?.loadAll() } }
        println("tracks=${tracks.size} related=${related?.size} offsets=${tracks.map { it.extras["start"] to it.extras["end"] }}")
        assertTrue(tracks.isNotEmpty())
    }
}
