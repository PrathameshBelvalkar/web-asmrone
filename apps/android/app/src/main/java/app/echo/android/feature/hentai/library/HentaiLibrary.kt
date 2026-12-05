package app.echo.android.feature.hentai.library


import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.echo.android.R
import app.echo.android.feature.jav.clock
import app.echo.android.navigation.Route
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.echoViewModel
import app.echo.data.model.ContinueItem
import app.echo.data.model.HentaiTitle
import app.echo.data.model.Section
import app.echo.data.repository.LibraryRepository
import app.echo.designsystem.component.echo.CoverImage
import app.echo.designsystem.component.echo.EmptyState
import app.echo.designsystem.component.echo.ProfileAvatar
import app.echo.designsystem.component.m3e.ConnectedButtonGroup
import app.echo.designsystem.component.m3e.ConnectedOption
import app.echo.designsystem.component.m3e.EchoFlexibleAppBar
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoPreviewTheme
import app.echo.designsystem.preview.EchoPreviewThemes
import app.echo.designsystem.preview.EchoScreenPreviews
import app.echo.designsystem.theme.EchoTheme
import app.echo.designsystem.tokens.EchoSpacing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** H.9 tabs: episodes left part-way, liked titles, finished episodes. */
enum class HentaiLibraryTab { CONTINUE, LIKED, WATCHED }

/** H.9: what's being watched and what's finished (`history_watch`, kind HENTAI), and the liked titles (`liked_title`). */
data class HentaiLibraryUiState(
    val tab: HentaiLibraryTab = HentaiLibraryTab.CONTINUE,
    val continuing: List<ContinueItem> = emptyList(),
    val watched: List<ContinueItem> = emptyList(),
    val liked: List<HentaiTitle> = emptyList(),
    val loaded: Boolean = false,
)

class HentaiLibraryViewModel(private val library: LibraryRepository) : ViewModel() {
    private val tab = MutableStateFlow(HentaiLibraryTab.CONTINUE)

    val state: StateFlow<HentaiLibraryUiState> = combine(library.history(Section.HENTAI), library.likedTitles, tab) { items, liked, t ->
        HentaiLibraryUiState(t, items.filterNot { it.finished }, items.filter { it.finished }, liked, loaded = true)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HentaiLibraryUiState())

    fun setTab(value: HentaiLibraryTab) { tab.value = value }
    fun remove(id: String) = viewModelScope.launch { library.removeHistory(Section.HENTAI, id) }
    fun unlike(title: HentaiTitle) = viewModelScope.launch { library.setTitleLiked(title, false) }
}

@Composable
fun HentaiLibraryRoute(shell: ShellActions, contentPadding: PaddingValues) {
    val vm = echoViewModel { HentaiLibraryViewModel(it.library) }
    val state by vm.state.collectAsStateWithLifecycle()
    HentaiLibraryScreen(
        state = state,
        profileInitial = shell.profileInitial,
        contentPadding = contentPadding,
        onBack = shell::back,
        onProfile = shell::openProfile,
        onTab = vm::setTab,
        onOpen = { shell.open(Route.HentaiTitle(it)) },
        onResume = { id, episode -> shell.open(Route.HentaiTheater(id, episode)) },
        onRemove = vm::remove,
        onUnlike = vm::unlike,
    )
}

/**
 * Figma H.9 Hentai library (28:6000): Continue · Liked · Watched. Episodes are 16:9 picture cards with their progress;
 * liked titles are covers with a heart to unlike.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HentaiLibraryScreen(
    state: HentaiLibraryUiState,
    profileInitial: String,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onProfile: () -> Unit,
    onTab: (HentaiLibraryTab) -> Unit,
    onOpen: (String) -> Unit,
    onResume: (id: String, episode: Int) -> Unit,
    onRemove: (String) -> Unit,
    onUnlike: (HentaiTitle) -> Unit,
) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Column(Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection).testTag("screen:H.9")) {
        EchoFlexibleAppBar(
            title = stringResource(R.string.hentai_library_title),
            subtitle = stringResource(R.string.hentai_library_subtitle),
            onBack = onBack,
            scrollBehavior = scroll,
            actions = { ProfileAvatar(profileInitial, onProfile) },
        )
        ConnectedButtonGroup(
            options = listOf(
                ConnectedOption(stringResource(R.string.hentai_library_continue)),
                ConnectedOption(stringResource(R.string.hentai_library_liked)),
                ConnectedOption(stringResource(R.string.hentai_library_watched)),
            ),
            selected = state.tab.ordinal,
            onSelect = { onTab(HentaiLibraryTab.entries[it]) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.screenMargin, vertical = EchoSpacing.s),
        )
        val bottom = contentPadding.calculateBottomPadding() + EchoSpacing.l
        val empty = when (state.tab) {
            HentaiLibraryTab.CONTINUE -> state.continuing.isEmpty()
            HentaiLibraryTab.LIKED -> state.liked.isEmpty()
            HentaiLibraryTab.WATCHED -> state.watched.isEmpty()
        }
        if (state.loaded && empty) {
            val (icon, body) = when (state.tab) {
                HentaiLibraryTab.CONTINUE -> EchoIcons.PlayArrowFilled to R.string.hentai_library_empty
                HentaiLibraryTab.LIKED -> EchoIcons.Favorite to R.string.hentai_liked_empty
                HentaiLibraryTab.WATCHED -> EchoIcons.Check to R.string.hentai_watched_empty
            }
            EmptyState(icon, stringResource(R.string.state_empty_title), stringResource(body), Modifier.padding(top = EchoSpacing.xxl))
            return@Column
        }
        when (state.tab) {
            HentaiLibraryTab.LIKED -> LazyVerticalGrid(
                columns = GridCells.Adaptive(LIKED_MIN),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = EchoSpacing.screenMargin, end = EchoSpacing.screenMargin, top = EchoSpacing.s, bottom = bottom),
                horizontalArrangement = Arrangement.spacedBy(EchoSpacing.m),
                verticalArrangement = Arrangement.spacedBy(EchoSpacing.l),
            ) {
                items(state.liked, key = { it.id }) { t -> LikedCard(t, { onOpen(t.id) }, { onUnlike(t) }) }
            }
            else -> {
                val finished = state.tab == HentaiLibraryTab.WATCHED
                val list = if (finished) state.watched else state.continuing
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(EPISODE_MIN),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = EchoSpacing.screenMargin, end = EchoSpacing.screenMargin, top = EchoSpacing.s, bottom = bottom),
                    horizontalArrangement = Arrangement.spacedBy(EchoSpacing.m),
                    verticalArrangement = Arrangement.spacedBy(EchoSpacing.l),
                ) {
                    items(list, key = { it.id + ":" + it.episode }) { entry -> EpisodeCard(entry, finished, onOpen, onResume, onRemove) }
                }
            }
        }
    }
}

private val LIKED_MIN = 104.dp
private val EPISODE_MIN = 160.dp

/** An episode: its picture with a play button and the progress along the bottom, then the title and what's left. */
@Composable
private fun EpisodeCard(
    entry: ContinueItem,
    finished: Boolean,
    onOpen: (String) -> Unit,
    onResume: (String, Int) -> Unit,
    onRemove: (String) -> Unit,
) {
    var menu by rememberSaveable(entry.id) { mutableStateOf(false) }
    val episode = entry.episode ?: 1
    Column(
        // No clip here: the rounded corner would cut into the last line of text.
        Modifier.clickable { if (finished) onOpen(entry.id) else onResume(entry.id, episode) },
        verticalArrangement = Arrangement.spacedBy(EchoSpacing.xs),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            CoverImage(entry.coverUrl, null, Modifier.fillMaxSize(), shape = null)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)))))
            Box(
                Modifier.align(Alignment.Center).size(40.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(if (finished) EchoIcons.Check else EchoIcons.PlayArrowFilled), null, Modifier.size(22.dp), tint = Color.White)
            }
            Text(
                stringResource(R.string.hentai_episode_overline, episode),
                style = MaterialTheme.typography.labelSmallEmphasized,
                color = Color.White,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = EchoSpacing.s, bottom = 10.dp),
            )
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.25f)))
            Box(
                Modifier.align(Alignment.BottomStart).fillMaxWidth(if (finished) 1f else entry.progress).height(4.dp)
                    .background(MaterialTheme.colorScheme.primary),
            )
            Box(Modifier.align(Alignment.TopEnd)) {
                Box(
                    Modifier.padding(6.dp).size(28.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).clickable { menu = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(EchoIcons.MoreVert), stringResource(app.echo.designsystem.R.string.echo_cd_more), Modifier.size(18.dp), tint = Color.White)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.hentai_watch)) },
                        onClick = { menu = false; onResume(entry.id, episode) },
                        leadingIcon = { Icon(painterResource(EchoIcons.PlayArrowFilled), null) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.hentai_open_title)) },
                        onClick = { menu = false; onOpen(entry.id) },
                        leadingIcon = { Icon(painterResource(EchoIcons.Info), null) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.jav_remove)) },
                        onClick = { menu = false; onRemove(entry.id) },
                        leadingIcon = { Icon(painterResource(EchoIcons.DeleteFilled), null) },
                    )
                }
            }
        }
        Text(entry.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val studio = entry.subtitle.orEmpty()
        Text(
            if (finished) stringResource(R.string.hentai_watched_meta, studio)
            else stringResource(R.string.hentai_left_meta, clock((entry.durationMs - entry.positionMs).coerceAtLeast(0)), studio),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A liked title: its cover with a heart (tap to unlike), the name and "Studio · 2025". */
@Composable
private fun LikedCard(title: HentaiTitle, onOpen: () -> Unit, onUnlike: () -> Unit) {
    Column(Modifier.clickable(onClick = onOpen), verticalArrangement = Arrangement.spacedBy(EchoSpacing.xs)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            CoverImage(title.coverUrl ?: title.posterUrl, null, Modifier.fillMaxSize(), shape = null)
            Box(
                Modifier.align(Alignment.TopEnd).padding(6.dp).size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f))
                    .clickable(onClick = onUnlike),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(EchoIcons.FavoriteFilled), stringResource(R.string.hentai_unlike), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
        Text(title.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            "${title.studio} · ${title.year}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@EchoScreenPreviews
@Composable
private fun HentaiLibraryScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        val items = (1..5).map { i ->
            ContinueItem(
                Section.HENTAI, "h$i", "Title placeholder $i", positionMs = (10 + 3 * i) * 60_000L,
                durationMs = 23 * 60_000L + 14_000, subtitle = "Studio Name", updatedAt = 0, finished = false, episode = 1 + i % 3,
            )
        }
        HentaiLibraryScreen(
            state = HentaiLibraryUiState(continuing = items, loaded = true), profileInitial = "P", contentPadding = PaddingValues(),
            onBack = {}, onProfile = {}, onTab = {}, onOpen = {}, onResume = { _, _ -> }, onRemove = {}, onUnlike = {},
        )
    }
}
