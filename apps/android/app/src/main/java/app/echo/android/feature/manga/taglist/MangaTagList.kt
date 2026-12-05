package app.echo.android.feature.manga.taglist

import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import app.echo.android.ui.FullWidth
import app.echo.android.ui.LoadMoreAtEnd
import app.echo.android.ui.MoreIndicator
import app.echo.android.ui.PagedItems
import app.echo.android.ui.PagedLoader
import app.echo.android.feature.manga.MangaCard
import app.echo.data.model.MangaRange
import app.echo.data.repository.map
import kotlinx.coroutines.flow.map
import app.echo.android.feature.manga.tagUrl
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.echo.android.R
import app.echo.android.feature.manga.LoadFallback
import app.echo.android.feature.manga.formatCount
import app.echo.android.navigation.Route
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.echoViewModel
import app.echo.data.model.Gallery
import app.echo.data.repository.Load
import app.echo.data.repository.MangaRepository
import app.echo.designsystem.component.m3e.ConnectedButtonGroup
import app.echo.designsystem.component.m3e.ConnectedOption
import app.echo.designsystem.component.m3e.CoverGrid
import app.echo.designsystem.component.m3e.EchoFlexibleAppBar
import app.echo.designsystem.component.m3e.EchoIconButton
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

/** [title] and [count] are the tag, artist or name this list is for; [id] is "tag:big-breasts", "artist:orita" …. */
data class MangaTagListUiState(
    val title: String = "",
    val isArtist: Boolean = false,
    /** Null until the source says. */
    val count: Int? = null,
    val range: MangaRange = MangaRange.NEW,
    val galleries: PagedItems<Gallery> = PagedItems(),
    val id: String = "",
)

class MangaTagListViewModel(private val id: String, private val manga: MangaRepository) : ViewModel() {
    private val range = MutableStateFlow(MangaRange.NEW)
    private val tag = MutableStateFlow<Pair<String?, Int?>>(null to null)
    private val loader = PagedLoader(viewModelScope, Gallery::id) { page ->
        manga.byTag(id, range.value, page).map { load ->
            if (load is Load.Content) tag.value = (load.value.name ?: tag.value.first) to (load.value.count ?: tag.value.second)
            load.map { it.galleries }
        }
    }

    val state: StateFlow<MangaTagListUiState> = combine(tag, loader.state, range) { (name, count), galleries, r ->
        MangaTagListUiState(
            // Until the page names itself: the name in the address.
            title = name ?: android.net.Uri.decode(id.substringAfter(':')).replace('-', ' '),
            isArtist = id.startsWith("artist"),
            count = count,
            range = r,
            galleries = galleries,
            id = id,
        )
    }.stateIn(viewModelScope, SharingStarted.Lazily, MangaTagListUiState())

    init { loader.restart() }

    fun setRange(index: Int) {
        loader.clear()
        range.value = MangaRange.entries[index]
        loader.restart()
    }
    fun retry() = loader.restart()
    fun more() = loader.more()
    fun retryMore() = loader.retryMore()
}

@Composable
fun MangaTagListRoute(id: String, shell: ShellActions, contentPadding: PaddingValues) {
    val vm = echoViewModel(key = id) { MangaTagListViewModel(id, it.manga) }
    val state by vm.state.collectAsStateWithLifecycle()
    MangaTagListScreen(
        state = state,
        contentPadding = contentPadding,
        onBack = shell::back,
        onSearch = { shell.open(Route.MangaSearch) },
        onRange = vm::setRange,
        onRetry = vm::retry,
        onGallery = { shell.open(Route.Gallery(it)) },
        onMore = vm::more,
        onRetryMore = vm::retryMore,
    )
}

/** Figma 2.4 Tag list (28:1971): one tag, artist or name, as a 3-column grid of galleries. */
@Composable
fun MangaTagListScreen(
    state: MangaTagListUiState,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onRange: (Int) -> Unit,
    onRetry: () -> Unit,
    onGallery: (String) -> Unit,
    modifier: Modifier = Modifier,
    onMore: () -> Unit = {},
    onRetryMore: () -> Unit = {},
) {
    val subtitle = state.count?.let {
        stringResource(if (state.isArtist) R.string.manga_artist_subtitle else R.string.manga_tag_subtitle, formatCount(it))
    }
    Box(modifier.fillMaxSize().testTag("screen:2.4")) {
        Column(Modifier.fillMaxSize()) {
            EchoFlexibleAppBar(
                title = state.title,
                subtitle = subtitle,
                onBack = onBack,
            ) {
                EchoIconButton(EchoIcons.Search, stringResource(app.echo.designsystem.R.string.echo_cd_search), onSearch)
                val uri = LocalUriHandler.current
                EchoIconButton(EchoIcons.OpenInNew, stringResource(R.string.manga_open_cd), { uri.openUri(tagUrl(state.id)) })
            }
            ConnectedButtonGroup(
                options = listOf(
                    ConnectedOption(stringResource(R.string.manga_range_new)),
                    ConnectedOption(stringResource(R.string.manga_range_24h)),
                    ConnectedOption(stringResource(R.string.manga_range_7d)),
                    ConnectedOption(stringResource(R.string.manga_range_all)),
                ),
                selected = state.range.ordinal,
                onSelect = onRange,
                equalWidth = false,
                modifier = Modifier.padding(horizontal = EchoSpacing.screenMargin, vertical = EchoSpacing.s),
            )
            val galleries = state.galleries
            if (galleries.items is Load.Content) {
                val grid = rememberLazyGridState()
                LoadMoreAtEnd(grid, galleries.list.size, galleries.hasMore, onMore)
                CoverGrid(
                    columns = 3,
                    modifier = Modifier.weight(1f),
                    state = grid,
                    contentPadding = PaddingValues(
                        start = EchoSpacing.screenMargin,
                        end = EchoSpacing.screenMargin,
                        bottom = contentPadding.calculateBottomPadding() + EchoSpacing.l,
                    ),
                ) {
                    items(galleries.list, key = { it.id }) { gallery -> MangaCard(gallery, { onGallery(gallery.id) }) }
                    if (galleries.hasMore) item(span = FullWidth) { MoreIndicator(galleries.moreFailed, onRetryMore) }
                }
            } else {
                LoadFallback(galleries.items, onRetry)
            }
        }
    }
}

@EchoScreenPreviews
@Composable
private fun MangaTagListScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        MangaTagListScreen(
            state = MangaTagListUiState(
                title = "Atag name 1", count = 1100, range = MangaRange.ALL,
                galleries = PagedItems(Load.Content((1..6).map { Gallery("g$it", "Gallery title placeholder", "Artist Name", 20 + it * 3, "JP") })),
            ),
            contentPadding = PaddingValues(), onBack = {}, onSearch = {}, onRange = {}, onRetry = {}, onGallery = {},
        )
    }
}
