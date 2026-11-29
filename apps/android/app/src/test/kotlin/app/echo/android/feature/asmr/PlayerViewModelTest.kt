package app.echo.android.feature.asmr

import app.cash.turbine.test
import app.echo.android.feature.asmr.player.PlayerViewModel
import app.echo.android.feature.asmr.player.SleepChoice
import app.echo.android.feature.asmr.player.formatSpeed
import app.echo.android.testing.FakePlaylists
import app.echo.android.testing.MainDispatcherRule
import app.echo.data.fake.FakeAsmrRepository
import app.echo.data.fake.FakeCatalog
import app.echo.data.fake.FakeConfig
import app.echo.data.fake.FakePlayerController
import app.echo.data.repository.PlaySource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 1.8–1.11. */
class PlayerViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val tracks = FakeCatalog.works.first().tracks

    @Test
    fun `like follows the current track and is stored`() = runTest {
        val player = FakePlayerController(backgroundScope)
        val playlists = FakePlaylists()
        val vm = PlayerViewModel(player, playlists, lyrics = FakeAsmrRepository(FakeConfig(latencyMs = 0))::lyrics)
        player.play(tracks, 1, "Whispered bedtime story", PlaySource.WORK)
        vm.state.test {
            var s = awaitItem()
            while (s.player.current == null) s = awaitItem()
            vm.toggleLike()
            while (!s.liked) s = awaitItem()
            assertTrue(playlists.isLiked(tracks[1].id).first())
            player.next()
            while (s.player.index != 2 || s.liked) s = awaitItem()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the lyric line follows the position`() = runTest {
        val player = FakePlayerController(backgroundScope)
        val vm = PlayerViewModel(player, FakePlaylists(), lyrics = FakeAsmrRepository(FakeConfig(latencyMs = 0))::lyrics)
        player.play(tracks, 0)
        player.playPause()
        vm.state.test {
            var s = awaitItem()
            while (s.lyrics.isEmpty()) s = awaitItem()
            assertEquals(0, s.lyricIndex)
            player.seekTo(30_000)
            while (s.player.positionMs != 30_000L) s = awaitItem()
            assertEquals(2, s.lyricIndex)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `sleep choices`() = runTest {
        val player = FakePlayerController(backgroundScope)
        val vm = PlayerViewModel(player, FakePlaylists(), lyrics = FakeAsmrRepository(FakeConfig(latencyMs = 0))::lyrics)
        player.play(tracks, 0)
        vm.setSleep(SleepChoice.MIN_30)
        assertNotNull(player.state.value.sleepAt)
        assertEquals(30, player.state.value.sleepMinutes)
        vm.setSleep(SleepChoice.END_OF_TRACK)
        assertTrue(player.state.value.sleepAtEndOfTrack)
        vm.setSleep(SleepChoice.OFF)
        assertNull(player.state.value.sleepAt)
    }

    @Test
    fun `speed labels match Figma`() {
        assertEquals("1.0×", formatSpeed(1f))
        assertEquals("1.25×", formatSpeed(1.25f))
        assertEquals("0.75×", formatSpeed(0.75f))
    }

    @Test
    fun `a double-tap skips by the S9 length, within the track`() = runTest {
        val player = FakePlayerController(backgroundScope)
        val vm = PlayerViewModel(player, FakePlaylists(), kotlinx.coroutines.flow.flowOf(25), FakeAsmrRepository(FakeConfig(latencyMs = 0))::lyrics)
        player.play(tracks, 0)
        vm.state.test {
            var s = awaitItem()
            while (s.player.current == null || s.skipSeconds != 25) s = awaitItem()
            vm.skip(forward = true)
            assertEquals(25_000L, player.state.value.positionMs)
            vm.skip(forward = false)
            vm.skip(forward = false)
            assertEquals(0L, player.state.value.positionMs)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
