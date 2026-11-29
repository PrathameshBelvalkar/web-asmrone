package app.echo.android.feature.asmr.player

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import app.echo.android.feature.shared.AddToPlaylistSheet
import app.echo.android.feature.shared.TrackExtra
import app.echo.android.feature.shared.LocalTrackActions
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.os.Build
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.compositeOver
import app.echo.designsystem.theme.LocalEchoTheme
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import app.echo.android.R
import app.echo.android.ui.formatDuration
import app.echo.data.repository.PlaySource
import app.echo.data.repository.PlayerState
import app.echo.android.ui.LoadingState
import app.echo.designsystem.component.echo.EmptyState
import app.echo.designsystem.component.echo.CoverImage
import app.echo.designsystem.component.echo.FullPlayer
import app.echo.designsystem.component.echo.FullPlayerLabels
import app.echo.designsystem.component.echo.LyricLine
import app.echo.designsystem.component.echo.MiniPlayer
import app.echo.designsystem.component.echo.NowPlayingUi
import app.echo.designsystem.component.echo.PlaybackActions
import app.echo.designsystem.component.echo.PlaybackUi
import app.echo.designsystem.component.echo.PlayerControls
import app.echo.designsystem.component.echo.PlayerPage
import app.echo.designsystem.component.echo.SyncedLyrics
import app.echo.designsystem.component.echo.TrackRow
import app.echo.designsystem.component.m3e.ChipRow
import app.echo.designsystem.component.m3e.ChipSpec
import app.echo.designsystem.component.m3e.ChipStyle
import app.echo.designsystem.component.m3e.ConnectedButtonGroup
import app.echo.designsystem.component.m3e.ConnectedOption
import app.echo.designsystem.component.m3e.EchoFloatingToolbar
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.component.m3e.EchoSheet
import app.echo.designsystem.component.m3e.EchoSmallAppBar
import app.echo.designsystem.component.m3e.SegmentPosition
import app.echo.designsystem.component.m3e.SegmentedList
import app.echo.designsystem.component.m3e.SegmentedListItem
import app.echo.designsystem.component.m3e.ToolbarAction
import app.echo.designsystem.component.m3e.ToolbarStyle
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.theme.PlayerTheme
import app.echo.designsystem.theme.rememberCoverSeed
import app.echo.designsystem.tokens.EchoElevation
import app.echo.designsystem.tokens.EchoSpacing
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** What the player pages can ask the shell for. */
class PlayerNav(
    val collapse: () -> Unit,
    val openPage: (PlayerPage) -> Unit,
    val openMore: () -> Unit,
    val openSleep: () -> Unit,
    val goToWork: (String) -> Unit,
    val goToArtist: (app.echo.data.model.Track) -> Unit,
)

/**
 * The expanded player sheet: 1.8 Full player, 1.9 Up Next, 1.10 Lyrics. In the cover's colours when Dynamic player
 * colour is on and the track has a cover; otherwise the app colours. Over a gradient from primaryContainer.
 */
@Composable
fun PlayerPages(state: PlayerUiState, page: PlayerPage, vm: PlayerViewModel, nav: PlayerNav) {
    // Colours from the current cover; no cover (or still loading) keeps the app colours.
    PlayerTheme(seed = rememberCoverSeed(state.player.current?.coverUrl)) {
        Box(Modifier.fillMaxSize()) {
            val cover = state.player.current?.coverUrl
            // S.8 Blurred cover background; blur needs Android 12.
            val blurred = cover != null && LocalEchoTheme.current.config.blurredPlayerBackground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            if (blurred) CoverImage(cover, null, Modifier.fillMaxSize().blur(BackgroundBlur), shape = null)
            val surface = MaterialTheme.colorScheme.surface
            val tint = MaterialTheme.colorScheme.primaryContainer
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        // Enough of the surface over the cover for text to read on any image.
                        if (blurred) listOf(tint.copy(alpha = 0.72f).compositeOver(surface.copy(alpha = 0.8f)), surface.copy(alpha = 0.94f))
                        else listOf(tint.copy(alpha = 0.55f), surface),
                    ),
                ),
            )
            when (page) {
                PlayerPage.NowPlaying -> NowPlaying(state, vm, nav)
                PlayerPage.UpNext -> UpNext(state, vm, nav)
                PlayerPage.Lyrics -> Lyrics(state, vm, nav)
            }
        }
    }
}

internal fun PlayerState.actions(c: app.echo.data.repository.PlayerController) = PlaybackActions(
    onPlayPause = c::playPause, onPrevious = c::previous, onNext = c::next,
    onSeek = c::seekToFraction, onShuffle = c::toggleShuffle, onRepeat = c::toggleRepeat,
)

internal fun PlayerState.playback() = PlaybackUi(
    isPlaying = isPlaying, progress = progress, elapsed = formatDuration(positionMs),
    remaining = if (durationMs > 0) "−" + formatDuration((durationMs - positionMs).coerceAtLeast(0)) else "", shuffle = shuffle, repeat = repeat, loading = isLoading,
)

@Composable
private fun PlaySource.label(): String = stringResource(
    when (this) {
        PlaySource.WORK -> R.string.player_from_work
        PlaySource.PLAYLIST -> R.string.player_from_playlist
        PlaySource.ARTIST -> R.string.player_from_artist
        PlaySource.SEARCH -> R.string.player_from_search
        PlaySource.TRENDING -> R.string.player_from_trending
        PlaySource.LIKED -> R.string.player_from_liked
    },
)

/** 1.8 Full player (35:947). */
@Composable
private fun NowPlaying(state: PlayerUiState, vm: PlayerViewModel, nav: PlayerNav) {
    val p = state.player
    val current = p.current
    FullPlayer(
        state = NowPlayingUi(
            title = current?.title.orEmpty(),
            artists = current?.artist.orEmpty(),
            meta = stringResource(R.string.player_track_of, p.index + 1, p.queue.size),
            playingFrom = p.playSource.label(),
            source = p.playingFrom,
            cover = current?.coverUrl,
            liked = state.liked,
            nextTitle = p.next?.title,
            nextCover = p.next?.coverUrl,
            hasNext = p.next != null,
            hasPrevious = p.previous != null,
            sleeping = p.sleepAt != null || p.sleepAtEndOfTrack,
            speedChanged = p.speed != 1f,
            error = stringResource(R.string.player_failed).takeIf { p.failed },
            speed = formatSpeed(p.speed),
            playback = p.playback(),
        ),
        actions = p.actions(vm.controller),
        onSkip = vm::skip,
        onSwipe = { forward -> if (forward) vm.controller.next() else vm.controller.previousTrack() },
        skipSeconds = state.skipSeconds,
        onCollapse = nav.collapse,
        onMore = nav.openMore,
        onLike = { vm.toggleLike() },
        onPage = nav.openPage,
        onSleep = nav.openSleep,
        onSpeed = { vm.controller.setSpeed(PlaybackSpeeds[(PlaybackSpeeds.indexOf(p.speed) + 1) % PlaybackSpeeds.size]) },
        labels = FullPlayerLabels(
            next = stringResource(R.string.player_next), upNext = stringResource(R.string.player_up_next),
            lyrics = stringResource(R.string.player_lyrics), sleep = stringResource(R.string.player_sleep),
            endOfQueue = stringResource(R.string.player_end_of_queue),
        ),
        modifier = Modifier.testTag("screen:1.8"),
    )
}

/** 1.0×, 1.25×, 1.5× (Figma "1.0×"). */
fun formatSpeed(speed: Float): String {
    val t = "%.2f".format(java.util.Locale.ROOT, speed).trimEnd('0')
    return (if (t.endsWith('.')) t + "0" else t) + "×"
}

/** Up next · Lyrics switch shared by 1.9 and 1.10. */
@Composable
private fun PageSwitch(selected: PlayerPage, onPage: (PlayerPage) -> Unit) {
    ConnectedButtonGroup(
        options = listOf(ConnectedOption(stringResource(R.string.player_up_next)), ConnectedOption(stringResource(R.string.player_lyrics))),
        selected = if (selected == PlayerPage.UpNext) 0 else 1,
        onSelect = { onPage(if (it == 0) PlayerPage.UpNext else PlayerPage.Lyrics) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.screenMargin, vertical = EchoSpacing.s),
    )
}

/** 1.9 Up Next (35:1036): mini player on top, the queue (drag to reorder, swipe to remove), Shuffle · Repeat · Clear. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpNext(state: PlayerUiState, vm: PlayerViewModel, nav: PlayerNav) {
    val p = state.player
    val c = vm.controller
    var queue by remember(p.queue) { mutableStateOf(p.queue) }
    val listState = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        if (from.index in queue.indices && to.index in queue.indices) {
            queue = queue.toMutableList().apply { add(to.index, removeAt(from.index)) }
            c.move(from.index, to.index)
        }
    }
    // A row keeps its key while it is dragged; a track can be in the queue twice.
    val keys = remember(queue) {
        val seen = mutableMapOf<String, Int>()
        queue.map { t -> "${t.id}-${seen.merge(t.id, 1, Int::plus)}" }
    }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).testTag("screen:1.9")) {
        MiniPlayer(
            title = p.current?.title.orEmpty(), artist = p.current?.artist.orEmpty(), cover = p.current?.coverUrl,
            isPlaying = p.isPlaying, progress = { vm.state.value.player.progress },
            onPlayPause = c::playPause, onNext = c::next, onClick = { nav.openPage(PlayerPage.NowPlaying) },
            modifier = Modifier.padding(top = EchoSpacing.xs),
            loading = p.isLoading,
            error = stringResource(R.string.player_failed).takeIf { p.failed },
        )
        PageSwitch(PlayerPage.UpNext, nav.openPage)
        Text(
            stringResource(R.string.player_playing_from_label, p.playingFrom).uppercase(),
            style = MaterialTheme.typography.labelMediumEmphasized,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = EchoSpacing.screenMargin, end = EchoSpacing.screenMargin, top = EchoSpacing.m, bottom = EchoSpacing.s),
        )
        val trackActions = LocalTrackActions.current
        val removeLabel = stringResource(R.string.track_remove_from_queue)
        Box(Modifier.weight(1f)) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(bottom = ToolbarSpace),
                verticalArrangement = Arrangement.spacedBy(EchoSpacing.segmentedGap),
            ) {
                itemsIndexed(queue, key = { i, _ -> keys[i] }) { i, t ->
                    ReorderableItem(reorder, key = keys[i]) { _ ->
                        val dismiss = rememberSwipeToDismissBoxState()
                        SwipeToDismissBox(
                            state = dismiss,
                            backgroundContent = {},
                            enableDismissFromStartToEnd = false,
                            onDismiss = { if (it == SwipeToDismissBoxValue.EndToStart) c.remove(i) },
                            modifier = Modifier.padding(horizontal = EchoSpacing.screenMargin),
                        ) {
                            TrackRow(
                                title = t.title, artist = t.artist, duration = formatDuration(t.durationMs), cover = t.coverUrl,
                                playing = i == p.index, onClick = { c.skipTo(i) },
                                onMore = { trackActions(t, listOf(TrackExtra(removeLabel, EchoIcons.Remove) { c.remove(i) })) },
                                position = SegmentPosition(i, queue.size),
                                modifier = Modifier.longPressDraggableHandle(),
                                trailing = {
                                    EchoIconButton(
                                        EchoIcons.MoreVert, stringResource(app.echo.designsystem.R.string.echo_cd_more),
                                        { trackActions(t, listOf(TrackExtra(removeLabel, EchoIcons.Remove) { c.remove(i) })) },
                                    )
                                    Icon(
                                        painterResource(EchoIcons.DragHandle), stringResource(app.echo.designsystem.R.string.echo_cd_reorder),
                                        Modifier.draggableHandle().padding(EchoSpacing.s),
                                    )
                                },
                            )
                        }
                    }
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(EchoSpacing.l)) {
                EchoFloatingToolbar {
                    ToolbarAction(stringResource(R.string.work_shuffle), EchoIcons.Shuffle, c::toggleShuffle, selected = p.shuffle)
                    ToolbarAction(stringResource(R.string.player_repeat), EchoIcons.Repeat, c::toggleRepeat, selected = p.repeat)
                    ToolbarAction(stringResource(R.string.player_clear), EchoIcons.Delete, c::clearUpNext)
                }
            }
        }
    }
}

private val ToolbarSpace = androidx.compose.ui.unit.Dp(112f)

private val BackgroundBlur = androidx.compose.ui.unit.Dp(64f)

/** 1.10 Text size steps through these. */
private val LyricScales = listOf(1f, 1.2f, 1.4f)

/** 1.10 Lyrics (35:1467): synced lines over compact controls; Both · EN · JP picks which lines show. */
@Composable
private fun Lyrics(state: PlayerUiState, vm: PlayerViewModel, nav: PlayerNav) {
    val p = state.player
    var languages by remember { mutableStateOf(0) }
    var textSize by rememberSaveable { mutableIntStateOf(0) }
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).testTag("screen:1.10")) {
        EchoSmallAppBar(
            title = p.current?.title.orEmpty(),
            subtitle = listOf(p.current?.artist.orEmpty(), stringResource(R.string.player_track_of, p.index + 1, p.queue.size)).filter { it.isNotEmpty() }.joinToString(" · "),
            onBack = { nav.openPage(PlayerPage.NowPlaying) },
            navigationIcon = EchoIcons.ExpandMore,
            style = app.echo.designsystem.component.m3e.SmallAppBarStyle.Transparent,
        )
        PageSwitch(PlayerPage.Lyrics, nav.openPage)
        // The sites' own subtitles come in one language.
        val bilingual = state.lyrics.any { it.original != null }
        Box(Modifier.weight(1f)) {
            if (state.lyricsLoading) {
                LoadingState()
            } else if (state.lyrics.isEmpty()) {
                EmptyState(
                    EchoIcons.Chat, stringResource(R.string.lyrics_none), stringResource(R.string.lyrics_none_body),
                    Modifier.align(Alignment.Center),
                )
            } else {
                SyncedLyrics(
                    lines = state.lyrics.map { LyricLine(formatDuration(it.timeMs), it.text, it.original) },
                    current = state.lyricIndex,
                    onLineClick = { i -> vm.controller.seekTo(state.lyrics[i].timeMs) },
                    showTranslation = !bilingual || languages != 2,
                    showOriginal = bilingual && languages != 1,
                    contentPadding = PaddingValues(
                        start = EchoSpacing.sectionPadding, end = EchoSpacing.sectionPadding, top = EchoSpacing.xl, bottom = ToolbarSpace,
                    ),
                    textScale = LyricScales[textSize],
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (state.lyrics.isNotEmpty()) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = EchoSpacing.l)) {
                EchoFloatingToolbar(style = ToolbarStyle.Vibrant) {
                    if (bilingual) ConnectedButtonGroup(
                        options = listOf(R.string.lyrics_both, R.string.lyrics_en, R.string.lyrics_jp).map { ConnectedOption(stringResource(it)) },
                        selected = languages, onSelect = { languages = it }, equalWidth = false,
                    )
                    EchoIconButton(EchoIcons.FormatSize, stringResource(R.string.lyrics_text_size), { textSize = (textSize + 1) % LyricScales.size })
                    EchoIconButton(EchoIcons.Share, stringResource(R.string.lyrics_share), {
                        // The line being sung, with the track.
                        val line = state.lyrics.getOrNull(state.lyricIndex)?.text
                        val text = listOfNotNull(line?.let { "“$it”" }, listOfNotNull(p.current?.title, p.current?.artist?.ifEmpty { null }).joinToString(" · ")).joinToString("\n")
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                    })
                }
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.m, vertical = EchoSpacing.s),
            shape = MaterialTheme.shapes.extraLarge,
            shadowElevation = EchoElevation.level3,
        ) {
            PlayerControls(p.playback(), p.actions(vm.controller), large = false, modifier = Modifier.padding(vertical = EchoSpacing.m))
        }
    }
}

/** 1.11 Player › More sheet (35:1199). */
@Composable
fun PlayerMoreSheet(state: PlayerUiState, vm: PlayerViewModel, nav: PlayerNav, onDismiss: () -> Unit) {
    val p = state.player
    val track = p.current ?: return onDismiss()
    var pickPlaylist by remember { mutableStateOf(false) }
    val seed = rememberCoverSeed(track.coverUrl)
    PlayerTheme(seed = seed) {
        // One sheet at a time.
        if (pickPlaylist) AddToPlaylistSheet(listOf(track), onDismiss) else MoreSheetContent(state, vm, nav, onDismiss, track) { pickPlaylist = true }
    }
}

@Composable
private fun MoreSheetContent(
    state: PlayerUiState,
    vm: PlayerViewModel,
    nav: PlayerNav,
    onDismiss: () -> Unit,
    track: app.echo.data.model.Track,
    onAddToPlaylist: () -> Unit,
) {
    val p = state.player
    var info by remember { mutableStateOf(false) }
    if (info) {
        AlertDialog(
            onDismissRequest = { info = false },
            title = { Text(track.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(EchoSpacing.xs)) {
                    Text("${stringResource(R.string.track_info_artist)}: ${track.artist}")
                    Text("${stringResource(R.string.track_info_duration)}: ${formatDuration(track.durationMs)}")
                    Text("${stringResource(R.string.track_info_source)}: ${track.sourceId}")
                }
            },
            confirmButton = { TextButton(onClick = { info = false }) { Text(stringResource(android.R.string.ok)) } },
        )
    }
    EchoSheet(onDismiss = onDismiss, modifier = Modifier.testTag("overlay:1.11")) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.xl, vertical = EchoSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(EchoSpacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverImage(track.coverUrl, null, Modifier.size(androidx.compose.ui.unit.Dp(48f)), shape = MaterialTheme.shapes.medium)
            Column {
                Text(track.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(track.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        SheetLabel(stringResource(R.string.player_speed))
        ConnectedButtonGroup(
            options = PlaybackSpeeds.map { ConnectedOption(formatSpeed(it)) },
            selected = PlaybackSpeeds.indexOf(p.speed).coerceAtLeast(0),
            onSelect = { vm.controller.setSpeed(PlaybackSpeeds[it]) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.xl, vertical = EchoSpacing.s),
        )
        SheetLabel(stringResource(R.string.player_sleep_timer))
        val sleep = p.sleepChoice()
        ChipRow(
            chips = SleepLabels.map { ChipSpec(stringResource(it)) },
            onClick = { vm.setSleep(SleepChoice.entries[it]) },
            selected = setOf(sleep.ordinal),
            modifier = Modifier.padding(vertical = EchoSpacing.xs),
        )
        SegmentedList(Modifier.padding(top = EchoSpacing.s, bottom = EchoSpacing.xxl)) {
            item { SegmentedListItem(stringResource(R.string.player_track_info), onClick = { info = true }, leading = { Icon(painterResource(EchoIcons.Info), null) }) }
            item {
                SegmentedListItem(stringResource(R.string.player_go_to_work), onClick = { onDismiss(); nav.goToWork(track.workId) },
                    leading = { Icon(painterResource(EchoIcons.LibraryMusic), null) })
            }
            if (track.artist.isNotEmpty()) item {
                SegmentedListItem(stringResource(R.string.player_go_to_artist), onClick = { onDismiss(); nav.goToArtist(track) },
                    leading = { Icon(painterResource(EchoIcons.Person), null) })
            }
            item {
                SegmentedListItem(stringResource(R.string.work_add_to_playlist), onClick = onAddToPlaylist,
                    leading = { Icon(painterResource(EchoIcons.PlaylistAdd), null) })
            }
        }
    }
}

/** The sleep timer running now. */
private fun PlayerState.sleepChoice(): SleepChoice = when {
    sleepAtEndOfTrack -> SleepChoice.END_OF_TRACK
    sleepAt == null -> SleepChoice.OFF
    else -> SleepChoice.entries.firstOrNull { it.minutes == sleepMinutes } ?: SleepChoice.MIN_30
}

private val SleepLabels = listOf(R.string.sleep_off, R.string.sleep_15, R.string.sleep_30, R.string.sleep_60, R.string.sleep_end)

/** Sleep on the player's toolbar: what it does, and the choices (also in 1.11 More). */
@Composable
fun PlayerSleepSheet(state: PlayerUiState, vm: PlayerViewModel, onDismiss: () -> Unit) {
    val p = state.player
    val track = p.current ?: return onDismiss()
    val chosen = p.sleepChoice()
    PlayerTheme(seed = rememberCoverSeed(track.coverUrl)) {
        EchoSheet(onDismiss = onDismiss, title = stringResource(R.string.player_sleep_timer), modifier = Modifier.testTag("overlay:sleep")) {
            val left = p.sleepAt?.let { ((it - System.currentTimeMillis()).coerceAtLeast(0) + MINUTE_MS - 1) / MINUTE_MS }
            Text(
                if (left != null) stringResource(R.string.sleep_left, left.toInt()) else stringResource(R.string.sleep_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = EchoSpacing.xl, end = EchoSpacing.xl, bottom = EchoSpacing.m),
            )
            SegmentedList(Modifier.padding(bottom = EchoSpacing.xxl)) {
                SleepChoice.entries.forEach { choice ->
                    item {
                        SegmentedListItem(
                            stringResource(SleepLabels[choice.ordinal]),
                            onClick = { vm.setSleep(choice); onDismiss() },
                            selected = choice == chosen,
                            leading = { Icon(painterResource(if (choice == chosen) EchoIcons.Check else EchoIcons.Timer), null) },
                        )
                    }
                }
            }
        }
    }
}

private const val MINUTE_MS = 60_000L

@Composable
private fun SheetLabel(text: String) = Text(
    text.uppercase(),
    style = MaterialTheme.typography.labelMediumEmphasized,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(start = EchoSpacing.xl, top = EchoSpacing.m, bottom = EchoSpacing.xs),
)
