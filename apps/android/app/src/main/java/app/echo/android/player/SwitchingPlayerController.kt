package app.echo.android.player

import app.echo.data.model.Track
import app.echo.data.repository.PlaySource
import app.echo.data.repository.PlayerController
import app.echo.data.repository.PlayerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

/**
 * The fake player for the fake catalogue, the real one for the real sites, behind one [PlayerController] that the
 * long-lived shell can keep. Switching stops what was playing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SwitchingPlayerController(
    scope: CoroutineScope,
    private val real: StateFlow<Boolean>,
    private val fakePlayer: PlayerController,
    createReal: () -> PlayerController,
) : PlayerController {
    private val realPlayer by lazy(createReal)
    private val active: PlayerController get() = if (real.value) realPlayer else fakePlayer

    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state

    init {
        // Unconfined: a change in the active player shows here at once.
        scope.launch(Dispatchers.Unconfined) {
            var last: Boolean? = null
            (real as Flow<Boolean>).flatMapLatest { isReal ->
                last?.let { was -> if (was != isReal) (if (was) realPlayer else fakePlayer).stop() }
                last = isReal
                (if (isReal) realPlayer else fakePlayer).state
            }.collect { _state.value = it }
        }
    }

    override fun play(queue: List<Track>, startIndex: Int, playingFrom: String, source: PlaySource) =
        active.play(queue, startIndex, playingFrom, source)
    override fun playPause() = active.playPause()
    override fun seekTo(positionMs: Long) = active.seekTo(positionMs)
    override fun next() = active.next()
    override fun previous() = active.previous()
    override fun previousTrack() = active.previousTrack()
    override fun skipTo(index: Int) = active.skipTo(index)
    override fun move(from: Int, to: Int) = active.move(from, to)
    override fun remove(index: Int) = active.remove(index)
    override fun setSpeed(speed: Float) = active.setSpeed(speed)
    override fun toggleShuffle() = active.toggleShuffle()
    override fun toggleRepeat() = active.toggleRepeat()
    override fun setSleepTimer(minutes: Int?) = active.setSleepTimer(minutes)
    override fun sleepAtEndOfTrack() = active.sleepAtEndOfTrack()
    override fun clearUpNext() = active.clearUpNext()
    override fun stop() = active.stop()
}
