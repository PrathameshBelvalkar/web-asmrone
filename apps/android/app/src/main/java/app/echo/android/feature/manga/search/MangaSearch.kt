package app.echo.android.feature.manga.search

import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import app.echo.android.ui.FullWidth
import app.echo.android.ui.LoadMoreAtEnd
import app.echo.android.ui.MoreIndicator
import app.echo.android.ui.PagedItems
import app.echo.android.ui.PagedLoader
import app.echo.android.feature.manga.MangaCard
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.echo.android.R
import app.echo.android.feature.manga.LoadFallback
import app.echo.android.feature.manga.MangaLanguage
import app.echo.android.navigation.Route
import app.echo.android.navigation.SectionNav
import app.echo.android.navigation.Tab
import app.echo.data.model.Source
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.echoViewModel
import app.echo.data.model.Gallery
import app.echo.data.repository.Load
import app.echo.data.repository.MangaRepository
import app.echo.designsystem.component.echo.EmptyState
import app.echo.designsystem.component.m3e.ChipRow
import app.echo.designsystem.component.m3e.ChipSpec
import app.echo.designsystem.component.m3e.CoverGrid
import app.echo.designsystem.component.m3e.EchoSearchField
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

/** [results] is null until something is typed: the screen shows its prompt. */
data class MangaSearchUiState(
    val query: String = "",
    val language: MangaLanguage = MangaLanguage.ALL,
    val results: PagedItems<Gallery>? = null,
)

@OptIn(FlowPreview::class)
class MangaSearchViewModel(private val manga: MangaRepository) : ViewModel() {
    private val query = MutableStateFlow("")
    private val language = MutableStateFlow(MangaLanguage.ALL)
    /** What the results are for: the query once typing pauses. */
    private var asked = "" to MangaLanguage.ALL
    private val loader = PagedLoader(viewModelScope, Gallery::id) { page -> manga.search(asked.first, asked.second.code, page) }

    val state: StateFlow<MangaSearchUiState> = combine(query, language, loader.state) { q, l, results ->
        MangaSearchUiState(q, l, if (q.isBlank()) null else results)
    }.stateIn(viewModelScope, SharingStarted.Lazily, MangaSearchUiState())

    init {
        viewModelScope.launch {
            combine(query.debounce(TYPING_MS), language) { q, l -> q.trim() to l }.distinctUntilChanged().collect { wanted ->
                asked = wanted
                if (wanted.first.isEmpty()) loader.clear() else loader.restart()
            }
        }
    }

    fun setQuery(text: String) { query.value = text }
    fun setLanguage(language: MangaLanguage) { this.language.value = language }
    fun retry() = loader.restart()
    fun more() = loader.more()
    fun retryMore() = loader.retryMore()

    private companion object {
        /** The site answers one request a second: ask when typing pauses. */
        const val TYPING_MS = 500L
    }
}

@Composable
fun MangaSearchRoute(shell: ShellActions, source: Source, contentPadding: PaddingValues) {
    val vm = echoViewModel { MangaSearchViewModel(it.manga) }
    val state by vm.state.collectAsStateWithLifecycle()
    MangaSearchScreen(
        state = state,
        contentPadding = contentPadding,
        onBack = { shell.returnTo(SectionNav.root(source.section, Tab.HOME)) },
        onQuery = vm::setQuery,
        onLanguage = vm::setLanguage,
        onRetry = vm::retry,
        onGallery = { shell.open(Route.Gallery(it)) },
        onMore = vm::more,
        onRetryMore = vm::retryMore,
    )
}

/** Figma 2.2 Search (28:1728): query, language filter, and the results as a 3-column grid. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MangaSearchScreen(
    state: MangaSearchUiState,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onQuery: (String) -> Unit,
    onLanguage: (MangaLanguage) -> Unit,
    onRetry: () -> Unit,
    onGallery: (String) -> Unit,
    modifier: Modifier = Modifier,
    onMore: () -> Unit = {},
    onRetryMore: () -> Unit = {},
) {
    Box(modifier.fillMaxSize().testTag("screen:2.2")) {
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
            EchoSearchField(
                query = state.query,
                onQueryChange = onQuery,
                onSearch = {},
                onBack = onBack,
            )
            ChipRow(
                chips = MangaLanguage.entries.map { ChipSpec(stringResource(it.label)) },
                onClick = { onLanguage(MangaLanguage.entries[it]) },
                selected = setOf(state.language.ordinal),
                modifier = Modifier.padding(bottom = EchoSpacing.s),
            )
            val results = state.results
            when {
                results == null -> EmptyState(
                    EchoIcons.Search, stringResource(R.string.manga_search_prompt_title),
                    stringResource(R.string.manga_search_prompt_body), Modifier.padding(top = EchoSpacing.xxl),
                )
                results.items is Load.Content -> {
                    Text(
                        stringResource(R.string.manga_results, results.list.size.toString() + if (results.hasMore) "+" else ""),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = EchoSpacing.screenMargin + EchoSpacing.s, vertical = EchoSpacing.xs),
                    )
                    val grid = rememberLazyGridState()
                    LoadMoreAtEnd(grid, results.list.size, results.hasMore, onMore)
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
                        items(results.list, key = { it.id }) { gallery -> MangaCard(gallery, { onGallery(gallery.id) }) }
                        if (results.hasMore) item(span = FullWidth) { MoreIndicator(results.moreFailed, onRetryMore) }
                    }
                }
                results.items is Load.Empty -> EmptyState(
                    EchoIcons.Search, stringResource(R.string.results_no_matches_title),
                    stringResource(R.string.results_no_matches_body, "3hentai", state.query), Modifier.padding(top = EchoSpacing.xxl),
                )
                else -> Box(Modifier.fillMaxWidth()) { LoadFallback(results.items, onRetry) }
            }
        }
    }
}

@EchoScreenPreviews
@Composable
private fun MangaSearchScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        MangaSearchScreen(
            state = MangaSearchUiState(
                query = "orita",
                results = PagedItems(Load.Content((1..6).map { Gallery("g$it", "Gallery title placeholder", "Artist Name", 20 + it * 3, "JP") })),
            ),
            contentPadding = PaddingValues(), onBack = {}, onQuery = {}, onLanguage = {}, onRetry = {}, onGallery = {},
        )
    }
}
