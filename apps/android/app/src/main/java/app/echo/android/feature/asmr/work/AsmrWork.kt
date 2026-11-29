package app.echo.android.feature.asmr.work

import app.echo.data.model.WorkFolder
import app.echo.data.model.Track
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.foundation.layout.height
import app.echo.designsystem.component.echo.CoverKeys
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import app.echo.android.feature.shared.AddToPlaylistSheet
import app.echo.android.feature.shared.LocalTrackActions
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.echo.android.R
import app.echo.android.navigation.Route
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.LoadContent
import app.echo.android.ui.echoViewModel
import app.echo.android.ui.formatDuration
import app.echo.android.ui.formatTotal
import app.echo.data.fake.FakeCatalog
import app.echo.data.model.Work
import app.echo.data.remote.AsmrRouting
import app.echo.data.repository.AsmrRepository
import app.echo.data.repository.Load
import app.echo.data.repository.PlayerController
import app.echo.data.repository.PlaylistRepository
import app.echo.designsystem.component.echo.CoverCard
import app.echo.designsystem.component.echo.LikeButton
import app.echo.designsystem.component.echo.MediaHeader
import app.echo.designsystem.component.echo.ShelfHeader
import app.echo.designsystem.component.m3e.ButtonStyle
import app.echo.designsystem.component.m3e.ChipRow
import app.echo.designsystem.component.m3e.ChipSpec
import app.echo.designsystem.component.m3e.ChipStyle
import app.echo.designsystem.component.m3e.ComponentSize
import app.echo.designsystem.component.m3e.CoverRow
import app.echo.designsystem.component.m3e.EchoButton
import app.echo.designsystem.component.m3e.EchoButtonGroup
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.component.m3e.EchoSmallAppBar
import app.echo.designsystem.component.m3e.IconButtonShape
import app.echo.designsystem.component.m3e.IconButtonStyle
import app.echo.designsystem.component.m3e.SegmentedList
import app.echo.designsystem.component.m3e.SegmentedListItem
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoPreviewTheme
import app.echo.designsystem.preview.EchoPreviewThemes
import app.echo.designsystem.preview.EchoScreenPreviews
import app.echo.designsystem.theme.EchoTheme
import app.echo.designsystem.tokens.EchoSpacing
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// ---- UiState / ViewModel ---------------------------------------------------------------------------------------

data class AsmrWorkUiState(
    val work: Load<Work> = Load.Loading,
    val similar: List<Work> = emptyList(),
    val liked: Boolean = false,
    val playingTrackId: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class AsmrWorkViewModel(
    private val id: String,
    asmr: AsmrRepository,
    private val playlists: PlaylistRepository,
    player: PlayerController,
    /** Gets a track ready to start at once (the file's index, where a site keeps it at the end). */
    private val warm: suspend (Track) -> Unit = {},
) : ViewModel() {
    private val reload = MutableStateFlow(0)

    val state: StateFlow<AsmrWorkUiState> = combine(
        reload.flatMapLatest { asmr.work(id) },
        asmr.similar(id).map { (it as? Load.Content)?.value.orEmpty() },
        playlists.isWorkLiked(id),
        player.state.map { it.current?.id },
    ) { work, similar, liked, playing -> AsmrWorkUiState(work, similar, liked, playing) }
        .stateIn(viewModelScope, SharingStarted.Lazily, AsmrWorkUiState())

    init {
        viewModelScope.launch {
            val work = state.first { it.work is Load.Content }.work as Load.Content
            // Only for someone who stays on the page.
            delay(WARM_AFTER_MS)
            work.value.tracks.firstOrNull()?.let { warm(it) }
        }
    }

    fun retry() { reload.value++ }

    fun toggleLike() = viewModelScope.launch {
        val s = state.value
        (s.work as? Load.Content)?.value?.let { playlists.setWorkLiked(it, !s.liked) }
    }
}

private const val WARM_AFTER_MS = 800L

// ---- Route -----------------------------------------------------------------------------------------------------

@Composable
fun AsmrWorkRoute(id: String, shell: ShellActions, contentPadding: PaddingValues) {
    val vm = echoViewModel(key = "work:$id") { AsmrWorkViewModel(id, it.asmr, it.playlists, it.player) { t -> withContext(Dispatchers.IO) { it.trackStreams.warm(t) } } }
    val state by vm.state.collectAsStateWithLifecycle()
    var addToPlaylist by rememberSaveable { mutableStateOf(false) }
    AsmrWorkScreen(
        state = state,
        contentPadding = contentPadding,
        onBack = shell::back,
        onSearch = { shell.open(Route.AsmrSearch) },
        onArtist = { shell.open(Route.Artist(it)) },
        onTag = { shell.open(Route.AsmrResults(it)) },
        onPlay = { index, shuffle ->
            (state.work as? Load.Content)?.value?.let { w ->
                val tracks = if (shuffle) w.tracks.shuffled() else w.tracks
                shell.play(tracks, index, w.title)
            }
        },
        onPlayFolder = { folder, index -> (state.work as? Load.Content)?.value?.let { shell.play(folder.tracks, index, it.title) } },
        onLike = vm::toggleLike,
        onAddToPlaylist = { addToPlaylist = true },
        onWork = { shell.open(Route.Work(it)) },
        onRetry = vm::retry,
    )
    if (addToPlaylist) {
        val tracks = (state.work as? Load.Content)?.value?.tracks.orEmpty()
        AddToPlaylistSheet(tracks, onDismiss = { addToPlaylist = false })
    }
}

// ---- Screen ----------------------------------------------------------------------------------------------------

/** Figma 1.5 Work (35:508). */
@Composable
fun AsmrWorkScreen(
    state: AsmrWorkUiState,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onArtist: (String) -> Unit,
    onTag: (String) -> Unit,
    onPlay: (index: Int, shuffle: Boolean) -> Unit,
    onLike: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onWork: (String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onPlayFolder: (WorkFolder, Int) -> Unit = { _, _ -> },
) {
    Column(modifier.fillMaxSize().testTag("screen:1.5")) {
        EchoSmallAppBar(title = "", onBack = onBack) {
            EchoIconButton(EchoIcons.Search, stringResource(R.string.nav_search), onSearch)
            (state.work as? Load.Content)?.value?.let { WorkMenu(it) }
        }
        LoadContent(state.work, onRetry, contentPadding = contentPadding) { work ->
            WorkContent(work, state, contentPadding, onArtist, onTag, onPlay, onLike, onAddToPlaylist, onWork, onPlayFolder)
        }
    }
}

@Composable
private fun WorkContent(
    work: Work,
    state: AsmrWorkUiState,
    contentPadding: PaddingValues,
    onArtist: (String) -> Unit,
    onTag: (String) -> Unit,
    onPlay: (Int, Boolean) -> Unit,
    onLike: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onWork: (String) -> Unit,
    onPlayFolder: (WorkFolder, Int) -> Unit,
) {
    var expandedText by rememberSaveable { mutableStateOf(false) }
    // The main folder is open; the others when tapped.
    var openFolders by rememberSaveable { mutableStateOf(listOf(0)) }
    val total = formatTotal(work.totalDurationMs)
    LazyColumn(contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + EchoSpacing.l)) {
        item {
            MediaHeader(
                title = work.title,
                artist = work.circle.ifEmpty { null },
                meta = listOf(listOfNotNull(work.code, trackCount(work.tracks.size), total.takeIf { work.totalDurationMs > 0 }).joinToString(" · ")),
                cover = work.coverUrl,
                onArtistClick = { onArtist(work.circleId ?: work.circle) },
                coverKey = CoverKeys.work(work.id),
            )
        }
        item {
            val chips = work.voiceActors.map { ChipSpec(it, EchoIcons.Person) } + work.tags.map { ChipSpec(it, EchoIcons.Tune) }
            ChipRow(
                chips = chips, style = ChipStyle.Assist,
                onClick = { i -> if (i < work.voiceActors.size) onArtist(work.voiceActorIds.getOrNull(i) ?: work.voiceActors[i]) else onTag(work.tags[i - work.voiceActors.size]) },
                modifier = Modifier.padding(vertical = EchoSpacing.m),
            )
        }
        item {
            EchoButtonGroup {
                EchoButton(stringResource(R.string.work_play), { onPlay(0, false) }, size = ComponentSize.M, icon = EchoIcons.PlayArrowFilled, enabled = work.tracks.isNotEmpty())
                EchoButton(stringResource(R.string.work_shuffle), { onPlay(0, true) }, style = ButtonStyle.Tonal, size = ComponentSize.M, icon = EchoIcons.Shuffle, enabled = work.tracks.isNotEmpty())
                Spacer(Modifier.weight(1f))
                LikeButton(liked = state.liked, onToggle = onLike)
                EchoIconButton(EchoIcons.PlaylistAdd, stringResource(R.string.work_add_to_playlist), onAddToPlaylist, size = ComponentSize.M)
            }
        }
        work.description?.let { text ->
            item {
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (expandedText) Int.MAX_VALUE else DESCRIPTION_LINES,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.animateContentSize().clickable { expandedText = !expandedText }
                        .padding(horizontal = EchoSpacing.screenMargin, vertical = EchoSpacing.m),
                )
            }
        }
        item { ShelfHeader(stringResource(R.string.work_tracks)) }
        val folders = work.folders.ifEmpty { listOf(WorkFolder("", work.tracks)) }
        folders.forEachIndexed { f, folder ->
            item(key = "folder-$f") {
                val open = f in openFolders
                FolderList(
                    // asmr.one's main folder has no name when the files are at the top.
                    title = folder.title.takeIf { it.isNotEmpty() && folders.size > 1 } ?: stringResource(R.string.work_main_audio),
                    folder = folder,
                    open = open,
                    playingTrackId = state.playingTrackId,
                    onToggle = { openFolders = if (open) openFolders - f else openFolders + f },
                    // Play and Shuffle above play the main folder; so does a track of it.
                    onTrack = { i -> if (f == 0) onPlay(i, false) else onPlayFolder(folder, i) },
                )
                Spacer(Modifier.height(EchoSpacing.s))
            }
        }
        if (state.similar.isNotEmpty()) {
            // The arrow opens results for the work's first tag (its circle when it has none).
            item { ShelfHeader(stringResource(R.string.work_more_like_this), onClick = { onTag(work.tags.firstOrNull() ?: work.circle) }) }
            item { CoverRow(state.similar.size) { i -> state.similar[i].let { CoverCard(it.title, it.circle, it.coverUrl, { onWork(it.id) }, sharedKey = CoverKeys.work(it.id)) } } }
        }
    }
}

/** A folder and, when open, its tracks. */
@Composable
private fun FolderList(
    title: String,
    folder: WorkFolder,
    open: Boolean,
    playingTrackId: String?,
    onToggle: () -> Unit,
    onTrack: (Int) -> Unit,
) {
    val total = folder.tracks.sumOf { it.durationMs }
    val trackActions = LocalTrackActions.current
    SegmentedList {
        item {
            SegmentedListItem(
                headline = title,
                supporting = listOfNotNull(trackCount(folder.tracks.size), formatTotal(total).takeIf { total > 0 }).joinToString(" · "),
                onClick = onToggle,
                leading = { Icon(painterResource(EchoIcons.FolderFilled), null) },
                trailing = {
                    Icon(
                        painterResource(EchoIcons.ExpandMore), stringResource(R.string.work_expand),
                        Modifier.rotate(if (open) 180f else 0f),
                    )
                },
            )
        }
        if (open) {
            folder.tracks.forEachIndexed { i, t ->
                val playing = t.id == playingTrackId
                item {
                    SegmentedListItem(
                        headline = t.title,
                        // hentaiasmr.moe gives no lengths per track.
                        supporting = when {
                            t.durationMs <= 0 -> if (playing) stringResource(R.string.work_playing_now) else null
                            playing -> stringResource(R.string.work_playing, formatDuration(t.durationMs))
                            else -> formatDuration(t.durationMs)
                        },
                        selected = if (playing) true else null,
                        onClick = { onTrack(i) },
                        leading = { Icon(painterResource(if (playing) EchoIcons.QueueMusic else EchoIcons.MusicNote), null) },
                        trailing = {
                            EchoIconButton(EchoIcons.MoreVert, stringResource(app.echo.designsystem.R.string.echo_cd_more), { trackActions(t, emptyList()) })
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun trackCount(n: Int) = pluralStringResource(R.plurals.results_tracks_count, n, n)

private const val DESCRIPTION_LINES = 3

/** The work's ⋮: Share and Open on its site. */
@Composable
private fun WorkMenu(work: Work) {
    var open by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val url = AsmrRouting.workUrl(work)
    Box {
        EchoIconButton(EchoIcons.MoreVert, stringResource(app.echo.designsystem.R.string.echo_cd_more), { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_share)) },
                leadingIcon = { Icon(painterResource(EchoIcons.Share), null) },
                onClick = {
                    open = false
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${work.title}\n$url"), null))
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_open_site, AsmrRouting.siteOf(work.id))) },
                leadingIcon = { Icon(painterResource(EchoIcons.OpenInNew), null) },
                onClick = { open = false; uri.openUri(url) },
            )
        }
    }
}

@EchoScreenPreviews
@Composable
private fun AsmrWorkScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        val work = FakeCatalog.works.first()
        AsmrWorkScreen(
            AsmrWorkUiState(Load.Content(work), FakeCatalog.works.drop(1), liked = true, playingTrackId = work.tracks[1].id),
            PaddingValues(), {}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {},
        )
    }
}
