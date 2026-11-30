package app.echo.android.player

import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.FakeMediaSourceFactory
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.test.core.app.ApplicationProvider
import app.echo.data.fake.FakeAsmrRepository
import app.echo.data.fake.FakeConfig
import app.echo.data.model.PlaybackSettings
import app.echo.data.model.Track
import app.echo.data.repository.PlaySource
import app.echo.data.repository.SavedQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit

/** Media3PlayerController over a real ExoPlayer with fake 10-second media: queue, speed, sleep, resume and saving. */
@RunWith(RobolectricTestRunner::class)
class Media3PlayerControllerTest {
    private val player: ExoPlayer = TestExoPlayerBuilder(ApplicationProvider.getApplicationContext())
        .setMediaSourceFactory(FakeMediaSourceFactory())
        .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val streams = TrackStreams { FakeAsmrRepository(FakeConfig(latencyMs = 0)) }
    private val pauseAtEnd = mutableListOf<Boolean>()

    private class Store : ListenStore {
        var playback = PlaybackSettings()
        val positions = mutableMapOf<String, Long>()
        data class Saved(val id: String, val title: String?, val positionMs: Long, val finished: Boolean)
        val saved = mutableListOf<Saved>()
        override suspend fun settings() = playback
        override suspend fun position(track: Track) = positions[track.id]
        override suspend fun save(track: Track, workTitle: String?, positionMs: Long, durationMs: Long, finished: Boolean) {
            saved += Saved(track.id, workTitle, positionMs, finished)
        }
        var queue: SavedQueue? = null
        override suspend fun loadQueue() = queue
        override suspend fun saveQueue(queue: SavedQueue?) { this.queue = queue }
        override suspend fun savePlace(index: Int, positionMs: Long) { queue = queue?.copy(index = index, positionMs = positionMs) }
    }
    private val store = Store()
    private var connects = 0

    private val c = Media3PlayerController(
        scope = scope,
        connect = { connects++; player },
        item = streams::mediaItem,
        store = store,
        setPauseAtEnd = { on -> pauseAtEnd += on; player.pauseAtEndOfMediaItems = on },
    )

    private fun track(i: Int, durationMs: Long = 10_000, work: String = "w") =
        Track("t$i", work, "asmrone", "Track $i", "Artist", durationMs = durationMs)
    private val queue = (1..4).map { track(it) }

    @After fun release() {
        scope.cancel()
        player.release()
    }

    private fun idle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).run { if (ms > 0) idleFor(ms, TimeUnit.MILLISECONDS) else idle() }

    private fun until(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("never: $what; ${c.state.value} player=${player.playbackState} ${player.currentPosition}")
            idle(50)
            Thread.sleep(2)
        }
    }

    private fun play(start: Int = 0, from: String = "Work", source: PlaySource = PlaySource.WORK) {
        c.play(queue, start, from, source)
        until("items") { player.mediaItemCount == queue.size && player.currentMediaItemIndex == start }
    }

    @Test
    fun `play shows the queue at once, connects once, and plays from the chosen track`() {
        c.play(queue, 1, "Work")
        assertEquals("t2", c.state.value.current?.id)
        assertTrue(c.state.value.isPlaying)
        until("playing") { player.isPlaying }
        assertEquals(1, player.currentMediaItemIndex)
        play(2)
        assertEquals(1, connects)
        assertEquals("t3", c.state.value.current?.id)
        assertEquals("Work", c.state.value.playingFrom)
    }

    @Test
    fun `pause, next, previous and skip follow the player`() {
        play(1)
        until("playing") { player.isPlaying }
        c.playPause()
        until("paused") { !c.state.value.isPlaying }
        c.next()
        until("third") { c.state.value.index == 2 }
        c.previous() // less than 3 s in: the one before
        until("second") { c.state.value.index == 1 }
        c.seekTo(5_000)
        until("5 s") { c.state.value.positionMs == 5_000L }
        c.previous() // more than 3 s in: restart
        until("restart") { c.state.value.positionMs == 0L && c.state.value.index == 1 }
        c.skipTo(3)
        until("fourth") { c.state.value.index == 3 }
    }

    @Test
    fun `a change on the lock screen shows in the app`() {
        play()
        player.seekToNextMediaItem()
        until("second") { c.state.value.index == 1 }
        player.pause()
        until("paused") { !c.state.value.isPlaying }
    }

    @Test
    fun `move, remove and clear keep the player's items and the queue the same`() {
        play(1)
        c.move(1, 3)
        until("moved") { c.state.value.index == 3 }
        assertEquals(listOf("t1", "t3", "t4", "t2"), c.state.value.queue.map { it.id })
        c.remove(0)
        until("removed") { player.mediaItemCount == 3 && c.state.value.index == 2 }
        assertEquals("t2", c.state.value.current?.id)
        c.clearUpNext()
        until("cleared") { player.mediaItemCount == 1 }
        assertEquals(listOf("t2"), c.state.value.queue.map { it.id })
        assertEquals("t2", player.currentMediaItem?.mediaId)
        c.remove(0)
        assertNull(c.state.value.current)
        assertEquals(0, player.mediaItemCount)
    }

    @Test
    fun `speed starts at the S 9 default and can change, shuffle and repeat toggle`() {
        store.playback = PlaybackSettings(defaultSpeed = 1.25f)
        play()
        until("default speed") { c.state.value.speed == 1.25f }
        c.setSpeed(1.5f)
        until("new speed") { c.state.value.speed == 1.5f }
        c.toggleShuffle()
        c.toggleRepeat()
        until("modes") { c.state.value.shuffle && c.state.value.repeat }
        assertEquals(Player.REPEAT_MODE_ALL, player.repeatMode)
    }

    @Test
    fun `repeat goes on from the last track to the first, without it the queue ends`() {
        play(3)
        c.toggleRepeat()
        until("repeat") { c.state.value.repeat }
        c.next()
        until("first again") { c.state.value.index == 0 }
        c.previous()
        until("last again") { c.state.value.index == 3 }
        c.toggleRepeat()
        until("no repeat") { !c.state.value.repeat }
        c.next()
        until("ended") { !c.state.value.isPlaying }
        assertEquals(3, c.state.value.index)
        c.playPause() // from the start of the last track
        until("plays again") { player.isPlaying }
    }

    @Test
    fun `repeat with one track plays it again`() {
        c.play(queue.take(1), 0, "Work")
        until("items") { player.mediaItemCount == 1 }
        c.toggleRepeat()
        until("repeat") { c.state.value.repeat }
        c.next()
        until("again") { player.isPlaying && c.state.value.positionMs < 5_000 }
        assertEquals("t1", c.state.value.current?.id)
    }

    @Test
    fun `shuffle plays every track once from where it was turned on, and off goes back to the queue's order`() {
        player.addListener(ShuffleFromCurrent(player))
        repeat(5) {
            // Paused: the fake media plays (and goes on to the next track) at once.
            c.stop()
            play(2)
            player.pause()
            c.skipTo(2)
            c.toggleShuffle()
            if (!player.shuffleModeEnabled) c.toggleShuffle()
            until("shuffle") { c.state.value.shuffle && c.state.value.index == 2 }
            val heard = mutableListOf(c.state.value.current?.id)
            while (c.state.value.next != null) {
                val next = c.state.value.next?.id
                c.next()
                until("next") { c.state.value.current?.id == next }
                heard += next
            }
            assertEquals("t3", heard.first())
            assertEquals(setOf("t1", "t2", "t3", "t4"), heard.toSet())
            assertEquals(4, heard.size)
        }
        c.toggleShuffle()
        until("off") { !c.state.value.shuffle }
        c.skipTo(1)
        until("second") { c.state.value.index == 1 }
        assertEquals("t3", c.state.value.next?.id)
    }

    @Test
    fun `the sleep timer pauses, and turning it off cancels it`() {
        play()
        c.setSleepTimer(15)
        assertTrue(c.state.value.sleepAt != null)
        c.setSleepTimer(null)
        assertNull(c.state.value.sleepAt)
        c.setSleepTimer(1)
        player.repeatMode = Player.REPEAT_MODE_ALL // keeps playing past the fake media's end
        idle(61_000)
        until("asleep") { !player.playWhenReady }
        assertNull(c.state.value.sleepAt)
    }

    @Test
    fun `end of track stops there and then the option is off again`() {
        play(0)
        c.sleepAtEndOfTrack()
        until("stopped at the end") { !player.playWhenReady }
        assertEquals(0, player.currentMediaItemIndex)
        until("off") { !c.state.value.sleepAtEndOfTrack }
        assertEquals(listOf(true, false), pauseAtEnd)
    }

    @Test
    fun `resumes where the track was left, unless that is off or it was finished`() {
        store.positions["t2"] = 4_000
        play(1)
        until("resumed") { c.state.value.positionMs >= 4_000 }
        store.positions["t3"] = 9_900 // within 5 % of the end
        play(2)
        idle()
        assertTrue(player.currentPosition < 4_000)
        store.playback = PlaybackSettings(resume = false)
        c.playPause()
        play(1)
        assertTrue(player.currentPosition < 4_000)
    }

    @Test
    fun `saves on pause, with the work's title, finished only on its last track`() {
        play(0)
        c.seekTo(5_000)
        until("at 5 s") { player.currentPosition >= 5_000 }
        c.playPause()
        until("saved") { store.saved.any { it.id == "t1" } }
        assertEquals("Work", store.saved.last { it.id == "t1" }.title)
        assertFalse(store.saved.last { it.id == "t1" }.finished)

        play(3)
        until("ended") { player.playbackState == Player.STATE_ENDED }
        until("finished") { store.saved.any { it.id == "t4" && it.finished } }
        assertTrue(store.saved.none { it.id == "t1" && it.finished })
        c.playPause() // from the end: play the last track again
        until("again") { player.playWhenReady && player.playbackState != Player.STATE_ENDED }
    }

    @Test
    fun `a queue of several works doesn't give them all the first one's title`() {
        c.play(listOf(track(1), track(2, work = "other")), 1, "Work")
        until("playing") { player.currentPosition > 500 }
        c.playPause()
        until("saved") { store.saved.isNotEmpty() }
        assertNull(store.saved.last().title)
    }

    @Test
    fun `a track with no length gets it from the player`() {
        c.play(listOf(track(1, durationMs = 0)), 0, "Work")
        until("length") { c.state.value.durationMs > 0 }
    }

    @Test
    fun `the track shows as loading until it plays, and the next one is the player's`() {
        c.play(queue, 0, "Work")
        assertTrue(c.state.value.isLoading)
        until("playing") { !c.state.value.isLoading && player.isPlaying }
        assertFalse(c.state.value.failed)
        assertEquals("t2", c.state.value.next?.id)
        c.skipTo(3)
        until("last") { c.state.value.index == 3 }
        assertNull(c.state.value.next)
        c.toggleRepeat()
        until("repeat") { c.state.value.next?.id == "t1" }
    }

    @Test
    fun `sleep keeps the minutes picked`() {
        play()
        c.setSleepTimer(15)
        assertEquals(15, c.state.value.sleepMinutes)
        c.setSleepTimer(null)
        assertNull(c.state.value.sleepMinutes)
    }

    @Test
    fun `stop empties the queue, and a lost service leaves it paused`() {
        play()
        c.stop()
        assertTrue(c.state.value.queue.isEmpty())
        assertEquals(0, player.mediaItemCount)
        play()
        c.disconnected()
        assertEquals("t1", c.state.value.current?.id)
        assertFalse(c.state.value.isPlaying)
        c.play(queue, 0, "Work")
        until("reconnected") { connects == 2 }
    }

    @Test
    fun `the queue is kept, and comes back paused where it was left`() {
        play(1, from = "Mix", source = PlaySource.PLAYLIST)
        until("kept") { store.queue?.index == 1 }
        assertEquals(queue.map { it.id }, store.queue?.tracks?.map { it.id })
        c.next()
        until("place kept") { store.queue?.index == 2 }
        c.remove(0)
        until("change kept") { store.queue?.tracks?.size == 3 }
        c.stop()
        until("emptied") { store.queue == null }

        store.queue = SavedQueue(queue, 2, 4_000, "Mix", PlaySource.PLAYLIST)
        val fresh = Media3PlayerController(scope, { connects++; player }, streams::mediaItem, store, {})
        val before = connects
        fresh.restore()
        until("shown") { fresh.state.value.current?.id == "t3" }
        assertEquals(4_000L, fresh.state.value.positionMs)
        assertEquals("Mix", fresh.state.value.playingFrom)
        assertEquals(PlaySource.PLAYLIST, fresh.state.value.playSource)
        assertFalse(fresh.state.value.isPlaying)
        assertEquals("nothing is loaded until it is used", before, connects)
        fresh.playPause()
        until("plays on") { player.currentMediaItemIndex == 2 && player.mediaItemCount == 4 && player.playWhenReady }
    }

    @Test
    fun `a restored queue can go to another track first`() {
        store.queue = SavedQueue(queue, 0, 1_000, "Work", PlaySource.WORK)
        c.restore()
        until("shown") { c.state.value.current?.id == "t1" }
        c.skipTo(3)
        until("there") { player.mediaItemCount == 4 && c.state.value.index == 3 }
    }

    @Test
    fun `next and previous on a restored queue load it at that track, shown at once`() {
        store.queue = SavedQueue(queue, 1, 1_000, "Work", PlaySource.WORK)
        c.restore()
        until("shown") { c.state.value.current?.id == "t2" }
        c.next()
        assertEquals(2, c.state.value.index)
        until("loaded there") { player.mediaItemCount == 4 && player.currentMediaItemIndex == 2 && !c.state.value.isLoading }
        assertFalse("still paused", player.playWhenReady)
        c.previousTrack()
        until("back") { c.state.value.index == 1 }
    }

    @Test
    fun `finished is the nearer of the minutes and the percentage`() {
        val s = PlaybackSettings()
        assertFalse(Media3PlayerController.isFinished(60_000, 3 * 60_000L, s)) // 2 min would finish it at its start
        assertTrue(Media3PlayerController.isFinished(59 * 60_000L, 60 * 60_000L, s))
        assertFalse(Media3PlayerController.isFinished(57 * 60_000L - 1, 60 * 60_000L, s))
        assertFalse(Media3PlayerController.isFinished(5_000, 0, s))
    }
}
