package app.echo.android.feature.shared.theater

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.Build
import android.util.Rational
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.OnPictureInPictureModeChangedProvider
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.compose.ContentFrame
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import kotlin.math.roundToInt
import android.media.AudioManager
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import app.echo.android.R
import app.echo.android.feature.jav.clock
import app.echo.designsystem.component.echo.ReaderTheme
import app.echo.designsystem.icon.EchoIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * What the theater plays: the line over the title ("ABC-101", "EPISODE 1 · SUB EN"), the title, its catalogue length,
 * where to start, and the stream ([videoUrl], HLS or a progressive file, fetched with [headers], e.g. a Referer).
 * A null [videoUrl] means there's nothing to play yet.
 */
data class TheaterMedia(
    val overline: String,
    val title: String,
    val durationMs: Long,
    val startMs: Long = 0,
    val videoUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

enum class TheaterStatus {
    /** Finding the stream, or the player is getting its first frames. */
    LOADING,
    READY,
    /** The title has no stream ([TheaterMedia.videoUrl] is null). */
    NO_VIDEO,
    /** The title or its stream couldn't be loaded; Try again reloads it where it stopped. */
    ERROR,
}

data class TheaterState(
    val media: TheaterMedia? = null,
    val status: TheaterStatus = TheaterStatus.LOADING,
    val positionMs: Long = 0,
    /** The stream's length once the player knows it; the catalogue's until then. */
    val durationMs: Long = 0,
    /** Play was asked for (it may still be buffering). */
    val playing: Boolean = false,
    val buffering: Boolean = false,
    /** Played to the end: the big button plays it again. */
    val ended: Boolean = false,
    val speed: Float = 1f,
    val quality: String = QUALITY_AUTO,
    /** Auto, then the stream's video heights, highest first ("1080p", "720p", …). */
    val qualities: List<String> = listOf(QUALITY_AUTO),
)

const val QUALITY_AUTO = "Auto"
private val Speeds = listOf(1f, 1.25f, 1.5f, 2f)
private const val SKIP_MS = 10_000L
private const val TICK_MS = 250L
private const val HIDE_CONTROLS_MS = 3_000L

/** A saved position this close to the end (or past it: the stream is shorter than the catalogue says) starts over. */
private const val RESUME_END_MARGIN_MS = 5_000L

/**
 * Plays [load]'s media with Media3 ExoPlayer, from its start, and calls [save] with the position whenever it pauses,
 * closes or ends. 3.7 and H.11 differ only in what they load and where they save. The player lives in the ViewModel,
 * so it keeps playing through rotation and picture-in-picture.
 *
 * A second, muted player at the lowest quality shows the frame under the seek bar's thumb while it's dragged.
 */
@OptIn(UnstableApi::class)
class TheaterViewModel(
    private val load: suspend () -> TheaterMedia?,
    private val save: suspend (positionMs: Long, durationMs: Long, finished: Boolean) -> Unit,
    private val newPlayer: () -> ExoPlayer,
) : ViewModel() {
    private val _state = MutableStateFlow(TheaterState())
    val state: StateFlow<TheaterState> = _state

    /** Made when there's a stream to play, released with the ViewModel. */
    private val _player = MutableStateFlow<ExoPlayer?>(null)
    val player: StateFlow<Player?> = _player

    /** The seek preview's player: made on the first drag, kept for the next ones, dropped when the stream changes. */
    private val _previewPlayer = MutableStateFlow<ExoPlayer?>(null)
    val previewPlayer: StateFlow<Player?> = _previewPlayer

    /** Quality label → the video track it pins. */
    private var qualityTracks: Map<String, TrackSelectionOverride> = emptyMap()

    /** The start position still has to be checked against the stream's real length. */
    private var startUnchecked = false

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = sync(player)

        override fun onPlaybackStateChanged(playbackState: Int) {
            val player = _player.value ?: return
            if (playbackState == Player.STATE_READY && startUnchecked) {
                startUnchecked = false
                val duration = player.duration
                if (duration != C.TIME_UNSET && player.currentPosition >= duration - RESUME_END_MARGIN_MS) player.seekTo(0)
            }
            if (playbackState == Player.STATE_ENDED) persist(finished = true)
        }

        override fun onPlayerError(error: PlaybackException) {
            _state.update { it.copy(status = TheaterStatus.ERROR, buffering = false) }
        }

        override fun onTracksChanged(tracks: Tracks) {
            qualityTracks = videoQualities(tracks)
            _state.update { s ->
                val labels = listOf(QUALITY_AUTO) + qualityTracks.keys
                s.copy(qualities = labels, quality = s.quality.takeIf { it in labels } ?: QUALITY_AUTO)
            }
        }
    }

    init {
        viewModelScope.launch { open(positionMs = null) }
        // The player has no position callback: poll it while the theater is open.
        viewModelScope.launch {
            while (isActive) {
                delay(TICK_MS)
                _player.value?.let { p -> _state.update { it.copy(positionMs = p.currentPosition.coerceAtLeast(0)) } }
            }
        }
    }

    /** Loads the media and starts it at [positionMs] (or where it was left). */
    private suspend fun open(positionMs: Long?) {
        _state.update { it.copy(status = TheaterStatus.LOADING) }
        releasePreview()
        val media = runCatching { load() }.getOrNull()
        if (media == null) {
            _state.update { it.copy(status = TheaterStatus.ERROR) }
            return
        }
        val start = (positionMs ?: media.startMs).coerceAtLeast(0)
        _state.update { it.copy(media = media, positionMs = start, durationMs = media.durationMs) }
        val url = media.videoUrl
        if (url == null) {
            _state.update { it.copy(status = TheaterStatus.NO_VIDEO) }
            return
        }
        // A retry keeps playing or paused as it was; the first open plays.
        val play = _player.value?.playWhenReady ?: true
        val player = _player.value ?: newPlayer().also {
            it.addListener(listener)
            _player.value = it
        }
        player.setMediaSource(mediaSource(url, media.headers), start)
        player.setPlaybackSpeed(_state.value.speed)
        startUnchecked = start > 0
        player.prepare()
        player.playWhenReady = play
    }

    /** Copies what the player is doing into the state. */
    private fun sync(player: Player) {
        _state.update { s ->
            val failed = player.playerError != null
            s.copy(
                positionMs = player.currentPosition.coerceAtLeast(0),
                durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: s.durationMs,
                playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED,
                buffering = !failed && player.playbackState == Player.STATE_BUFFERING,
                ended = player.playbackState == Player.STATE_ENDED,
                status = when {
                    failed -> TheaterStatus.ERROR
                    player.playbackState == Player.STATE_IDLE -> s.status
                    player.playbackState == Player.STATE_BUFFERING && s.status == TheaterStatus.LOADING -> TheaterStatus.LOADING
                    else -> TheaterStatus.READY
                },
            )
        }
    }

    fun togglePlay() = if (_state.value.playing) pause() else play()

    private fun play() {
        val player = _player.value ?: return
        // Finished: play again from the start.
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        player.play()
    }

    fun pause() {
        val player = _player.value ?: return
        player.pause()
        persist()
    }

    fun seekTo(ms: Long) {
        val player = _player.value ?: return
        val target = ms.coerceIn(0, _state.value.durationMs.coerceAtLeast(0))
        player.seekTo(target)
        _state.update { it.copy(positionMs = target) }
    }

    fun skip(deltaMs: Long) = seekTo((_player.value?.currentPosition ?: _state.value.positionMs) + deltaMs)

    fun nextSpeed() {
        val next = Speeds[(Speeds.indexOf(_state.value.speed) + 1) % Speeds.size]
        _player.value?.setPlaybackSpeed(next)
        _state.update { it.copy(speed = next) }
    }

    /** Auto lets the player adapt to the connection; a height pins that video track. */
    fun setQuality(value: String) {
        val player = _player.value ?: return
        val params = player.trackSelectionParameters.buildUpon()
        val override = qualityTracks[value]
        if (override == null) params.clearOverridesOfType(C.TRACK_TYPE_VIDEO) else params.setOverrideForType(override)
        player.trackSelectionParameters = params.build()
        _state.update { it.copy(quality = if (override == null) QUALITY_AUTO else value) }
    }

    /**
     * The seek bar is being dragged to [ms]: show that frame in the preview. The preview player loads the lowest
     * quality without sound and stays paused; scrubbing mode makes its many quick seeks cheap.
     */
    fun preview(ms: Long) {
        val media = _state.value.media ?: return
        val url = media.videoUrl ?: return
        val preview = _previewPlayer.value ?: newPlayer().also { p ->
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setForceLowestBitrate(true)
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .build()
            p.volume = 0f
            p.setScrubbingModeEnabled(true)
            p.setMediaSource(mediaSource(url, media.headers), ms)
            p.prepare()
            _previewPlayer.value = p
        }
        preview.seekTo(ms)
    }

    private fun releasePreview() {
        _previewPlayer.value?.release()
        _previewPlayer.value = null
    }

    /** After an error: load again from where it stopped. */
    fun retry() {
        val at = _player.value?.currentPosition ?: _state.value.positionMs
        viewModelScope.launch { open(positionMs = at) }
    }

    private fun persist(finished: Boolean = false) {
        val s = _state.value
        if (s.media == null || s.status == TheaterStatus.NO_VIDEO) return
        val position = if (finished) s.durationMs else _player.value?.currentPosition ?: s.positionMs
        viewModelScope.launch { save(position, s.durationMs, finished) }
    }

    override fun onCleared() {
        // The pause when the screen closed has already saved the position.
        _player.value?.run {
            removeListener(listener)
            release()
        }
        _player.value = null
        releasePreview()
    }
}

/** The stream at [url] (HLS or progressive, picked from the address), fetched with [headers]. */
@OptIn(UnstableApi::class)
private fun mediaSource(url: String, headers: Map<String, String>) =
    DefaultMediaSourceFactory(
        DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(headers),
    ).createMediaSource(MediaItem.fromUri(url))

/** The stream's video tracks by height ("1080p" …), highest first; the first track of each height. */
@OptIn(UnstableApi::class)
private fun videoQualities(tracks: Tracks): Map<String, TrackSelectionOverride> {
    val byHeight = sortedMapOf<Int, TrackSelectionOverride>(compareByDescending { it })
    tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.forEach { group ->
        for (i in 0 until group.length) {
            val height = group.getTrackFormat(i).height
            if (height > 0 && group.isTrackSupported(i) && height !in byHeight) {
                byHeight[height] = TrackSelectionOverride(group.mediaTrackGroup, i)
            }
        }
    }
    return byHeight.entries.associate { (height, override) -> "${height}p" to override }
}

/**
 * The theater around [vm]: opens in landscape (the rotate button switches to portrait and back), keeps the screen on
 * while playing, and pauses and saves when it closes or the app goes to the background (not for a rotation, nor in
 * picture-in-picture). [closeIcon] is H.11's ✕ instead of ←.
 */
@Composable
fun TheaterRoute(
    vm: TheaterViewModel,
    code: String,
    onBack: () -> Unit,
    closeIcon: Boolean = false,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val player by vm.player.collectAsStateWithLifecycle()
    val previewPlayer by vm.previewPlayer.collectAsStateWithLifecycle()
    val activity = LocalContext.current.findActivity()
    val inPip = rememberInPictureInPicture(activity)
    var landscape by rememberSaveable { mutableStateOf(true) }
    DisposableEffect(activity, landscape) {
        activity?.requestedOrientation =
            if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        onDispose { }
    }
    DisposableEffect(activity) {
        onDispose {
            // Recreated for a rotation or picture-in-picture: the same theater comes straight back.
            if (activity?.isChangingConfigurations != true) {
                vm.pause()
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (activity?.isChangingConfigurations != true) vm.pause()
    }
    val view = LocalView.current
    DisposableEffect(view, state.playing) {
        view.keepScreenOn = state.playing
        onDispose { view.keepScreenOn = false }
    }
    // While playing, leaving the app (Home) carries the video on in picture-in-picture (Android 12+).
    DisposableEffect(activity, state.playing) {
        if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { activity.setPictureInPictureParams(pipParams(autoEnter = state.playing)) }
        }
        onDispose {
            if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !activity.isChangingConfigurations) {
                runCatching { activity.setPictureInPictureParams(pipParams(autoEnter = false)) }
            }
        }
    }
    val audio = remember(activity) { activity?.getSystemService(AudioManager::class.java) }
    // The brightness a swipe set lasts while the theater is open.
    DisposableEffect(activity) {
        onDispose {
            if (activity?.isChangingConfigurations != true) activity?.setBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        }
    }
    TheaterScreen(
        state = state,
        player = player,
        previewPlayer = previewPlayer,
        code = code,
        onBack = onBack,
        onTogglePlay = vm::togglePlay,
        onSeek = vm::seekTo,
        onPreview = vm::preview,
        onSkip = vm::skip,
        onSpeed = vm::nextSpeed,
        onQuality = vm::setQuality,
        onRetry = vm::retry,
        landscape = landscape,
        onRotate = { landscape = !landscape },
        closeIcon = closeIcon,
        inPip = inPip,
        onPip = { activity?.let { runCatching { it.enterPictureInPictureMode(pipParams(autoEnter = state.playing)) } } },
        brightness = activity?.let { a -> { a.brightness() } },
        onBrightness = { activity?.setBrightness(it.coerceAtLeast(MIN_BRIGHTNESS)) },
        volume = audio?.let { a -> { a.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / a.getStreamMaxVolume(AudioManager.STREAM_MUSIC) } },
        onVolume = { v -> audio?.let { it.setStreamVolume(AudioManager.STREAM_MUSIC, (v * it.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).roundToInt(), 0) } },
    )
}

/** Not quite black: a screen at 0 can't be seen to swipe back up. */
private const val MIN_BRIGHTNESS = 0.01f

/** This window's brightness, 0–1: its own once a swipe set it, the system's until then. */
private fun Activity.brightness(): Float {
    val own = window.attributes.screenBrightness
    if (own >= 0f) return own
    return Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
}

private fun Activity.setBrightness(value: Float) {
    window.attributes = window.attributes.apply { screenBrightness = value }
}

private fun pipParams(autoEnter: Boolean): PictureInPictureParams = PictureInPictureParams.Builder()
    .setAspectRatio(Rational(16, 9))
    .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAutoEnterEnabled(autoEnter) }
    .build()

/** Whether the activity is in picture-in-picture now (the controls hide there: the window is too small). */
@Composable
private fun rememberInPictureInPicture(activity: Activity?): Boolean {
    var inPip by remember(activity) { mutableStateOf(activity?.isInPictureInPictureMode == true) }
    DisposableEffect(activity) {
        val provider = activity as? OnPictureInPictureModeChangedProvider
        val listener = Consumer<PictureInPictureModeChangedInfo> { inPip = it.isInPictureInPictureMode }
        provider?.addOnPictureInPictureModeChangedListener(listener)
        onDispose { provider?.removeOnPictureInPictureModeChangedListener(listener) }
    }
    return inPip
}

private fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}


/**
 * Figma "Video Player · Mobile Player" (the community kit), with our controls: the video on black under a 30 % shade.
 * Tap to show or hide the controls; they hide after 3 s of playing (not while a menu is open or the bar is held).
 *
 * - Top: back (or close) on the left; on the right, glass buttons for speed, quality, rotate, picture-in-picture and
 *   exit full screen (leaves the theater).
 * - Centre: back 10 · play/pause (a spinner while it buffers, replay once it ended) · forward 10, as glass circles.
 * - Bottom, over a dark gradient: title with the overline under it, "position / duration", and a thin progress bar.
 *   Dragging it shows the frame there and its time above the thumb; the video seeks once, on release.
 *
 * A message when there's no video or it can't play. [player] and [previewPlayer] are null in previews and until
 * there's a stream.
 */
@Composable
@OptIn(UnstableApi::class)
fun TheaterScreen(
    state: TheaterState,
    player: Player?,
    code: String,
    onBack: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkip: (Long) -> Unit,
    onSpeed: () -> Unit,
    onQuality: (String) -> Unit,
    onPip: () -> Unit,
    previewPlayer: Player? = null,
    onPreview: (Long) -> Unit = {},
    onRetry: () -> Unit = {},
    landscape: Boolean = true,
    onRotate: () -> Unit = {},
    closeIcon: Boolean = false,
    inPip: Boolean = false,
    brightness: (() -> Float)? = null,
    onBrightness: (Float) -> Unit = {},
    volume: (() -> Float)? = null,
    onVolume: (Float) -> Unit = {},
) = ReaderTheme {
    var controls by rememberSaveable { mutableStateOf(true) }
    var feedback by remember { mutableStateOf<GestureFeedback?>(null) }
    var skip by remember { mutableStateOf<SkipBadge?>(null) }
    var menu by remember { mutableStateOf(false) }
    var scrubbing by remember { mutableStateOf(false) }
    val waiting = state.status == TheaterStatus.LOADING || state.buffering
    LaunchedEffect(controls, state.playing, menu, state.speed, scrubbing) {
        if (controls && state.playing && !menu && !scrubbing) {
            delay(HIDE_CONTROLS_MS)
            controls = false
        }
    }
    val edge = if (landscape) 32.dp else 16.dp
    val hideLabel = stringResource(R.string.a11y_hide_controls)
    val showLabel = stringResource(R.string.a11y_show_controls)
    Box(
        Modifier.fillMaxSize().background(Color.Black).testTag("screen:$code")
            .semantics {
                onClick(label = if (controls) hideLabel else showLabel) { controls = !controls; true }
            }
            .theaterGestures(
                seekable = state.status == TheaterStatus.READY,
                positionMs = { state.positionMs },
                durationMs = { state.durationMs },
                brightness = brightness,
                volume = volume,
                onTap = { controls = !controls },
                onDoubleTap = { forward ->
                    onSkip(if (forward) SKIP_MS else -SKIP_MS)
                    val last = skip
                    val step = (SKIP_MS / 1000).toInt()
                    // Taps in a row on the same side add up while the badge is still up.
                    skip = if (last != null && last.forward == forward && feedbackFresh(last)) {
                        last.copy(seconds = last.seconds + step, tick = last.tick + 1, at = now())
                    } else {
                        SkipBadge(forward, step, 0, now())
                    }
                },
                onSeeking = {
                    if (feedback == null) controls = false
                    feedback = it
                    onPreview(it.targetMs)
                },
                onSeekDone = onSeek,
                onLevel = {
                    if (feedback == null) controls = false
                    feedback = it
                    if (it.brightness) onBrightness(it.value) else onVolume(it.value)
                },
                onEnd = { feedback = null },
            ),
    ) {
        if (player != null && state.status != TheaterStatus.NO_VIDEO) {
            // Keeps the video's ratio, letterboxed in black; holds the last frame while seeking or switching quality.
            ContentFrame(player = player, modifier = Modifier.fillMaxSize(), keepContentOnReset = true)
        }
        if (inPip) return@Box
        when (state.status) {
            TheaterStatus.NO_VIDEO -> Message(
                stringResource(R.string.state_no_video_title), stringResource(R.string.state_no_video_body),
                Modifier.align(Alignment.Center),
            )
            TheaterStatus.ERROR -> Message(
                stringResource(R.string.theater_error_title), stringResource(R.string.theater_error_body),
                Modifier.align(Alignment.Center), onRetry,
            )
            else -> if (waiting && !controls) Spinner(Modifier.align(Alignment.Center))
        }
        GestureOverlays(feedback, skip, state.durationMs, previewPlayer)
        AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.3f))) {
                Row(
                    Modifier.fillMaxWidth().align(Alignment.TopCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .padding(horizontal = edge, vertical = if (landscape) 24.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GlassButton(
                        if (closeIcon) EchoIcons.Close else EchoIcons.ArrowBack,
                        stringResource(app.echo.designsystem.R.string.echo_cd_back), onBack,
                    )
                    Spacer(Modifier.weight(1f))
                    SpeedButton(state.speed, onSpeed)
                    QualityMenu(state.quality, state.qualities, onQuality, menu) { menu = it }
                    GlassButton(
                        EchoIcons.RotateLeft,
                        stringResource(if (landscape) R.string.theater_portrait else R.string.theater_landscape),
                        onRotate,
                    )
                    GlassButton(EchoIcons.PictureInPicture, stringResource(R.string.jav_pip), onPip)
                    GlassButton(R.drawable.theater_exit_fullscreen, stringResource(R.string.theater_exit_fullscreen), onBack, tint = false)
                }
                if (state.status == TheaterStatus.READY || state.status == TheaterStatus.LOADING) {
                    CentreControls(state.playing, state.ended, waiting, onTogglePlay, onSkip, Modifier.align(Alignment.Center))
                }
                InfoAndProgress(
                    state, previewPlayer, onSeek, onPreview, { scrubbing = it }, edge,
                    Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }
}

@Composable
private fun Spinner(modifier: Modifier) = CircularProgressIndicator(modifier.size(48.dp), color = Color.White)

/** No video, or it can't play: a title, a line, and Try again when there's something to retry. */
@Composable
private fun Message(title: String, body: String, modifier: Modifier, onRetry: (() -> Unit)? = null) {
    Column(modifier.padding(horizontal = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = Color.White, textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.7f), textAlign = TextAlign.Center)
        if (onRetry != null) {
            Box(Modifier.padding(top = 8.dp)) {
                Box(
                    Modifier.glass(RoundedCornerShape(50)).clickable(onClick = onRetry).padding(horizontal = 24.dp, vertical = 12.dp),
                ) { Text(stringResource(R.string.state_try_again), color = Color.White, fontSize = 14.sp) }
            }
        }
    }
}

/**
 * The kit's glass: black at 25 % with a 1 dp rim that fades from white (top right) to nothing (bottom), and a faint
 * light edge inside on the top left.
 */
internal fun Modifier.glass(shape: Shape = CircleShape): Modifier = this
    .clip(shape)
    .background(Color.Black.copy(alpha = 0.25f), shape)
    .drawWithCache {
        val rim = Brush.linearGradient(
            listOf(Color.White.copy(alpha = 0.2f), Color.Transparent),
            start = Offset(size.width * 0.88f, size.height * 0.07f),
            end = Offset(size.width * 0.5f, size.height),
        )
        val outline = shape.createOutline(size, layoutDirection, this)
        onDrawWithContent {
            drawContent()
            drawOutline(outline, rim, style = Stroke(1.dp.toPx() * 2))
        }
    }

/** A 48 dp glass circle with a 24 dp white icon ([tint] off for the kit's own icons, drawn white already). */
@Composable
private fun GlassButton(icon: Int, description: String, onClick: () -> Unit, tint: Boolean = true) {
    Box(Modifier.size(48.dp).glass().clickable(onClick = onClick, role = Role.Button), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), description, Modifier.size(24.dp), tint = if (tint) Color.White else Color.Unspecified)
    }
}

/** Speed: the icon at 1×, the speed itself ("1.5×") once it's changed; each tap moves to the next speed. */
@Composable
private fun SpeedButton(speed: Float, onSpeed: () -> Unit) {
    val label = stringResource(R.string.jav_speed)
    Box(
        Modifier.size(48.dp).glass().clickable(onClick = onSpeed, role = Role.Button)
            .semantics { contentDescription = "$label ${speed}×" },
        contentAlignment = Alignment.Center,
    ) {
        if (speed == 1f) {
            Icon(painterResource(EchoIcons.Speed), null, Modifier.size(24.dp), tint = Color.White)
        } else {
            Text(speedLabel(speed), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

private fun speedLabel(speed: Float): String = (if (speed % 1f == 0f) speed.toInt().toString() else speed.toString()) + "×"

/** Quality: a glass button with a dark menu of Auto and the stream's heights, the current one ticked. */
@Composable
private fun QualityMenu(quality: String, qualities: List<String>, onQuality: (String) -> Unit, open: Boolean, onOpen: (Boolean) -> Unit) {
    Box {
        GlassButton(EchoIcons.Settings, stringResource(R.string.jav_quality), { onOpen(true) })
        DropdownMenu(
            expanded = open,
            onDismissRequest = { onOpen(false) },
            shape = RoundedCornerShape(16.dp),
            containerColor = Color(0xF0161616),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
        ) {
            qualities.forEach { q ->
                DropdownMenuItem(
                    text = { Text(if (q == QUALITY_AUTO) stringResource(R.string.jav_quality_auto) else q, color = Color.White, fontSize = 14.sp) },
                    onClick = { onQuality(q); onOpen(false) },
                    leadingIcon = { if (q == quality) Icon(painterResource(EchoIcons.Check), null, tint = Color.White) },
                )
            }
        }
    }
}

/** Back 10 (64) · play/pause (96) · forward 10 (64), 16 apart, as the kit's "Main Controller". */
@Composable
private fun CentreControls(playing: Boolean, ended: Boolean, waiting: Boolean, onTogglePlay: () -> Unit, onSkip: (Long) -> Unit, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        SkipButton(R.drawable.theater_back_10, stringResource(R.string.jav_replay_10)) { onSkip(-SKIP_MS) }
        Box(Modifier.size(96.dp).glass().clickable(onClick = onTogglePlay, role = Role.Button), contentAlignment = Alignment.Center) {
            when {
                waiting -> CircularProgressIndicator(Modifier.size(40.dp), color = Color.White, strokeWidth = 3.dp)
                ended -> Icon(painterResource(R.drawable.theater_replay), stringResource(R.string.theater_play_again), Modifier.size(58.dp), tint = Color.Unspecified)
                else -> Icon(
                    painterResource(if (playing) R.drawable.theater_pause else R.drawable.theater_play),
                    stringResource(if (playing) R.string.jav_pause else R.string.jav_play),
                    Modifier.size(58.dp),
                    tint = Color.Unspecified,
                )
            }
        }
        SkipButton(R.drawable.theater_forward_10, stringResource(R.string.jav_forward_10)) { onSkip(SKIP_MS) }
    }
}

@Composable
private fun SkipButton(icon: Int, description: String, onClick: () -> Unit) {
    Box(Modifier.size(64.dp).glass().clickable(onClick = onClick, role = Role.Button), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), description, Modifier.size(32.dp, 34.dp), tint = Color.Unspecified)
    }
}

/** The seek preview: a 16:9 frame, and its time in a pill under it. */
private val PreviewWidth = 160.dp
private val PreviewHeight = 90.dp

/** The kit's light type: Helvetica Neue there, the system sans here; figures line up as they tick. */
internal val TimeStyle = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Light, color = Color.White, fontFeatureSettings = "tnum")

/**
 * The kit's "Progress bar & Info": over a gradient to near-black, the title and the overline under it on the left,
 * "position / duration" on the right, then the 2 dp bar.
 */
@Composable
@OptIn(UnstableApi::class)
private fun InfoAndProgress(
    state: TheaterState,
    previewPlayer: Player?,
    onSeek: (Long) -> Unit,
    onPreview: (Long) -> Unit,
    onScrubbing: (Boolean) -> Unit,
    edge: Dp,
    modifier: Modifier,
) {
    var scrub by remember { mutableStateOf<Float?>(null) }
    val shown = scrub?.toLong() ?: state.positionMs
    val duration = state.durationMs.coerceAtLeast(1)
    Column(
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xFF0D0D0D).copy(alpha = 0.9f))))
            // Above the system's bottom swipe strip too: a drag along the bar there would switch apps.
            .windowInsetsPadding(
                WindowInsets.safeDrawing.union(WindowInsets.mandatorySystemGestures).only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
            )
            .padding(start = edge, end = edge, top = 48.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(state.media?.title.orEmpty(), color = Color.White, fontSize = 20.sp, lineHeight = 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val overline = state.media?.overline.orEmpty()
                if (overline.isNotBlank()) {
                    Text(overline, color = Color(0xFFBABABA), fontSize = 14.sp, fontWeight = FontWeight.Light, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text("${clock(shown)} / ${clock(state.durationMs)}", style = TimeStyle, modifier = Modifier.padding(start = 24.dp))
        }
        Box(Modifier.fillMaxWidth().padding(top = 4.dp).height(BarTouch)) {
            SeekBar(
                value = shown.toFloat(),
                max = duration.toFloat(),
                enabled = state.status == TheaterStatus.READY,
                scrubbing = scrub != null,
                onChange = {
                    if (scrub == null) onScrubbing(true)
                    scrub = it
                    onPreview(it.toLong())
                },
                onDone = {
                    scrub?.let { onSeek(it.toLong()) }
                    scrub = null
                    onScrubbing(false)
                },
            )
            val at = scrub
            if (at != null) SeekPreview(at, duration, previewPlayer)
        }
    }
}

/** The bar's touch height; the line itself is 2 dp, centred. */
private val BarTouch = 24.dp

/** Above the thumb: the frame there (white 1 dp edge, rounded 8) and its time in the kit's light pill. */
@Composable
@OptIn(UnstableApi::class)
private fun BoxScope.SeekPreview(at: Float, duration: Long, previewPlayer: Player?) {
    val density = LocalDensity.current
    var barWidth by remember { mutableIntStateOf(0) }
    Box(Modifier.matchParentSize().onSizeChanged { barWidth = it.width })
    val width = with(density) { PreviewWidth.roundToPx() }
    val thumbX = (at / duration * barWidth).roundToInt()
    val x = (thumbX - width / 2).coerceIn(0, (barWidth - width).coerceAtLeast(0))
    val lift = with(density) { (PreviewHeight + 30.dp + 6.dp + 8.dp).roundToPx() }
    Column(
        // Floats over the video: takes no room, so the bar under it doesn't move.
        Modifier.align(Alignment.TopStart).layout { measurable, constraints ->
            val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity))
            layout(0, 0) { placeable.place(x, -lift) }
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val shape = RoundedCornerShape(8.dp)
        Box(
            Modifier.size(PreviewWidth, PreviewHeight).shadow(16.dp, shape).clip(shape)
                .background(Color.Black).border(1.dp, Color.White, shape),
        ) {
            // A TextureView: it layers inside Compose over the main video's SurfaceView.
            if (previewPlayer != null) {
                ContentFrame(previewPlayer, Modifier.fillMaxSize(), surfaceType = SURFACE_TYPE_TEXTURE_VIEW)
            }
        }
        Box(
            Modifier.height(30.dp).background(Color(0xFFD9D9D9), shape).border(1.dp, Color.White, shape).padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) { Text(clock(at.toLong()), style = TimeStyle.copy(color = Color(0xFF151010), fontWeight = FontWeight.Normal)) }
    }
}

/**
 * The kit's thin bar: a 2 dp line, white over white at 40 %, with a 12 dp point while it's held. Tap or drag anywhere
 * on it; [onChange] follows the finger and [onDone] comes on release.
 */
@Composable
private fun SeekBar(value: Float, max: Float, enabled: Boolean, scrubbing: Boolean, onChange: (Float) -> Unit, onDone: () -> Unit) {
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val maxNow by rememberUpdatedState(max)
    val label = stringResource(R.string.theater_seek)
    Canvas(
        Modifier.fillMaxWidth().height(BarTouch)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(0f, max), 0f..max)
                if (enabled) setProgress { change(it); done(); true }
            }
            .then(
                if (!enabled) Modifier else Modifier
                    .pointerInput(Unit) {
                        fun at(px: Float) = (px / size.width).coerceIn(0f, 1f) * maxNow
                        detectTapGestures(onTap = { change(at(it.x)); done() })
                    }
                    .pointerInput(Unit) {
                        fun at(px: Float) = (px / size.width).coerceIn(0f, 1f) * maxNow
                        detectHorizontalDragGestures(
                            onDragStart = { change(at(it.x)) },
                            onDragEnd = { done() },
                            onDragCancel = { done() },
                        ) { pointer, _ -> change(at(pointer.position.x)) }
                    },
            ),
    ) {
        val y = size.height / 2
        val line = 2.dp.toPx()
        val x = (value / max).coerceIn(0f, 1f) * size.width
        drawLine(Color(0xFFD9D9D9).copy(alpha = 0.4f), Offset(0f, y), Offset(size.width, y), line, StrokeCap.Round)
        drawLine(Color.White, Offset(0f, y), Offset(x, y), line, StrokeCap.Round)
        if (scrubbing) drawCircle(Color.White, 6.dp.toPx(), Offset(x, y))
    }
}
