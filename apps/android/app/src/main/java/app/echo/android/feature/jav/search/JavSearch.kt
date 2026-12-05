package app.echo.android.feature.jav.search

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import app.echo.android.feature.jav.loaded
import app.echo.android.feature.jav.movieThumbSize
import app.echo.android.feature.jav.hideUpcoming
import app.echo.android.feature.jav.withoutUpcoming
import app.echo.data.repository.SettingsRepository
import app.echo.android.ui.LoadMoreAtEnd
import app.echo.android.ui.MoreIndicator
import app.echo.android.ui.PagedItems
import app.echo.android.ui.PagedLoader
import app.echo.designsystem.component.m3e.SegmentPosition
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import app.echo.android.feature.shared.RecentSearches
import app.echo.data.repository.LibraryRepository
import androidx.compose.ui.platform.LocalSoftwareKeyboardController

import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.echo.android.R
import app.echo.android.feature.jav.movieCount
import app.echo.android.feature.jav.movies.Censorship
import app.echo.android.feature.manga.LoadFallback
import app.echo.android.navigation.Route
import app.echo.android.navigation.SectionNav
import app.echo.android.navigation.ShellActions
import app.echo.android.navigation.Tab
import app.echo.android.ui.echoViewModel
import app.echo.data.fake.FakeCatalog
import app.echo.data.model.Idol
import app.echo.data.model.Movie
import app.echo.data.model.Section
import app.echo.data.repository.JavRepository
import app.echo.data.repository.Load
import app.echo.data.repository.map
import app.echo.designsystem.component.echo.CoverImage
import app.echo.designsystem.component.echo.EmptyState
import app.echo.designsystem.component.m3e.ChipRow
import app.echo.designsystem.component.m3e.ChipSpec
import app.echo.designsystem.component.m3e.ConnectedButtonGroup
import app.echo.designsystem.component.m3e.ConnectedOption
import app.echo.designsystem.component.m3e.EchoSearchField
import app.echo.designsystem.component.m3e.SegmentedList
import app.echo.designsystem.component.m3e.SegmentedListItem
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoPreviewTheme
import app.echo.designsystem.preview.EchoPreviewThemes
import app.echo.designsystem.preview.EchoScreenPreviews
import app.echo.designsystem.theme.EchoShapes
import app.echo.designsystem.theme.EchoTheme
import app.echo.designsystem.tokens.EchoSpacing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Movies · Idols (3.11). */
enum class JavSearchMode { MOVIES, IDOLS }

/** [movies] and [idols] are null until something is typed: the screen shows its prompt. */
data class JavSearchUiState(
    val query: String = "",
    val mode: JavSearchMode = JavSearchMode.MOVIES,
    val censorship: Censorship = Censorship.CENSORED,
    val movies: PagedItems<Movie>? = null,
    val idols: PagedItems<Idol>? = null,
    val recent: List<String> = emptyList(),
)

@OptIn(FlowPreview::class)
class JavSearchViewModel(private val jav: JavRepository, settings: SettingsRepository, private val library: LibraryRepository) : ViewModel() {
    private val query = MutableStateFlow("")
    private val mode = MutableStateFlow(JavSearchMode.MOVIES)
    private val censorship = MutableStateFlow(Censorship.CENSORED)

    /** What the results are for: the query once typing pauses (the source limits requests), the mode and kind. */
    private var asked = Triple("", JavSearchMode.MOVIES, Censorship.CENSORED)
    private val movies = PagedLoader(viewModelScope, Movie::id) { page -> jav.search(asked.first, asked.third, page) }
    private val idols = PagedLoader(viewModelScope, Idol::id) { page -> jav.searchIdols(asked.first, page) }

    private val hide = settings.hideUpcoming().stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val state: StateFlow<JavSearchUiState> = combine(query, mode, censorship, movies.state, idols.state) { q, m, c, ms, ids ->
        when {
            q.isBlank() -> JavSearchUiState(q, m, c)
            m == JavSearchMode.MOVIES -> JavSearchUiState(q, m, c, movies = ms.withoutUpcoming(hide.value))
            else -> JavSearchUiState(q, m, c, idols = ids)
        }
    }.combine(library.recentSearches(Section.JAV)) { s, recent -> s.copy(recent = recent) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JavSearchUiState())

    init {
        viewModelScope.launch {
            combine(query.debounce(TYPING_MS).map { it.trim() }, mode, censorship) { q, m, c -> Triple(q, m, c) }
                .distinctUntilChanged()
                // Enter was faster.
                .collect { next -> if (next != asked) ask(next) }
        }
    }

    private fun ask(next: Triple<String, JavSearchMode, Censorship>) {
        asked = next
        movies.clear()
        idols.clear()
        if (next.first.isNotEmpty()) if (next.second == JavSearchMode.MOVIES) movies.restart() else idols.restart()
    }

    /** Enter, or a recent search: asks now, and keeps the search if it finds anything. */
    fun submit(text: String) {
        val wanted = Triple(text.trim(), mode.value, censorship.value)
        if (wanted.first.isEmpty()) return
        query.value = text
        if (wanted != asked) ask(wanted)
        val loader = if (wanted.second == JavSearchMode.MOVIES) movies else idols
        viewModelScope.launch {
            loader.state.first { asked != wanted || it.items !is Load.Loading }
            if (asked == wanted && loader.state.value.list.isNotEmpty()) library.addSearch(Section.JAV, wanted.first)
        }
    }

    /** A result was opened: its search is worth keeping. */
    fun opened() {
        if (asked.first.isNotEmpty()) viewModelScope.launch { library.addSearch(Section.JAV, asked.first) }
    }

    fun removeRecent(q: String) = viewModelScope.launch { library.removeSearch(Section.JAV, q) }

    fun setQuery(value: String) { query.value = value }
    fun setMode(value: JavSearchMode) { mode.value = value }
    fun setCensorship(value: Censorship) { censorship.value = value }
    fun retry() = if (asked.second == JavSearchMode.MOVIES) movies.restart() else idols.restart()
    fun more() = if (asked.second == JavSearchMode.MOVIES) movies.more() else idols.more()
    fun retryMore() = if (asked.second == JavSearchMode.MOVIES) movies.retryMore() else idols.retryMore()

    private companion object {
        const val TYPING_MS = 400L
    }
}

@Composable
fun JavSearchRoute(shell: ShellActions, contentPadding: PaddingValues) {
    val vm = echoViewModel(key = "javsearch") { JavSearchViewModel(it.jav, it.settings, it.library) }
    val state by vm.state.collectAsStateWithLifecycle()
    JavSearchScreen(
        onRetry = vm::retry,
        onMore = vm::more,
        onRetryMore = vm::retryMore,
        state = state,
        contentPadding = contentPadding,
        onBack = { shell.returnTo(SectionNav.root(Section.JAV, Tab.HOME)) },
        onQuery = vm::setQuery,
        onMode = vm::setMode,
        onCensorship = vm::setCensorship,
        onMovie = { vm.opened(); shell.open(Route.Movie(it)) },
        onIdol = { vm.opened(); shell.open(Route.Idol(it)) },
        onSubmit = vm::submit,
        onRemoveRecent = vm::removeRecent,
    )
}

/** Figma 3.11 Search (28:4469): the query, Movies · Idols, Censored · Uncensored, and the results. */
@Composable
fun JavSearchScreen(
    state: JavSearchUiState,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onQuery: (String) -> Unit,
    onMode: (JavSearchMode) -> Unit,
    onCensorship: (Censorship) -> Unit,
    onMovie: (String) -> Unit,
    onIdol: (String) -> Unit,
    onRetry: () -> Unit = {},
    onMore: () -> Unit = {},
    onRetryMore: () -> Unit = {},
    onSubmit: (String) -> Unit = {},
    onRemoveRecent: (String) -> Unit = {},
) {
    val keyboard = LocalSoftwareKeyboardController.current
    Column(Modifier.fillMaxSize().testTag("screen:3.11")) {
        Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
        EchoSearchField(
            query = state.query, onQueryChange = onQuery, onSearch = { keyboard?.hide(); onSubmit(it) }, onBack = onBack,
            placeholder = stringResource(R.string.jav_search_hint),
        )
        ConnectedButtonGroup(
            options = listOf(ConnectedOption(stringResource(R.string.jav_search_movies)), ConnectedOption(stringResource(R.string.jav_search_idols))),
            selected = state.mode.ordinal,
            onSelect = { onMode(JavSearchMode.entries[it]) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.screenMargin, vertical = EchoSpacing.s),
        )
        if (state.mode == JavSearchMode.MOVIES) {
            ChipRow(
                chips = listOf(ChipSpec(stringResource(R.string.jav_censored)), ChipSpec(stringResource(R.string.jav_uncensored))),
                onClick = { onCensorship(Censorship.entries[it]) },
                selected = setOf(state.censorship.ordinal),
                modifier = Modifier.padding(vertical = EchoSpacing.xs + EchoSpacing.xxs),
            )
        }
        val bottom = contentPadding.calculateBottomPadding() + EchoSpacing.l
        when {
            state.query.isBlank() && state.recent.isNotEmpty() -> RecentSearches(state.recent, bottom, onSubmit, onRemoveRecent)
            state.query.isBlank() -> EmptyState(
                EchoIcons.Search, stringResource(R.string.jav_search_prompt_title), stringResource(R.string.jav_search_prompt_body),
                Modifier.padding(top = EchoSpacing.xxl),
            )
            state.movies != null -> Results(state.movies, bottom, onRetry, onMore, onRetryMore, Movie::id) { movie, position ->
                MovieRow(movie, position) { onMovie(movie.id) }
            }
            state.idols != null -> Results(state.idols, bottom, onRetry, onMore, onRetryMore, Idol::id) { idol, position ->
                SegmentedListItem(
                    headline = idol.name,
                    supporting = idol.age?.let { stringResource(R.string.jav_age, it) },
                    onClick = { onIdol(idol.id) },
                    position = position,
                    leading = { CoverImage(idol.imageUrl, null, Modifier.size(56.dp), shape = EchoShapes.Full) },
                )
            }
        }
    }
}

/** Results as a segmented list that goes on, or the load state. */
@Composable
private fun <T> Results(
    results: PagedItems<T>,
    bottom: androidx.compose.ui.unit.Dp,
    onRetry: () -> Unit,
    onMore: () -> Unit,
    onRetryMore: () -> Unit,
    key: (T) -> Any,
    row: @Composable (T, SegmentPosition) -> Unit,
) {
    val load = results.items
    if (load !is Load.Content) {
        LoadFallback(load, onRetry = onRetry)
        return
    }
    val list = rememberLazyListState()
    LoadMoreAtEnd(list, load.value.size, results.hasMore, onMore)
    LazyColumn(state = list, contentPadding = PaddingValues(top = EchoSpacing.s, bottom = bottom)) {
        itemsIndexed(load.value, key = { _, it -> key(it) }) { i, value ->
            Box(Modifier.padding(horizontal = EchoSpacing.screenMargin, vertical = EchoSpacing.segmentedGap / 2)) {
                row(value, SegmentPosition(i, load.value.size))
            }
        }
        if (results.hasMore) item(key = "more") { MoreIndicator(results.moreFailed, onRetryMore) }
    }
}

/** A movie result (Figma "List item"): a 96 × 64 thumbnail, the code, the title, "date · studio". */
@Composable
fun MovieRow(movie: Movie, position: SegmentPosition? = null, onClick: () -> Unit) = SegmentedListItem(
    headline = movie.title,
    overline = movie.code.ifBlank { null },
    supporting = listOf(movie.releaseDate, movie.studio).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { null },
    onClick = onClick,
    position = position,
    leading = {
        val shape = RoundedCornerShape(10.dp)
        CoverImage(movie.coverUrl, null, Modifier.size(movieThumbSize(movie.censored)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape), shape = shape)
    },
)

@EchoScreenPreviews
@Composable
private fun JavSearchScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        JavSearchScreen(
            state = JavSearchUiState(query = "ABC-1", movies = loaded(FakeCatalog.movies.take(6))),
            contentPadding = PaddingValues(), onBack = {}, onQuery = {}, onMode = {}, onCensorship = {}, onMovie = {}, onIdol = {},
        )
    }
}
