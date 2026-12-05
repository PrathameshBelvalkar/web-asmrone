package app.echo.android.feature.jav.movies

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.echo.android.R
import app.echo.android.feature.jav.JavHeader
import app.echo.android.feature.jav.JavTab
import app.echo.android.feature.jav.PagedMovieGrid
import app.echo.android.feature.jav.loaded
import app.echo.android.feature.jav.hideUpcoming
import app.echo.android.feature.jav.withoutUpcoming
import app.echo.android.ui.PagedItems
import app.echo.android.ui.PagedLoader
import app.echo.data.model.MovieKind
import app.echo.data.model.MovieOrder
import app.echo.data.model.Paged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import app.echo.android.feature.jav.fullWidth
import app.echo.android.feature.jav.gridPadding
import app.echo.android.navigation.Route
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.echoViewModel
import app.echo.data.fake.FakeCatalog
import app.echo.data.model.Movie
import app.echo.data.model.MovieList
import app.echo.data.model.MovieListKind
import app.echo.data.model.Source
import app.echo.data.repository.JavRepository
import app.echo.data.repository.Load
import app.echo.data.repository.SettingsRepository
import app.echo.data.repository.map
import app.echo.designsystem.component.m3e.ChipRow
import app.echo.designsystem.component.m3e.ChipSpec
import app.echo.designsystem.component.m3e.ConnectedButtonGroup
import app.echo.designsystem.component.m3e.ConnectedOption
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

/** Censored · Uncensored (3.3, 3.4, 3.11). */
typealias Censorship = MovieKind

@Composable
private fun MovieOrder.label(): String = stringResource(
    when (this) {
        MovieOrder.NEWEST -> R.string.jav_newest
        MovieOrder.MOST_FAVORITED -> R.string.jav_most_favorited
        MovieOrder.TOP_RATED -> R.string.jav_top_rated
    },
)

// 3.3 Latest ---------------------------------------------------------------------------------------------------------

data class JavLatestUiState(
    val censorship: Censorship = Censorship.CENSORED,
    val upcoming: Boolean = false,
    /** S.5 "Hide upcoming movies": the Upcoming chip goes. */
    val hideUpcoming: Boolean = false,
    val movies: PagedItems<Movie> = PagedItems(),
)

class JavLatestViewModel(jav: JavRepository, settings: SettingsRepository) : ViewModel() {
    private val censorship = MutableStateFlow(Censorship.CENSORED)
    private val upcoming = MutableStateFlow(false)
    private val hide = settings.settings.map { it.jav.hideUpcoming }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    private val loader = PagedLoader(viewModelScope, Movie::id) { page ->
        jav.latest(censorship.value, upcoming.value && !hide.value, page)
    }

    val state: StateFlow<JavLatestUiState> = combine(censorship, upcoming, hide, loader.state) { c, up, h, movies ->
        JavLatestUiState(c, up && !h, h, movies)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JavLatestUiState())

    init {
        // Loads now, and again when S.5 hides upcoming movies while they show.
        viewModelScope.launch { hide.collect { loader.restart() } }
    }

    fun setCensorship(value: Censorship) {
        if (value == censorship.value) return
        censorship.value = value
        loader.restart()
    }

    fun setUpcoming(value: Boolean) {
        if (value == upcoming.value) return
        upcoming.value = value
        loader.restart()
    }

    fun retry() = loader.restart()
    fun more() = loader.more()
    fun retryMore() = loader.retryMore()
}

@Composable
fun JavLatestRoute(shell: ShellActions, source: Source, contentPadding: PaddingValues) {
    val vm = echoViewModel(key = "latest") { JavLatestViewModel(it.jav, it.settings) }
    val state by vm.state.collectAsStateWithLifecycle()
    JavLatestScreen(
        state = state,
        header = { JavHeader(JavTab.LATEST, shell, source) },
        contentPadding = contentPadding,
        onCensorship = vm::setCensorship,
        onUpcoming = vm::setUpcoming,
        onMovie = { shell.open(Route.Movie(it)) },
        onRetry = vm::retry,
        onMore = vm::more,
        onRetryMore = vm::retryMore,
    )
}

/** Figma 3.3 Latest (28:3558): Censored · Uncensored, Released · Upcoming, two columns of movies. */
@Composable
fun JavLatestScreen(
    state: JavLatestUiState,
    header: @Composable () -> Unit,
    contentPadding: PaddingValues,
    onCensorship: (Censorship) -> Unit,
    onUpcoming: (Boolean) -> Unit,
    onMovie: (String) -> Unit,
    onRetry: () -> Unit = {},
    onMore: () -> Unit = {},
    onRetryMore: () -> Unit = {},
) {
    Column(Modifier.fillMaxSize().testTag("screen:3.3")) {
        header()
        CensorshipGroup(state.censorship, onCensorship)
        // Released · Upcoming; with S.5 "Hide upcoming movies" there is nothing to choose, so the row goes.
        if (!state.hideUpcoming) {
            ChipRow(
                chips = listOf(ChipSpec(stringResource(R.string.jav_released)), ChipSpec(stringResource(R.string.jav_upcoming))),
                onClick = { onUpcoming(it == 1) }, selected = setOf(if (state.upcoming) 1 else 0),
                modifier = Modifier.padding(vertical = EchoSpacing.xs + EchoSpacing.xxs),
            )
        }
        PagedMovieGrid(state.movies, contentPadding, onMovie, onMore, onRetryMore, onRetry)
    }
}

/** Censored · Uncensored as a full-width connected group (Figma "Button group (Connected)"). */
@Composable
fun CensorshipGroup(selected: Censorship, onSelect: (Censorship) -> Unit, modifier: Modifier = Modifier) = ConnectedButtonGroup(
    options = listOf(ConnectedOption(stringResource(R.string.jav_censored)), ConnectedOption(stringResource(R.string.jav_uncensored))),
    selected = selected.ordinal,
    onSelect = { onSelect(Censorship.entries[it]) },
    modifier = modifier.fillMaxWidth().padding(horizontal = EchoSpacing.screenMargin, vertical = EchoSpacing.s),
)

// 3.4 Movies ---------------------------------------------------------------------------------------------------------

data class JavMoviesUiState(
    val order: MovieOrder = MovieOrder.NEWEST,
    val censorship: Censorship = Censorship.CENSORED,
    val movies: PagedItems<Movie> = PagedItems(),
)

class JavMoviesViewModel(jav: JavRepository, settings: SettingsRepository) : ViewModel() {
    private val order = MutableStateFlow(MovieOrder.NEWEST)
    private val censorship = MutableStateFlow(Censorship.CENSORED)
    private val hide = settings.hideUpcoming().stateIn(viewModelScope, SharingStarted.Eagerly, false)
    private val loader = PagedLoader(viewModelScope, Movie::id) { page ->
        // Newest starts with announced movies; with S.5 on, it starts where Latest does, at the released ones.
        if (order.value == MovieOrder.NEWEST && hide.value) jav.latest(censorship.value, false, page)
        else jav.movies(censorship.value, order.value, page)
    }

    val state: StateFlow<JavMoviesUiState> = combine(order, censorship, hide, loader.state) { o, c, h, movies ->
        JavMoviesUiState(o, c, movies.withoutUpcoming(h))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JavMoviesUiState())

    init { viewModelScope.launch { hide.collect { loader.restart() } } }

    fun setOrder(value: MovieOrder) {
        if (value == order.value) return
        order.value = value
        loader.restart()
    }

    fun setCensorship(value: Censorship) {
        if (value == censorship.value) return
        censorship.value = value
        loader.restart()
    }

    fun retry() = loader.restart()
    fun more() = loader.more()
    fun retryMore() = loader.retryMore()
}

@Composable
fun JavMoviesRoute(shell: ShellActions, source: Source, contentPadding: PaddingValues) {
    val vm = echoViewModel(key = "movies") { JavMoviesViewModel(it.jav, it.settings) }
    val state by vm.state.collectAsStateWithLifecycle()
    JavMoviesScreen(
        state = state,
        header = { JavHeader(JavTab.MOVIES, shell, source) },
        contentPadding = contentPadding,
        onOrder = vm::setOrder,
        onCensorship = vm::setCensorship,
        onMovie = { shell.open(Route.Movie(it)) },
        onRetry = vm::retry,
        onMore = vm::more,
        onRetryMore = vm::retryMore,
    )
}

/** 3.4 Movies: Censored · Uncensored, then Newest · Most favorited · Top rated (the source's sorts) over the grid. */
@Composable
fun JavMoviesScreen(
    state: JavMoviesUiState,
    header: @Composable () -> Unit,
    contentPadding: PaddingValues,
    onOrder: (MovieOrder) -> Unit,
    onCensorship: (Censorship) -> Unit,
    onMovie: (String) -> Unit,
    onRetry: () -> Unit = {},
    onMore: () -> Unit = {},
    onRetryMore: () -> Unit = {},
) {
    Column(Modifier.fillMaxSize().testTag("screen:3.4")) {
        header()
        CensorshipGroup(state.censorship, onCensorship)
        ChipRow(
            chips = MovieOrder.entries.map { ChipSpec(it.label()) },
            onClick = { onOrder(MovieOrder.entries[it]) },
            selected = setOf(state.order.ordinal),
            modifier = Modifier.padding(vertical = EchoSpacing.xs + EchoSpacing.xxs),
        )
        PagedMovieGrid(state.movies, contentPadding, onMovie, onMore, onRetryMore, onRetry)
    }
}

// 3.5 Movie list -----------------------------------------------------------------------------------------------------

/** 3.5: the list's name and kind (from its first page) and its movies. */
data class JavMovieListUiState(val title: String? = null, val kind: MovieListKind? = null, val movies: PagedItems<Movie> = PagedItems())

class JavMovieListViewModel(filter: String, jav: JavRepository, settings: SettingsRepository) : ViewModel() {
    private val heading = MutableStateFlow<Pair<String, MovieListKind>?>(null)
    private val loader = PagedLoader(viewModelScope, Movie::id) { page ->
        jav.movieList(filter, page).map { load ->
            if (load is Load.Content) heading.value = load.value.title to load.value.kind
            load.map { it.movies }
        }
    }
    val state: StateFlow<JavMovieListUiState> = combine(heading, settings.hideUpcoming(), loader.state) { h, hide, movies ->
        JavMovieListUiState(h?.first, h?.second, movies.withoutUpcoming(hide))
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JavMovieListUiState())

    init { loader.restart() }

    fun retry() = loader.restart()
    fun more() = loader.more()
    fun retryMore() = loader.retryMore()
}

private const val SITE = "https://www.javdatabase.com"

/** The list on the source: `studio:s1` → …/studios/s1/. */
fun movieListUrl(filter: String): String {
    val (by, slug) = filter.split(':', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
    return when (by) {
        "genre", "studio", "director" -> "$SITE/${by}s/$slug/"
        else -> "$SITE/"
    }
}

@Composable
fun JavMovieListRoute(filter: String, shell: ShellActions, contentPadding: PaddingValues) {
    val vm = echoViewModel(key = "list-$filter") { JavMovieListViewModel(filter, it.jav, it.settings) }
    val state by vm.state.collectAsStateWithLifecycle()
    val uri = LocalUriHandler.current
    JavMovieListScreen(
        state = state,
        contentPadding = contentPadding,
        onBack = shell::back,
        onSearch = { shell.open(Route.JavSearch) },
        onOpenSite = { uri.openUri(movieListUrl(filter)) },
        onMovie = { shell.open(Route.Movie(it)) },
        onRetry = vm::retry,
        onMore = vm::more,
        onRetryMore = vm::retryMore,
    )
}

/** Figma 3.5 Movie list (28:3780): a studio's, genre's or director's movies, newest first (the source has no other order). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JavMovieListScreen(
    state: JavMovieListUiState,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onOpenSite: () -> Unit,
    onMovie: (String) -> Unit,
    onRetry: () -> Unit = {},
    onMore: () -> Unit = {},
    onRetryMore: () -> Unit = {},
) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Column(Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection).testTag("screen:3.5")) {
        EchoFlexibleAppBar(
            title = state.title ?: "",
            subtitle = state.kind?.let {
                stringResource(
                    when (it) {
                        MovieListKind.STUDIO -> R.string.jav_studio
                        MovieListKind.GENRE -> R.string.jav_genre
                        MovieListKind.DIRECTOR -> R.string.jav_director
                    },
                )
            },
            onBack = onBack,
            scrollBehavior = scroll,
            actions = {
                EchoIconButton(EchoIcons.Search, stringResource(R.string.jav_search), onSearch)
                EchoIconButton(EchoIcons.OpenInNew, stringResource(R.string.jav_open_site), onOpenSite)
            },
        )
        PagedMovieGrid(state.movies, contentPadding, onMovie, onMore, onRetryMore, onRetry)
    }
}

// Previews -----------------------------------------------------------------------------------------------------------

@EchoScreenPreviews
@Composable
private fun JavLatestScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        JavLatestScreen(
            state = JavLatestUiState(movies = loaded(FakeCatalog.movies.filter { !it.upcoming && it.censored }.take(6))),
            header = { JavHeader(JavTab.LATEST, "javdatabase", EchoIcons.Movie, "P", {}, {}, {}, {}) },
            contentPadding = PaddingValues(), onCensorship = {}, onUpcoming = {}, onMovie = {},
        )
    }
}

@EchoScreenPreviews
@Composable
private fun JavMoviesScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        JavMoviesScreen(
            state = JavMoviesUiState(order = MovieOrder.MOST_FAVORITED, movies = loaded(FakeCatalog.movies.filter { !it.upcoming }.take(6))),
            header = { JavHeader(JavTab.MOVIES, "javdatabase", EchoIcons.Movie, "P", {}, {}, {}, {}) },
            contentPadding = PaddingValues(), onOrder = {}, onCensorship = {}, onMovie = {},
        )
    }
}

@EchoScreenPreviews
@Composable
private fun JavMovieListScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        JavMovieListScreen(
            state = JavMovieListUiState("Example Studio", MovieListKind.STUDIO, loaded(FakeCatalog.movies.take(6), hasMore = true)),
            contentPadding = PaddingValues(), onBack = {}, onSearch = {}, onOpenSite = {}, onMovie = {},
        )
    }
}
