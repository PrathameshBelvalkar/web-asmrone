package app.echo.android.player

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import app.echo.core.model.music.StreamRequest
import app.echo.data.fake.FakeAsmrRepository
import app.echo.data.fake.FakeConfig
import app.echo.data.model.Track
import app.echo.data.repository.AsmrRepository
import app.echo.data.repository.ErrorKind
import app.echo.data.repository.Load
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class TrackStreamsTest {
    private val asked = mutableListOf<String>()
    private var answer: Load<StreamRequest> = Load.Content(StreamRequest("https://v.example/a.m3u8", mapOf("Referer" to "https://site/")))
    private val repo = object : AsmrRepository by FakeAsmrRepository(FakeConfig(latencyMs = 0)) {
        override fun stream(track: Track): Flow<Load<StreamRequest>> {
            asked += track.id
            return flowOf(Load.Loading, answer)
        }
    }
    private val streams = TrackStreams { repo }
    private val chapter = Track("jasmr:1#1", "jasmr:1", "jasmr", "02", "Circle", durationMs = 279_000, startMs = 265_000, endMs = 544_000)

    @Test
    fun `a chapter is its part of the work's HLS file, and queueing it asks the site for nothing`() {
        val item = streams.mediaItem(chapter)
        assertEquals(265_000, item.clippingConfiguration.startPositionMs)
        assertEquals(544_000, item.clippingConfiguration.endPositionMs)
        assertEquals(MimeTypes.APPLICATION_M3U8, item.localConfiguration?.mimeType)
        assertEquals("02", item.mediaMetadata.title)
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `other sites' tracks are whole plain files, and a last chapter runs to the end`() {
        val file = streams.mediaItem(Track("hasmr:rj1#1", "hasmr:rj1", "hasmr", "Track 1", "A", durationMs = 0))
        assertNull(file.localConfiguration?.mimeType)
        assertEquals(0, file.clippingConfiguration.startPositionMs)
        assertEquals(C.TIME_END_OF_SOURCE, file.clippingConfiguration.endPositionMs)
        assertEquals(C.TIME_END_OF_SOURCE, streams.mediaItem(chapter.copy(endMs = null)).clippingConfiguration.endPositionMs)
    }

    @Test
    fun `a stream is asked for once, and again after it failed to play`() {
        streams.mediaItem(chapter)
        assertEquals("https://v.example/a.m3u8", streams.resolve(chapter.id).url)
        streams.resolve(chapter.id)
        assertEquals(listOf(chapter.id), asked)
        streams.forget(chapter.id)
        streams.resolve(chapter.id)
        assertEquals(2, asked.size)
    }

    @Test
    fun `a failure is a load error and is not remembered`() {
        streams.mediaItem(chapter)
        answer = Load.Error(ErrorKind.OFFLINE)
        assertThrows(IOException::class.java) { streams.resolve(chapter.id) }
        answer = Load.Content(StreamRequest("https://v.example/b.m3u8"))
        assertEquals("https://v.example/b.m3u8", streams.resolve(chapter.id).url)
    }

    @Test
    fun `an id this app never queued is refused`() {
        assertNull(streams.mediaItem("https://evil.example/x.mp3"))
        assertThrows(IOException::class.java) { streams.resolve("nope") }
        assertEquals(emptyList<String>(), asked)
    }
}
