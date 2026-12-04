package app.echo.android.feature.jav

import app.echo.designsystem.component.echo.CoverKeys
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.layout
import app.echo.android.feature.manga.LoadFallback
import app.echo.android.ui.LoadMoreAtEnd
import app.echo.android.ui.MoreIndicator
import app.echo.android.ui.PagedItems
import app.echo.data.repository.Load
import app.echo.data.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import app.echo.designsystem.component.m3e.CoverGrid
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.echo.android.R
import app.echo.android.navigation.Route
import app.echo.android.navigation.ShellActions
import app.echo.data.model.Movie
import app.echo.data.model.NewsCategory
import app.echo.data.model.Source
import app.echo.designsystem.component.echo.MovieCard
import app.echo.designsystem.component.m3e.EchoSearchAppBar
import app.echo.designsystem.component.m3e.SectionTabs
import app.echo.designsystem.tokens.EchoSpacing

/** The JAV section tabs (Figma 3.1 · 3.3 · 3.4 · 3.8 · 3.10). */
enum class JavTab(@StringRes val label: Int, val route: Route) {
    NEWS(R.string.jav_tab_news, Route.News),
    LATEST(R.string.jav_tab_latest, Route.Latest),
    MOVIES(R.string.jav_tab_movies, Route.Movies),
    IDOLS(R.string.jav_tab_idols, Route.Idols),
    GENRES(R.string.jav_tab_genres, Route.Genres),
}

/**
 * Moves between the JAV tabs without piling them up: News is the section's Home, so it's returned to; any other tab
 * replaces the current one (or opens over News).
 */
fun ShellActions.openJavTab(from: JavTab, to: JavTab) {
    when {
        to == from -> Unit
        to == JavTab.NEWS -> returnTo(Route.News)
        from == JavTab.NEWS -> open(to.route)
        else -> replace(to.route)
    }
}

/** The top of every JAV tab: the search app bar (source pill, Search → 3.11, avatar) and the section tabs. */
@Composable
fun JavHeader(tab: JavTab, shell: ShellActions, source: Source, action: (@Composable () -> Unit)? = null) = JavHeader(
    tab = tab,
    sourceName = source.name,
    sectionIcon = shell.sectionIcon(source.section),
    profileInitial = shell.profileInitial,
    onSearch = { shell.open(Route.JavSearch) },
    onSwitchSource = shell::openSourceSwitcher,
    onProfile = shell::openProfile,
    onTab = { shell.openJavTab(tab, it) },
    action = action,
)

@Composable
fun JavHeader(
    tab: JavTab,
    sourceName: String,
    sectionIcon: Int,
    profileInitial: String,
    onSearch: () -> Unit,
    onSwitchSource: () -> Unit,
    onProfile: () -> Unit,
    onTab: (JavTab) -> Unit,
    /** At the end of the tab row (3.8: the Filters button). */
    action: (@Composable () -> Unit)? = null,
) = Column {
    EchoSearchAppBar(
        source = sourceName, sectionIcon = sectionIcon, profileInitial = profileInitial,
        onSearch = onSearch, onSwitchSource = onSwitchSource, onProfile = onProfile,
    )
    val tabs = @Composable { modifier: Modifier, divider: Boolean ->
        SectionTabs(
            tabs = JavTab.entries.map { stringResource(it.label) },
            selected = tab.ordinal,
            onSelect = { onTab(JavTab.entries[it]) },
            modifier = modifier,
            divider = divider,
        )
    }
    if (action == null) {
        tabs(Modifier, true)
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            tabs(Modifier.weight(1f), false)
            Box(Modifier.padding(end = EchoSpacing.xs)) { action() }
        }
        // One line under the tabs and the action together.
        HorizontalDivider()
    }
}

@StringRes
fun NewsCategory.label(): Int = when (this) {
    NewsCategory.TOP_MOVIES -> R.string.jav_news_top_movies
    NewsCategory.NEW_DEBUTS -> R.string.jav_news_new_debuts
    NewsCategory.TOP_IDOLS -> R.string.jav_news_top_idols
    NewsCategory.IDOL_UPDATES -> R.string.jav_news_idol_updates
    NewsCategory.SITE_UPDATES -> R.string.jav_news_site_updates
}

/** "2026-12-03" → "Dec 3". */
fun shortDate(date: String): String = runCatching {
    val d = java.time.LocalDate.parse(date)
    "${d.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH)} ${d.dayOfMonth}"
}.getOrDefault(date)

/** "42:07", or "1:02:07" past an hour. */
fun clock(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** A movie card's meta line: the date, or "Releases Dec 3" for an upcoming one; the studio when there's no date. */
@Composable
fun Movie.cardMeta(): String = when {
    upcoming && releaseDate.isNotBlank() -> stringResource(R.string.jav_releases_on, shortDate(releaseDate))
    releaseDate.isNotBlank() -> releaseDate
    else -> studio
}

/**
 * The shape of a movie's card cover, so it shows whole: censored movies have the front cover (147 × 200, portrait),
 * uncensored ones the studio's wide poster (mostly 16:9).
 */
val Movie.cardRatio: Float get() = if (censored) 147f / 200f else 16f / 9f

/** A card's code line: the DVD ID, or the studio for uncensored movies, which have none. */
val Movie.cardCode: String get() = code.ifBlank { studio }

/** Movies as grid items (2 columns, Figma 3.3–3.5, 3.9). */
fun LazyGridScope.movieItems(movies: List<Movie>, onMovie: (String) -> Unit) {
    items(movies, key = { it.id }) { movie ->
        MovieCard(
            movie.cardCode, movie.title, movie.cardMeta(), movie.coverUrl, onClick = { onMovie(movie.id) },
            sharedKey = CoverKeys.movie(movie.id), imageRatio = movie.cardRatio,
        )
    }
}

/** A full-width item in a grid (headers, filters, states). */
fun LazyGridScope.fullWidth(key: Any? = null, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

/** The grid's padding: screen margins, room for the shell at the bottom. */
fun gridPadding(contentPadding: PaddingValues) = PaddingValues(
    start = EchoSpacing.screenMargin,
    end = EchoSpacing.screenMargin,
    top = EchoSpacing.s,
    bottom = contentPadding.calculateBottomPadding() + EchoSpacing.l,
)

/** "1 movie", "1,284 movies". */
@Composable
fun movieCount(count: Int): String =
    androidx.compose.ui.res.pluralStringResource(R.plurals.jav_movies, count, app.echo.android.feature.manga.formatCount(count))

/**
 * Two columns of movies loaded a page at a time (3.3–3.5, 3.9), or the load state. [top] goes above the movies;
 * the end of the grid asks for the next page.
 */
@Composable
fun PagedMovieGrid(
    movies: PagedItems<Movie>,
    contentPadding: PaddingValues,
    onMovie: (String) -> Unit,
    onMore: () -> Unit,
    onRetryMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    top: (LazyGridScope.() -> Unit)? = null,
) {
    LoadMoreAtEnd(state, movies.list.size, movies.hasMore, onMore)
    CoverGrid(columns = 2, modifier = modifier.fillMaxSize(), state = state, contentPadding = gridPadding(contentPadding)) {
        top?.invoke(this)
        when (val items = movies.items) {
            is Load.Content -> {
                movieItems(items.value, onMovie)
                if (movies.hasMore) fullWidth("more") { MoreIndicator(movies.moreFailed, onRetryMore) }
            }
            else -> fullWidth("state") { LoadFallback(items, onRetry = onRetry) }
        }
    }
}

/** [items] as a loaded list (previews). */
fun <T> loaded(items: List<T>, hasMore: Boolean = false): PagedItems<T> = PagedItems(Load.Content(items), hasMore)

/** Lets a full-width grid item that keeps its own screen margins (shelf headers, rows, chips) reach the screen edges. */
fun Modifier.bleed(): Modifier = layout { measurable, constraints ->
    val margin = EchoSpacing.screenMargin.roundToPx()
    val width = constraints.maxWidth + margin * 2
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-margin, 0) }
}

/** S.5 "Hide upcoming movies": the movies that are out. */
fun PagedItems<Movie>.withoutUpcoming(hide: Boolean): PagedItems<Movie> {
    val items = items
    if (!hide || items !is Load.Content) return this
    return copy(items = Load.Content(items.value.filter { !it.upcoming }))
}

/** S.5 "Hide upcoming movies", as it changes. */
fun SettingsRepository.hideUpcoming(): Flow<Boolean> = settings.map { it.jav.hideUpcoming }.distinctUntilChanged()

/** A list row's movie thumbnail, in the cover's own shape so it fills without cutting: 52 × 70 or 104 × 58. */
fun movieThumbSize(censored: Boolean): DpSize = if (censored) DpSize(52.dp, 70.dp) else DpSize(104.dp, 58.dp)

/** History ids are `<kind>:<slug>`: anything but uncensored has a portrait cover. */
fun isCensoredId(id: String): Boolean = !id.startsWith("uncensored:")
