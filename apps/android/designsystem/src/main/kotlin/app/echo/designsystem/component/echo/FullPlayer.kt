package app.echo.designsystem.component.echo

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import app.echo.designsystem.theme.EchoShapes
import kotlinx.coroutines.delay
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.echo.designsystem.R
import app.echo.designsystem.component.m3e.EchoFloatingToolbar
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.component.m3e.SegmentedListItem
import app.echo.designsystem.component.m3e.ToolbarAction
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoScreenPreviews
import app.echo.designsystem.theme.EchoTheme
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
    /** Whether a swipe on the cover has a track to go to. */
    val hasNext: Boolean = nextTitle != null,
    val hasPrevious: Boolean = true,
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
 * The body of 1.8 Full player: centered small app bar (collapse, "PLAYING FROM …", more), one cover (swipe it for the
 * previous / next track), title / artists / meta + like, [PlayerControls], the "Next" tile and the floating toolbar
 * (Up next · Lyrics · Sleep · speed). The cover takes the room the rest leaves, so a title on two lines makes it a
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
            val compact = maxHeight < CompactHeight
            if (maxWidth > maxHeight) {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    PlayerCover(state, onSwipe, onSkip, skipSeconds, Modifier.weight(1f).fillMaxHeight().padding(start = EchoSpacing.sectionPadding))
                    Column(Modifier.weight(1.2f).verticalScroll(rememberScrollState())) {
                        PlayerDetails(state, onLike)
                        PlayerControls(state.playback, actions, Modifier.padding(top = EchoSpacing.s))
                        PlayerToolbar(state, onPage, onSleep, onSpeed, labels)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    PlayerCover(
                        state, onSwipe, onSkip, skipSeconds,
                        Modifier.weight(1f).fillMaxWidth().padding(horizontal = EchoSpacing.sectionPadding, vertical = EchoSpacing.s),
                    )
                    PlayerDetails(state, onLike, Modifier.padding(top = EchoSpacing.s))
                    PlayerControls(state.playback, actions, Modifier.padding(top = EchoSpacing.s))
                    // Also after the last track, so the controls stay where they are.
                    if (!compact) {
                        SegmentedListItem(
                            headline = state.nextTitle ?: labels.endOfQueue,
                            overline = labels.next,
                            onClick = { onPage(PlayerPage.UpNext) },
                            modifier = Modifier.padding(horizontal = EchoSpacing.screenMargin),
                            leading = {
                                if (state.nextTitle != null) CoverImage(state.nextCover, null, Modifier.size(40.dp), shape = MaterialTheme.shapes.small)
                                else Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Icon(painterResource(EchoIcons.QueueMusic), null) }
                            },
                            headlineMaxLines = 1,
                        )
                    }
                    PlayerToolbar(state, onPage, onSleep, onSpeed, labels)
                }
            }
        }
    }
}

/** Below this, the Next tile gives its room to the cover. */
private val CompactHeight = 620.dp

/**
 * The largest square that fits, up to [MaxCover]; swipe left for the next track, right for the previous. A double-tap on
 * its left or right half skips back or forward, and says by how much.
 */
@Composable
private fun PlayerCover(state: NowPlayingUi, onSwipe: (Boolean) -> Unit, onSkip: (Boolean) -> Unit, skipSeconds: Int, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val shift = remember { Animatable(0f) }
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth, maxHeight, MaxCover)
        val widthPx = with(LocalDensity.current) { side.toPx() }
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
        val hasNext by rememberUpdatedState(state.hasNext)
        val hasPrevious by rememberUpdatedState(state.hasPrevious)
        // Gestures are on the box, which stays put: on the moving image a drag would cancel part of itself.
        Box(
            Modifier
                .size(side)
                .testTag("player:cover")
                .draggable(
                    state = rememberDraggableState { delta ->
                        // Nothing that way: it gives a little and comes back.
                        val open = if (shift.value + delta < 0) hasNext else hasPrevious
                        scope.launch { shift.snapTo(shift.value + if (open) delta else delta * CLOSED_PART) }
                    },
                    orientation = Orientation.Horizontal,
                    onDragStopped = { velocity ->
                        val forward = shift.value < 0
                        val far = abs(shift.value) > widthPx * SWIPE_PART || (abs(velocity) > flingPx && (velocity < 0) == forward)
                        if (far && shift.value != 0f && (if (forward) hasNext else hasPrevious)) {
                            // Off one side, and the other track comes in from the other.
                            val off = if (forward) -widthPx else widthPx
                            shift.animateTo(off, tween(SLIDE_MS))
                            swipe(forward)
                            shift.snapTo(-off)
                        }
                        shift.animateTo(0f, spec)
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
            Crossfade(
                state.cover,
                Modifier.fillMaxSize().graphicsLayer {
                    translationX = shift.value
                    alpha = 1f - (abs(shift.value) / widthPx).coerceIn(0f, 1f)
                },
                animationSpec = fade,
                label = "cover",
            ) { image -> CoverImage(image, null, Modifier.fillMaxSize(), shape = MaterialTheme.shapes.extraLarge) }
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
private const val SWIPE_PART = 0.2f
private val FLING = 400.dp
private const val SLIDE_MS = 140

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

@Composable
private fun PlayerToolbar(state: NowPlayingUi, onPage: (PlayerPage) -> Unit, onSleep: () -> Unit, onSpeed: () -> Unit, labels: FullPlayerLabels) {
    Box(Modifier.fillMaxWidth().padding(vertical = EchoSpacing.m), contentAlignment = Alignment.Center) {
        EchoFloatingToolbar {
            ToolbarAction(labels.upNext, EchoIcons.QueueMusic, { onPage(PlayerPage.UpNext) })
            ToolbarAction(labels.lyrics, EchoIcons.Chat, { onPage(PlayerPage.Lyrics) })
            ToolbarAction(labels.sleep, EchoIcons.Timer, onSleep, selected = state.sleeping)
            ToolbarAction(state.speed, EchoIcons.Speed, onSpeed, selected = state.speedChanged)
        }
    }
}

/** Visible labels of the full player; the app passes its string resources. */
data class FullPlayerLabels(
    val next: String = "Next",
    val upNext: String = "Up next",
    val lyrics: String = "Lyrics",
    val sleep: String = "Sleep",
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
                playback = PreviewPlayback.copy(isPlaying = true, loading = true),
            ),
            NoPlaybackActions, {}, {}, {}, {}, {}, {},
        )
    }
}
