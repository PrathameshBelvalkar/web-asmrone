package app.echo.android.player

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import app.echo.data.model.PlaybackSettings
import app.echo.data.model.Track
import app.echo.data.repository.PlaySource
import app.echo.data.repository.PlayerController
import app.echo.data.repository.PlayerState
import app.echo.data.repository.SavedQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/** Where the controller reads S.9 and keeps listen progress (Room). */
interface ListenStore {
    suspend fun settings(): PlaybackSettings

    /** Where [track] was left; null to start at the beginning. */
    suspend fun position(track: Track): Long?
    suspend fun save(track: Track, workTitle: String?, positionMs: Long, durationMs: Long, finished: Boolean)

    /** The queue, kept between runs (null: empty), and where playback is in it. */
    suspend fun loadQueue(): SavedQueue? = null
    suspend fun saveQueue(queue: SavedQueue?) {}
    suspend fun savePlace(index: Int, positionMs: Long) {}
}

/**
 * The app's [PlayerController] over a Media3 [Player] (a MediaController of [PlaybackService]). The queue shown on
 * screen is kept here; the player's items mirror it one to one, so the lock screen, headphones and the app stay in step.
 *
 * @param scope runs on the main thread (the player's).
 * @param connect starts the service and connects; called once, on the first play.
 * @param setPauseAtEnd "stop at the end of this track", which the [Player] interface doesn't have.
 */
class Media3PlayerController(
    private val scope: CoroutineScope,
    private val connect: suspend () -> Player,
    private val item: (Track) -> MediaItem,
    private val store: ListenStore,
    private val setPauseAtEnd: (Boolean) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) : PlayerController {
    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state

    private var player: Player? = null
    private val connecting = Mutex()
    private var ticker: Job? = null
    private var sleep: Job? = null

    /** Counts play() and stop(), so a slow start doesn't overwrite a newer one. */
    private var generation = 0
    private var lastSavedAt = 0L

    /** A queue is on its way to the player: what is tapped meanwhile waits for it to arrive. */
    private var starting = false
    private var savedQueue: List<Track> = emptyList()
    private var savedIndex = -1

    private val listener = object : Player.Listener {
        override fun onEvents(p: Player, events: Player.Events) = sync()

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // The track before this one played to its end.
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                val s = _state.value
                s.current?.takeIf { it.id != mediaItem?.mediaId }?.let { save(it, s.durationMs, s) }
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) endSleepAtEnd()
            if (!playWhenReady) saveNow()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                val s = _state.value
                s.current?.let { save(it, s.durationMs, s) }
                endSleepAtEnd()
            }
        }
    }

    override fun play(queue: List<Track>, startIndex: Int, playingFrom: String, source: PlaySource) {
        if (queue.isEmpty()) return stop()
        val start = startIndex.coerceIn(0, queue.lastIndex)
        saveNow()
        val turn = ++generation
        starting = true
        // Shown at once; the service may take a moment to start.
        _state.update {
            it.copy(queue = queue, index = start, positionMs = 0, isPlaying = true, isLoading = true, failed = false, nextIndex = null, previousIndex = null, playingFrom = playingFrom, playSource = source)
        }
        scope.launch {
            val p = connected()
            if (p == null) {
                starting = false
                return@launch
            }
            val settings = store.settings()
            val from = if (settings.resume) store.position(queue[start])?.let { resumePoint(it, queue[start], settings) } else null
            if (turn != generation) return@launch
            // Shuffle stays on for a new queue, in an order of its own that starts at this track.
            val shuffled = p.shuffleModeEnabled
            if (shuffled) p.shuffleModeEnabled = false
            p.setMediaItems(queue.map(item), start, from ?: 0)
            if (shuffled) p.shuffleModeEnabled = true
            p.setPlaybackSpeed(settings.defaultSpeed)
            p.prepare()
            p.play()
            starting = false
            saveQueue()
        }
    }

    /** At start: the queue as it was left, paused. Nothing is loaded until it is used. */
    fun restore() {
        scope.launch {
            val saved = store.loadQueue() ?: return@launch
            if (generation != 0 || _state.value.queue.isNotEmpty()) return@launch
            savedQueue = saved.tracks
            savedIndex = saved.index
            _state.value = PlayerState(
                queue = saved.tracks, index = saved.index, positionMs = saved.positionMs, playingFrom = saved.playingFrom, playSource = saved.source,
            )
        }
    }

    /** Puts the shown queue (a restored one, or one the stopped service had) into the player, where it was left. */
    private suspend fun load(): Player? {
        val turn = generation
        starting = true
        val p = connected()
        val s = _state.value
        if (p == null || turn != generation || s.current == null) {
            starting = false
            return null
        }
        val settings = store.settings()
        p.pause()
        p.setMediaItems(s.queue.map(item), s.index, s.positionMs)
        p.setPlaybackSpeed(settings.defaultSpeed)
        p.prepare()
        starting = false
        return p
    }

    override fun playPause() = withPlayer { p ->
        when {
            p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE -> p.pause()
            else -> {
                // After a failure the player is idle; after the last track it is at the end.
                if (p.playbackState == Player.STATE_IDLE) p.prepare()
                if (p.playbackState == Player.STATE_ENDED) p.seekToDefaultPosition(p.currentMediaItemIndex)
                p.play()
            }
        }
    }

    override fun seekTo(positionMs: Long) = withPlayer { p ->
        p.seekTo(positionMs.coerceIn(0, _state.value.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE))
    }

    override fun next() = withPlayer(notLoaded = { s -> s.at(s.nextIndex ?: (s.index + 1)) }) { p ->
        saveNow()
        if (p.hasNextMediaItem()) {
            p.seekToNextMediaItem()
        } else {
            p.pause()
            if (_state.value.durationMs > 0) p.seekTo(_state.value.durationMs)
        }
    }

    /** Like every player: restart the track if more than 3 s in, otherwise go to the previous one. */
    override fun previous() = withPlayer(
        notLoaded = { s -> if (s.positionMs > RESTART_THRESHOLD_MS || s.previous == null) s.copy(positionMs = 0) else s.at(s.previousIndex ?: (s.index - 1)) },
    ) { p ->
        saveNow()
        if (p.currentPosition > RESTART_THRESHOLD_MS || !p.hasPreviousMediaItem()) p.seekTo(0) else p.seekToPreviousMediaItem()
    }

    override fun previousTrack() = withPlayer(notLoaded = { s -> s.at(s.previousIndex ?: (s.index - 1)) }) { p ->
        saveNow()
        if (p.hasPreviousMediaItem()) p.seekToPreviousMediaItem()
    }

    override fun skipTo(index: Int) = withPlayer(notLoaded = { s -> s.at(index) }) { p ->
        if (index in _state.value.queue.indices) {
            saveNow()
            p.seekToDefaultPosition(index)
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
        }
    }

    override fun move(from: Int, to: Int) = withPlayer { p ->
        val q = _state.value.queue
        if (from !in q.indices || to !in q.indices) return@withPlayer
        _state.update { it.copy(queue = q.toMutableList().apply { add(to, removeAt(from)) }) }
        p.moveMediaItem(from, to)
        sync()
    }

    override fun remove(index: Int) = withPlayer { p ->
        val q = _state.value.queue
        if (index !in q.indices) return@withPlayer
        if (q.size == 1) return@withPlayer stop()
        if (index == _state.value.index) saveNow()
        _state.update { it.copy(queue = q.toMutableList().apply { removeAt(index) }) }
        p.removeMediaItem(index)
        sync()
    }

    override fun setSpeed(speed: Float) = withPlayer { it.setPlaybackSpeed(speed.coerceIn(0.5f, 3f)) }
    override fun toggleShuffle() = withPlayer { it.shuffleModeEnabled = !it.shuffleModeEnabled }

    override fun toggleRepeat() = withPlayer {
        it.repeatMode = if (it.repeatMode == Player.REPEAT_MODE_ALL) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ALL
    }

    override fun setSleepTimer(minutes: Int?) {
        clearSleep()
        if (minutes == null) return
        val at = now() + minutes * 60_000L
        _state.update { it.copy(sleepAt = at, sleepMinutes = minutes) }
        sleep = scope.launch {
            delay(minutes * 60_000L)
            _state.update { it.copy(sleepAt = null, sleepMinutes = null) }
            player?.pause()
        }
    }

    override fun sleepAtEndOfTrack() {
        clearSleep()
        _state.update { it.copy(sleepAtEndOfTrack = true) }
        setPauseAtEnd(true)
    }

    override fun clearUpNext() = withPlayer { p ->
        val s = _state.value
        val current = s.current ?: return@withPlayer
        _state.update { it.copy(queue = listOf(current), index = 0) }
        if (s.index < s.queue.lastIndex) p.removeMediaItems(s.index + 1, s.queue.size)
        if (s.index > 0) p.removeMediaItems(0, s.index)
        sync()
    }

    override fun stop() {
        saveNow()
        generation++
        starting = false
        scope.launch { store.saveQueue(null) }
        savedQueue = emptyList()
        clearSleep()
        ticker?.cancel()
        ticker = null
        _state.value = PlayerState()
        player?.run {
            stop()
            clearMediaItems()
        }
    }

    // helpers

    private suspend fun connected(): Player? = connecting.withLock {
        player ?: try {
            connect().also {
                player = it
                it.addListener(listener)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Could not start the player")
            _state.update { it.copy(isPlaying = false, isLoading = false, failed = true) }
            null
        }
    }

    /** The start of another track; unchanged when there is none. */
    private fun PlayerState.at(to: Int): PlayerState =
        if (to in queue.indices) copy(index = to, positionMs = 0, nextIndex = null, previousIndex = null) else this

    /**
     * [notLoaded] is what [block] comes to for a queue the player doesn't have yet (restored, or the service stopped).
     * The queue is then loaded at that track: a seek sent right behind it to the service gets lost.
     */
    private fun withPlayer(notLoaded: ((PlayerState) -> PlayerState)? = null, block: (Player) -> Unit) {
        if (starting) return
        val p = player
        when {
            p != null && p.mediaItemCount > 0 -> block(p)
            _state.value.current != null -> {
                _state.update { (notLoaded?.invoke(it) ?: it).copy(isLoading = true) }
                scope.launch {
                    val loaded = load()
                    if (loaded == null) _state.update { it.copy(isLoading = false) } else if (notLoaded == null) block(loaded)
                }
            }
        }
    }

    /** The service went away (the system stopped it): the queue stays, paused, and the next play connects again. */
    fun disconnected() {
        saveNow()
        player = null
        ticker?.cancel()
        ticker = null
        starting = false
        clearSleep()
        _state.update { it.copy(isPlaying = false, isLoading = false) }
    }

    /** The player's state → [PlayerState]. Ignored while a new queue is on its way to the player. */
    private fun sync() {
        val p = player ?: return
        val s = _state.value
        if (p.mediaItemCount != s.queue.size || p.mediaItemCount == 0) return
        if (p.currentMediaItem?.mediaId != s.queue.getOrNull(p.currentMediaItemIndex)?.id) return
        val known = p.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        val index = p.currentMediaItemIndex
        // Some sites give no length per track (hentaiasmr.moe): the player knows it once the track is open.
        val queue = if (known != null && s.queue[index].durationMs <= 0) {
            s.queue.toMutableList().also { it[index] = it[index].copy(durationMs = known) }
        } else {
            s.queue
        }
        _state.value = s.copy(
            queue = queue,
            index = index,
            isPlaying = p.playWhenReady && p.playbackState != Player.STATE_IDLE && p.playbackState != Player.STATE_ENDED,
            positionMs = p.currentPosition.coerceAtLeast(0),
            speed = p.playbackParameters.speed,
            shuffle = p.shuffleModeEnabled,
            repeat = p.repeatMode == Player.REPEAT_MODE_ALL,
            isLoading = p.playWhenReady && p.playbackState == Player.STATE_BUFFERING,
            failed = p.playerError != null,
            nextIndex = p.nextMediaItemIndex.takeIf { it in queue.indices } ?: -1,
            previousIndex = p.previousMediaItemIndex.takeIf { it in queue.indices } ?: -1,
        )
        if (p.isPlaying) startTicking()
        saveQueue()
    }

    /** Keeps the queue when it changed, else only the track it is on. */
    private fun saveQueue() {
        val s = _state.value
        if (s.current == null || starting) return
        val same = s.queue.size == savedQueue.size && s.queue.indices.all { s.queue[it].id == savedQueue[it].id }
        if (same && s.index == savedIndex) return
        savedQueue = s.queue
        savedIndex = s.index
        scope.launch {
            if (same) store.savePlace(s.index, s.positionMs) else store.saveQueue(SavedQueue(s.queue, s.index, s.positionMs, s.playingFrom, s.playSource))
        }
    }

    private fun startTicking() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                if (player?.isPlaying != true) break
                sync()
                if (now() - lastSavedAt >= SAVE_EVERY_MS) saveNow()
            }
        }
    }

    private fun clearSleep() {
        sleep?.cancel()
        sleep = null
        if (_state.value.sleepAtEndOfTrack) setPauseAtEnd(false)
        _state.update { it.copy(sleepAt = null, sleepMinutes = null, sleepAtEndOfTrack = false) }
    }

    private fun endSleepAtEnd() {
        if (_state.value.sleepAtEndOfTrack) clearSleep()
    }

    private fun saveNow() {
        val p = player ?: return
        val s = _state.value
        val track = s.current ?: return
        if (p.currentMediaItem?.mediaId != track.id) return
        val at = p.currentPosition.coerceAtLeast(0)
        scope.launch { store.savePlace(s.index, at) }
        save(track, at, s)
    }

    /** S.9 "counts as finished": a work is done when its last track in the queue is. */
    private fun save(track: Track, positionMs: Long, s: PlayerState) {
        if (positionMs <= 0) return
        lastSavedAt = now()
        val duration = track.durationMs
        val at = s.queue.indexOfFirst { it.id == track.id }
        val last = s.queue.drop(at + 1).none { it.workId == track.workId }
        // The Library's Listening queue holds several works: its title is only the first one's.
        val oneWork = s.playSource == PlaySource.WORK && s.playingFrom.isNotEmpty() && s.queue.all { it.workId == track.workId }
        val title = s.playingFrom.takeIf { oneWork }
        scope.launch { store.save(track, title, positionMs, duration, finished = last && isFinished(positionMs, duration, store.settings())) }
    }

    private fun resumePoint(positionMs: Long, track: Track, settings: PlaybackSettings): Long? =
        positionMs.takeUnless { isFinished(it, track.durationMs, settings) }

    companion object {
        private const val TICK_MS = 250L
        private const val SAVE_EVERY_MS = 10_000L
        private const val RESTART_THRESHOLD_MS = 3_000L

        /**
         * Within S.9's distance of the end: the minutes or the percentage, whichever is nearer the end, so a short
         * track isn't "finished" at its start.
         */
        fun isFinished(positionMs: Long, durationMs: Long, settings: PlaybackSettings): Boolean {
            if (durationMs <= 0) return false
            val margin = minOf(settings.finishedThresholdMs, durationMs * settings.finishedThresholdPercent / 100)
            return positionMs >= durationMs - margin
        }
    }
}
