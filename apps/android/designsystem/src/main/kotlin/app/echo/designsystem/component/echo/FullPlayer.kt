package app.echo.designsystem.component.echo

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Surface
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.util.lerp
import app.echo.designsystem.theme.ReducedMotionScheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import app.echo.designsystem.theme.EchoShapes
import kotlinx.coroutines.delay
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.echo.designsystem.R
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.component.m3e.IconButtonStyle
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoScreenPreviews
import app.echo.designsystem.theme.EchoTheme
import app.echo.designsystem.tokens.EchoElevation
import app.echo.designsystem.tokens.EchoSizes
import app.echo.designsystem.tokens.EchoSpacing

/** What the full player shows. */
data class NowPlayingUi(
    val title: String,
    val artists: String,
    val meta: String,
    val playingFrom: String,
    val source: String,
    /** The current track's cover: the only image shown. */
    val cover: Any?,
    val liked: Boolean,
    val nextTitle: String?,
    val speed: String,
    val playback: PlaybackUi,
    val nextCover: Any? = null,
    val previousCover: Any? = null,
    /** Where the track is in the queue, and the ones a swipe on the cover goes to (null: none that way). */
    val index: Int = 0,
    val nextIndex: Int? = null,
    val previousIndex: Int? = null,
    /** A sleep timer is running. */
    val sleeping: Boolean = false,
    /** A speed other than normal. */
    val speedChanged: Boolean = false,
    /** Why the track can't be played; shown instead of [meta]. */
    val error: String? = null,
)

/** Player pages selectable from the floating toolbar (1.8 / 1.9 / 1.10). */
enum class PlayerPage { NowPlaying, UpNext, Lyrics }

/**
 * The body of 1.8 Full player: centered small app bar (collapse, "PLAYING FROM …", more), the cover (swipe it for the
 * previous / next track), title / artists / meta + like, [PlayerControls], and one bar with the next track and
 * Up next · Lyrics · Sleep · speed. The cover takes the room the rest leaves, so a title on two lines makes it a
 * little smaller instead of pushing anything off the screen. On a screen wider than tall it goes to the left. Used as
 * `fullPlayer` of [PlayerSheet].
 */
@Composable
fun FullPlayer(
    state: NowPlayingUi,
    actions: PlaybackActions,
    onCollapse: () -> Unit,
    onMore: () -> Unit,
    onLike: () -> Unit,
    onPage: (PlayerPage) -> Unit,
    onSleep: () -> Unit,
    onSpeed: () -> Unit,
    modifier: Modifier = Modifier,
    labels: FullPlayerLabels = FullPlayerLabels(),
    /** Double-tap on the cover's right (true) or left half. */
    onSkip: (forward: Boolean) -> Unit = {},
    skipSeconds: Int = 10,
    /** A swipe on the cover: the next track (true) or the one before. */
    onSwipe: (forward: Boolean) -> Unit = { forward -> if (forward) actions.onNext() else actions.onPrevious() },
) {
    Column(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            EchoIconButton(EchoIcons.ExpandMore, stringResource(R.string.echo_cd_close), onCollapse)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    state.playingFrom.uppercase(), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(state.source, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
            EchoIconButton(EchoIcons.MoreVert, stringResource(R.string.echo_cd_more), onMore)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (maxWidth > maxHeight) {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    PlayerCover(state, onSwipe, onSkip, skipSeconds, Modifier.weight(1f).fillMaxHeight().clipToBounds().padding(start = EchoSpacing.sectionPadding))
                    Column(Modifier.weight(1.2f).verticalScroll(rememberScrollState())) {
                        PlayerDetails(state, onLike)
                        PlayerControls(state.playback, actions, Modifier.padding(top = EchoSpacing.s))
                        PlayerBar(state, onPage, onSleep, onSpeed, labels)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    PlayerCover(
                        state, onSwipe, onSkip, skipSeconds,
                        Modifier.weight(1f).fillMaxWidth().clipToBounds().padding(horizontal = EchoSpacing.sectionPadding, vertical = EchoSpacing.s),
                    )
                    PlayerDetails(state, onLike, Modifier.padding(top = EchoSpacing.s))
                    PlayerControls(state.playback, actions, Modifier.padding(top = EchoSpacing.s))
                    PlayerBar(state, onPage, onSleep, onSpeed, labels)
                }
            }
        }
    }
}

/**
 * The largest square that fits, up to [MaxCover]; swipe left for the next track, right for the previous: their covers
 * come along beside it. Changing the track any other way slides too. A double-tap on its left or right half skips back
 * or forward, and says by how much.
 */
@Composable
private fun PlayerCover(state: NowPlayingUi, onSwipe: (Boolean) -> Unit, onSkip: (Boolean) -> Unit, skipSeconds: Int, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    // One track on repeat is its own neighbour: nowhere to go.
    val nextIndex = state.nextIndex.takeIf { it != state.index }
    val previousIndex = state.previousIndex.takeIf { it != state.index }
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val still = MaterialTheme.motionScheme === ReducedMotionScheme
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth, maxHeight, MaxCover)
        // From one cover to the next; those beside it are just out of sight.
        val step = with(LocalDensity.current) { (maxWidth + EchoSpacing.sectionPadding).toPx() }
        val flingPx = with(LocalDensity.current) { FLING.toPx() }
        // The skip shown for a moment after a double-tap; the count restarts it.
        var skipped by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }
        LaunchedEffect(skipped) {
            if (skipped != null) {
                delay(SKIP_HINT_MS)
                skipped = null
            }
        }
        val skip by rememberUpdatedState(onSkip)
        val swipe by rememberUpdatedState(onSwipe)
        val strip = rememberCoverStrip(state, if (still) 0f else step)
        val shown by rememberUpdatedState(strip)
        val hasNext by rememberUpdatedState(nextIndex != null)
        val hasPrevious by rememberUpdatedState(previousIndex != null)
        LaunchedEffect(strip) { if (strip.shift != 0f) strip.animate(scope, 0f, spec, strip.velocity) }
        // Gestures are on the box, which stays put: on the moving image a drag would cancel part of itself.
        Box(
            Modifier
                .size(side)
                .testTag("player:cover")
                .draggable(
                    state = rememberDraggableState { delta ->
                        // Nothing that way: it gives a little and comes back.
                        val open = if (shown.shift + delta < 0) hasNext else hasPrevious
                        shown.drag(if (open) delta else delta * CLOSED_PART)
                    },
                    orientation = Orientation.Horizontal,
                    // Catches a cover on its way.
                    startDragImmediately = strip.moving,
                    onDragStopped = { velocity ->
                        val strip = shown
                        val dragged = strip.endDrag()
                        if (!strip.leaving) {
                            // By this drag, not by where the strip is: it may have been caught on its way in.
                            val forward = dragged < 0
                            val flung = abs(velocity) > flingPx
                            // A flick decides by its direction (back the other way: stay); otherwise how far it was taken.
                            val go = if (flung) (velocity < 0) == forward else abs(dragged) > step * SWIPE_PART
                            if (go && dragged != 0f && (if (forward) hasNext else hasPrevious)) {
                                strip.leaving = true
                                strip.animate(scope, if (forward) -step else step, spec, velocity)
                                swipe(forward)
                                // The new track's strip goes on from here; if it never comes, back to this one.
                                scope.launch {
                                    delay(NO_TRACK_MS)
                                    if (shown === strip) {
                                        strip.leaving = false
                                        strip.animate(scope, 0f, spec, 0f)
                                    }
                                }
                            } else {
                                strip.animate(scope, 0f, spec, velocity)
                            }
                        }
                    },
                )
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { at ->
                            val forward = at.x > size.width / 2
                            skip(forward)
                            skipped = forward to (skipped?.second ?: 0) + 1
                        },
                    )
                },
        ) {
            val covers = buildList {
                previousIndex?.let { add(StripCover(it, -1, state.previousCover)) }
                add(StripCover(state.index, 0, state.cover))
                // Two tracks on repeat: the same one on both sides.
                nextIndex?.let { add(StripCover(if (it == previousIndex) NEXT_AGAIN else it, 1, state.nextCover)) }
            }
            for (cover in covers) {
                // By track, so a cover keeps its image as it moves to the middle.
                key(cover.key) {
                    CoverImage(
                        cover.image, null,
                        Modifier.fillMaxSize().graphicsLayer {
                            val x = cover.place * step + strip.shift
                            val away = (abs(x) / step).coerceIn(0f, 1f)
                            translationX = x
                            scaleX = lerp(1f, BESIDE_SCALE, away)
                            scaleY = scaleX
                        },
                        shape = MaterialTheme.shapes.extraLarge,
                    )
                }
            }
        }
        // Kept while it fades out.
        var last by remember { mutableStateOf(true) }
        skipped?.let { last = it.first }
        AnimatedVisibility(
            skipped != null, Modifier.align(if (last) Alignment.CenterEnd else Alignment.CenterStart).padding(EchoSpacing.l),
            enter = fadeIn(fade), exit = fadeOut(fade),
        ) {
            Surface(shape = EchoShapes.Full, color = MaterialTheme.colorScheme.inverseSurface) {
                Text(
                    (if (last) "+" else "−") + "$skipSeconds s", style = MaterialTheme.typography.titleMediumEmphasized,
                    modifier = Modifier.padding(horizontal = EchoSpacing.l, vertical = EchoSpacing.s),
                )
            }
        }
    }
}

private const val SKIP_HINT_MS = 700L

private val MaxCover = 480.dp

/** How much of the cover's width a swipe needs; a quick flick needs less. */
private const val SWIPE_PART = 0.25f
private val FLING = 300.dp

/** A cover beside the middle one is a little smaller. */
private const val BESIDE_SCALE = 0.9f

/** How long a swipe waits for its track (a restored queue loads first). */
private const val NO_TRACK_MS = 3_000L
private const val NEXT_AGAIN = -1

/** A cover in the strip: [place] −1 before, 0 the current one, 1 after. */
private class StripCover(val key: Int, val place: Int, val image: Any?)

/** Where the strip of covers is, for one track: [shift] 0 has its cover in the middle. */
@Stable
private class CoverStrip(start: Float, var velocity: Float) {
    var shift by mutableFloatStateOf(start)
        private set
    var moving by mutableStateOf(false)
        private set

    private var dragged = 0f

    /** Its track is being left for another. */
    var leaving = false
    private var job: Job? = null

    fun drag(delta: Float) {
        if (leaving) return
        job?.cancel()
        moving = false
        velocity = 0f
        dragged += delta
        shift += delta
    }

    /** How far the drag went. */
    fun endDrag(): Float = dragged.also { dragged = 0f }

    fun animate(scope: CoroutineScope, to: Float, spec: FiniteAnimationSpec<Float>, from: Float) {
        job?.cancel()
        job = scope.launch {
            moving = true
            try {
                animate(shift, to, from, spec) { value, v ->
                    shift = value
                    velocity = v
                }
            } finally {
                if (job === coroutineContext[Job]) moving = false
            }
        }
    }
}

/** A new strip for a new track. When it is the one beside, it takes over where the last strip is, so nothing jumps. */
@Composable
private fun rememberCoverStrip(state: NowPlayingUi, step: Float): CoverStrip {
    val last = remember { arrayOfNulls<CoverStrip>(1) }
    val latest = remember { arrayOfNulls<NowPlayingUi>(1) }
    val strip = remember(state.index) {
        val old = last[0]
        val was = latest[0]
        val start = when {
            old == null || was == null || step == 0f -> 0f
            state.index == was.nextIndex && (state.index != was.previousIndex || old.shift <= 0f) -> old.shift + step
            state.index == was.previousIndex -> old.shift - step
            else -> 0f
            // Caught on its way in and sent on: never further than one cover, or neither would show.
        }.coerceIn(-step, step)
        CoverStrip(start, if (start == 0f) 0f else old?.velocity ?: 0f)
    }
    SideEffect {
        last[0] = strip
        latest[0] = state
    }
    return strip
}

/** How much of a drag shows when there is no track that way. */
private const val CLOSED_PART = 0.25f

@Composable
private fun PlayerDetails(state: NowPlayingUi, onLike: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = EchoSpacing.sectionPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(EchoSpacing.xxs)) {
            Text(state.title, style = MaterialTheme.typography.headlineSmallEmphasized, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (state.artists.isNotEmpty()) {
                Text(
                    state.artists, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                state.error ?: state.meta,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (state.error != null) 2 else 1, overflow = TextOverflow.Ellipsis,
            )
        }
        LikeButton(liked = state.liked, onToggle = onLike)
    }
}

/** The next track (tap it for the queue) and the player's pages and tools, in one pill level with the app's bottom row. */
@Composable
private fun PlayerBar(state: NowPlayingUi, onPage: (PlayerPage) -> Unit, onSleep: () -> Unit, onSpeed: () -> Unit, labels: FullPlayerLabels) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth()
            .padding(start = EchoSpacing.bottomRowMargin, end = EchoSpacing.bottomRowMargin, top = EchoSpacing.l, bottom = EchoSpacing.s)
            .height(EchoSizes.navigationBarHeight),
        shape = EchoShapes.Full,
        color = colors.surfaceContainer,
        contentColor = colors.onSurface,
        shadowElevation = EchoElevation.level2,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Row(Modifier.padding(end = EchoSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).fillMaxHeight().clickable { onPage(PlayerPage.UpNext) }.padding(start = 6.dp, end = EchoSpacing.s),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s),
            ) {
                // Also after the last track, so the bar stays as it is.
                if (state.nextTitle != null) {
                    CoverImage(state.nextCover, null, Modifier.size(EchoSizes.miniPlayerCover), shape = EchoShapes.Full)
                } else {
                    Box(Modifier.size(EchoSizes.miniPlayerCover), contentAlignment = Alignment.Center) { Icon(painterResource(EchoIcons.QueueMusic), null) }
                }
                Column {
                    // Two lines of large text don't fit the bar.
                    if (LocalDensity.current.fontScale <= ONE_LINE_FONT_SCALE) {
                        Text(labels.next, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1)
                    }
                    Text(
                        state.nextTitle ?: labels.endOfQueue, style = MaterialTheme.typography.titleSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            VerticalDivider(Modifier.height(EchoSpacing.xxl))
            EchoIconButton(EchoIcons.QueueMusic, labels.upNext, { onPage(PlayerPage.UpNext) })
            EchoIconButton(EchoIcons.Chat, labels.lyrics, { onPage(PlayerPage.Lyrics) })
            EchoIconButton(EchoIcons.Timer, labels.sleep, onSleep, style = if (state.sleeping) IconButtonStyle.Tonal else IconButtonStyle.Standard)
            EchoIconButton(
                EchoIcons.Speed, "${labels.speed} ${state.speed}", onSpeed,
                style = if (state.speedChanged) IconButtonStyle.Tonal else IconButtonStyle.Standard,
                // A tap goes to the next speed: it has to show which one.
                iconContent = if (state.speedChanged) {
                    { _ -> Text(state.speed, style = MaterialTheme.typography.labelMediumEmphasized, maxLines = 1, softWrap = false, modifier = Modifier.semantics { contentDescription = "${labels.speed} ${state.speed}" }) }
                } else null,
            )
        }
    }
}

/** Visible labels of the full player; the app passes its string resources. */
data class FullPlayerLabels(
    val next: String = "Next",
    val upNext: String = "Up next",
    val lyrics: String = "Lyrics",
    val sleep: String = "Sleep",
    val speed: String = "Speed",
    val endOfQueue: String = "End of queue",
)

internal val PreviewNowPlaying = NowPlayingUi(
    title = "Ear cleaning (left → right)",
    artists = "Circle Aoi · Aoi Mizuno",
    meta = "Track 2 of 12 · Binaural",
    playingFrom = "Playing from work",
    source = "Whispered bedtime story",
    cover = null,
    liked = true,
    nextTitle = "03 · Rain and heartbeat",
    speed = "1.0×",
    playback = PreviewPlayback.copy(isPlaying = false),
)

@EchoScreenPreviews
@Composable
private fun FullPlayerPreview() = EchoTheme(darkTheme = false) {
    androidx.compose.material3.Surface {
        FullPlayer(PreviewNowPlaying, NoPlaybackActions, {}, {}, {}, {}, {}, {})
    }
}

@EchoScreenPreviews
@Composable
private fun FullPlayerLongTitlePreview() = EchoTheme(darkTheme = false) {
    androidx.compose.material3.Surface {
        FullPlayer(
            PreviewNowPlaying.copy(
                title = "03. Ear cleaning and whispered talk on a rainy night, from the left ear to the right and back again",
                artists = "A circle with a rather long name · Aoi Mizuno · Hana Seto · Kosuzu Momoka",
                nextTitle = "04. A very long next title that would not fit on one line of the tile either",
                speed = "1.25×",
                speedChanged = true,
                sleeping = true,
                playback = PreviewPlayback.copy(isPlaying = true, loading = true),
            ),
            NoPlaybackActions, {}, {}, {}, {}, {}, {},
        )
    }
}
