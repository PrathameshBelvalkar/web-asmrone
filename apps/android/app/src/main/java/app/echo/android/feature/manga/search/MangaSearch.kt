package app.echo.android.feature.manga.search

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import app.echo.android.feature.asmr.search.Label
import app.echo.data.model.Section
import app.echo.data.repository.LibraryRepository
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.component.m3e.SegmentedList
import app.echo.designsystem.component.m3e.SegmentedListItem
import kotlinx.coroutines.flow.first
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
    val recent: List<String> = emptyList(),
)

@OptIn(FlowPreview::class)
class MangaSearchViewModel(private val manga: MangaRepository, private val library: LibraryRepository) : ViewModel() {
    private val query = MutableStateFlow("")
    private val language = MutableStateFlow(MangaLanguage.ALL)
    /** What the results are for: the query once typing pauses. */
    private var asked = "" to MangaLanguage.ALL
    private val loader = PagedLoader(viewModelScope, Gallery::id) { page -> manga.search(asked.first, asked.second.code, page) }

    val state: StateFlow<MangaSearchUiState> = combine(query, language, loader.state, library.recentSearches(Section.MANGA)) { q, l, results, recent ->
        MangaSearchUiState(q, l, if (q.isBlank()) null else results, recent)
    }.stateIn(viewModelScope, SharingStarted.Lazily, MangaSearchUiState())

    init {
        viewModelScope.launch {
            combine(query.debounce(TYPING_MS), language) { q, l -> q.trim() to l }.distinctUntilChanged().collect { wanted ->
                // Enter was faster.
                if (wanted != asked) ask(wanted)
            }
        }
    }

    fun setQuery(text: String) { query.value = text }

    /** Enter, or a recent search: asks now, and keeps the search if it finds anything. */
    fun submit(text: String) {
        val wanted = text.trim() to language.value
        if (wanted.first.isEmpty()) return
        query.value = text
        if (wanted != asked) ask(wanted)
        viewModelScope.launch {
            loader.state.first { asked != wanted || it.items !is Load.Loading }
            if (asked == wanted && loader.state.value.list.isNotEmpty()) library.addSearch(Section.MANGA, wanted.first)
        }
    }

    /** A result was opened: its search is worth keeping. */
    fun opened() {
        if (asked.first.isNotEmpty()) viewModelScope.launch { library.addSearch(Section.MANGA, asked.first) }
    }
    fun removeRecent(q: String) = viewModelScope.launch { library.removeSearch(Section.MANGA, q) }

    private fun ask(wanted: Pair<String, MangaLanguage>) {
        asked = wanted
        if (wanted.first.isEmpty()) loader.clear() else loader.restart()
    }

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
    val vm = echoViewModel { c ->
        // Opened from Ask Nekohub's "See all": its words are searched right away.
        MangaSearchViewModel(c.manga, c.library).also { vm -> c.pendingSearch.remove(Section.MANGA)?.let(vm::submit) }
    }
    val state by vm.state.collectAsStateWithLifecycle()
    MangaSearchScreen(
        state = state,
        contentPadding = contentPadding,
        onBack = { shell.returnTo(SectionNav.root(source.section, Tab.HOME)) },
        onQuery = vm::setQuery,
        onLanguage = vm::setLanguage,
        onRetry = vm::retry,
        onGallery = { vm.opened(); shell.open(Route.Gallery(it)) },
        onSubmit = vm::submit,
        onRemoveRecent = vm::removeRecent,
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
    onSubmit: (String) -> Unit = {},
    onRemoveRecent: (String) -> Unit = {},
    autoFocus: Boolean = true,
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // Not when coming back to results.
    if (autoFocus) LaunchedEffect(Unit) { if (state.query.isEmpty()) runCatching { focus.requestFocus() } }
    Box(modifier.fillMaxSize().testTag("screen:2.2")) {
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
            EchoSearchField(
                query = state.query,
                onQueryChange = onQuery,
                onSearch = { keyboard?.hide(); onSubmit(it) },
                onBack = onBack,
                focusRequester = focus,
            )
            ChipRow(
                chips = MangaLanguage.entries.map { ChipSpec(stringResource(it.label)) },
                onClick = { onLanguage(MangaLanguage.entries[it]) },
                selected = setOf(state.language.ordinal),
                modifier = Modifier.padding(bottom = EchoSpacing.s),
            )
            val results = state.results
            when {
                results == null && state.recent.isNotEmpty() -> LazyColumn(
                    contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + EchoSpacing.l),
                ) {
                    item { Label(stringResource(R.string.search_recent)) }
                    item {
                        SegmentedList {
                            state.recent.forEach { q ->
                                item {
                                    SegmentedListItem(
                                        headline = q,
                                        onClick = { keyboard?.hide(); onSubmit(q) },
                                        leading = { Icon(painterResource(EchoIcons.History), null) },
                                        trailing = { EchoIconButton(EchoIcons.Close, stringResource(R.string.search_remove, q), { onRemoveRecent(q) }) },
                                    )
                                }
                            }
                        }
                    }
                }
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
            contentPadding = PaddingValues(), onBack = {}, onQuery = {}, onLanguage = {}, onRetry = {}, onGallery = {}, autoFocus = false,
        )
    }
}
