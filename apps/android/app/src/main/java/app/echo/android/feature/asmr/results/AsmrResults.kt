package app.echo.android.feature.asmr.results

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextOverflow
import app.echo.designsystem.component.echo.ArtistImage
import app.echo.designsystem.component.echo.EmptyStateAction
import app.echo.designsystem.component.m3e.ButtonStyle
import app.echo.designsystem.component.m3e.EchoButton
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import app.echo.designsystem.component.echo.CoverKeys
import androidx.compose.ui.res.pluralStringResource
import app.echo.android.feature.shared.LocalTrackActions
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.echo.android.R
import app.echo.android.navigation.Route
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.ErrorState
import app.echo.android.ui.LoadingState
import app.echo.android.ui.echoViewModel
import app.echo.android.ui.readableQuery
import app.echo.android.ui.formatDuration
import app.echo.data.fake.FakeCatalog
import app.echo.data.model.Artist
import app.echo.data.model.AsmrSearchResults
import app.echo.data.model.Playlist
import app.echo.data.model.Work
import app.echo.data.repository.AsmrRepository
import app.echo.data.repository.Load
import app.echo.data.repository.PlaySource
import app.echo.data.repository.PlayerController
import app.echo.data.repository.PlaylistRepository
import app.echo.designsystem.component.echo.CoverCard
import app.echo.designsystem.component.echo.EmptyState
import app.echo.designsystem.component.echo.ShelfHeader
import app.echo.designsystem.component.echo.TrackRow
import app.echo.designsystem.component.m3e.ChipRow
import app.echo.designsystem.component.m3e.ChipSpec
import app.echo.designsystem.component.m3e.CoverGrid
import app.echo.designsystem.component.m3e.CoverRow
import app.echo.designsystem.component.m3e.EchoSearchAppBar
import app.echo.designsystem.component.m3e.SegmentedList
import app.echo.designsystem.component.m3e.SegmentedListItem
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoPreviewTheme
import app.echo.designsystem.preview.EchoPreviewThemes
import app.echo.designsystem.preview.EchoScreenPreviews
import app.echo.designsystem.theme.EchoTheme
import app.echo.designsystem.tokens.EchoSizes
import app.echo.designsystem.tokens.EchoSpacing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

// ---- UiState ---------------------------------------------------------------------------------------------------

/** The 1.3 filter chips. */
enum class ResultsFilter { ALL, WORKS, TRACKS, ARTISTS, PLAYLISTS }

data class AsmrResultsUiState(
    val query: String,
    val filter: ResultsFilter = ResultsFilter.ALL,
    val results: Load<AsmrSearchResults> = Load.Loading,
    /** Your playlists whose name matches (the Playlists chip). */
    val playlists: List<Playlist> = emptyList(),
    val playingTrackId: String? = null,
    /** The chips: no Tracks where the site finds works only. */
    val filters: List<ResultsFilter> = ResultsFilter.entries,
    /** The next page couldn't be loaded; "Try again" at the end of the list. */
    val moreFailed: Boolean = false,
)

// ---- ViewModel -------------------------------------------------------------------------------------------------

class AsmrResultsViewModel(
    private val query: String,
    private val asmr: AsmrRepository,
    playlists: PlaylistRepository,
    player: PlayerController,
) : ViewModel() {
    private val filter = MutableStateFlow(ResultsFilter.ALL)
    private val results = MutableStateFlow<Load<AsmrSearchResults>>(Load.Loading)
    private val moreFailed = MutableStateFlow(false)
    private val filters = ResultsFilter.entries.filter { it != ResultsFilter.TRACKS || asmr.searchesTracks }
    private var page = 0
    private var job: Job? = null

    val state: StateFlow<AsmrResultsUiState> = combine(
        filter,
        results,
        playlists.playlists.map { list -> list.filter { it.name.matchesWords(query) } },
        player.state.map { it.current?.id }.distinctUntilChanged(),
        moreFailed,
    ) { f, results, matching, playing, failed -> AsmrResultsUiState(query, f, results, matching, playing, filters, failed) }
        .stateIn(viewModelScope, SharingStarted.Lazily, AsmrResultsUiState(query, filters = filters))

    init { retry() }

    fun setFilter(f: ResultsFilter) { filter.value = f }

    fun retry() {
        page = 0
        results.value = Load.Loading
        load()
    }

    /** The end of the works came into view. */
    fun loadMore() {
        val shown = (results.value as? Load.Content)?.value ?: return
        if (shown.hasMore && job?.isActive != true && !moreFailed.value) load()
    }

    /** "Try again" at the end of the list. */
    fun retryMore() {
        moreFailed.value = false
        loadMore()
    }

    private fun load() {
        job?.cancel()
        job = viewModelScope.launch {
            val next = page + 1
            val result = asmr.search(query, next).first { it !is Load.Loading }
            val shown = (results.value as? Load.Content)?.value
            when {
                shown == null -> {
                    page = next
                    results.value = result
                }
                result is Load.Content -> {
                    page = next
                    val new = result.value
                    results.value = Load.Content(
                        shown.copy(
                            works = shown.works + new.works,
                            artists = (shown.artists + new.artists).groupBy { it.id }.map { (_, same) -> same.first().copy(workCount = same.sumOf { it.workCount }) },
                            hasMore = new.hasMore,
                        ),
                    )
                }
                result is Load.Error -> moreFailed.value = true
                else -> results.value = Load.Content(shown.copy(hasMore = false))
            }
        }
    }
}

/** Every word of [query] starts a word of the name ("rain" matches "Rain collection", not "For the train"). */
internal fun String.matchesWords(query: String): Boolean {
    val words = split(' ', '-', '·').filter { it.isNotBlank() }
    return query.split(' ').filter { it.isNotBlank() }.let { q -> q.isNotEmpty() && q.all { w -> words.any { it.startsWith(w, ignoreCase = true) } } }
}

// ---- Route -----------------------------------------------------------------------------------------------------

@Composable
fun AsmrResultsRoute(query: String, shell: ShellActions, sourceName: String, sectionIcon: Int, contentPadding: PaddingValues) {
    val vm = echoViewModel(key = "results:$sourceName:$query") { AsmrResultsViewModel(query, it.asmr, it.playlists, it.player) }
    val state by vm.state.collectAsStateWithLifecycle()
    AsmrResultsScreen(
        state = state,
        source = sourceName,
        sectionIcon = sectionIcon,
        profileInitial = shell.profileInitial,
        contentPadding = contentPadding,
        onSearch = shell::back,
        onSwitchSource = shell::openSourceSwitcher,
        onProfile = shell::openProfile,
        onFilter = vm::setFilter,
        onWork = { shell.open(Route.Work(it)) },
        onArtist = { shell.open(Route.Artist(it)) },
        onPlaylist = { shell.open(Route.Playlist(it)) },
        onTrack = { tracksIndex ->
            (state.results as? Load.Content)?.value?.tracks?.let { shell.play(it, tracksIndex, query, PlaySource.SEARCH) }
        },
        onRetry = vm::retry,
        onMore = vm::loadMore,
        onRetryMore = vm::retryMore,
    )
}

// ---- Screen ----------------------------------------------------------------------------------------------------

/** Figma 1.3 Search results (35:261). */
@Composable
fun AsmrResultsScreen(
    state: AsmrResultsUiState,
    source: String,
    sectionIcon: Int,
    profileInitial: String,
    contentPadding: PaddingValues,
    onSearch: () -> Unit,
    onSwitchSource: () -> Unit,
    onProfile: () -> Unit,
    onFilter: (ResultsFilter) -> Unit,
    onWork: (String) -> Unit,
    onArtist: (String) -> Unit,
    onPlaylist: (Long) -> Unit,
    onTrack: (Int) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onMore: () -> Unit = {},
    onRetryMore: () -> Unit = {},
) {
    Column(modifier.fillMaxSize().testTag("screen:1.3")) {
        EchoSearchAppBar(
            source = source, sectionIcon = sectionIcon, profileInitial = profileInitial, placeholder = state.query.readableQuery(),
            onSearch = onSearch, onSwitchSource = onSwitchSource, onProfile = onProfile,
        )
        ChipRow(
            chips = state.filters.map { ChipSpec(stringResource(it.label)) },
            onClick = { onFilter(state.filters[it]) },
            selected = setOf(state.filters.indexOf(state.filter)),
            modifier = Modifier.padding(vertical = EchoSpacing.s - EchoSpacing.xxs),
        )
        val bottom = PaddingValues(bottom = contentPadding.calculateBottomPadding() + EchoSpacing.l)
        val found = (state.results as? Load.Content)?.value ?: AsmrSearchResults(emptyList(), emptyList(), emptyList())
        val none = @Composable { NoMatches(state.query.readableQuery(), source, state.filter, bottom, onSearch, onAll = { onFilter(ResultsFilter.ALL) }) }
        when (val r = state.results) {
            Load.Loading -> LoadingState(Modifier.padding(bottom))
            is Load.Error -> ErrorState(r.kind, onRetry, Modifier.padding(top = EchoSpacing.xxxl))
            else -> when (state.filter) {
                ResultsFilter.ALL -> if (found.isEmpty) none() else WorkGrid(found, state, bottom, onWork, onMore, onRetryMore) {
                    if (found.artists.isNotEmpty()) {
                        item(span = FullWidth) { Edge { ShelfHeader(stringResource(R.string.results_artists), onClick = { onFilter(ResultsFilter.ARTISTS) }) } }
                        item(span = FullWidth) {
                            Edge {
                                CoverRow(found.artists.size) { i ->
                                    val a = found.artists[i]
                                    Column(
                                        Modifier.width(88.dp).clickable { onArtist(a.id) },
                                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(EchoSpacing.xs),
                                    ) {
                                        ArtistImage(a.imageUrl, Modifier.size(88.dp))
                                        Text(a.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                    if (found.tracks.isNotEmpty()) {
                        item(span = FullWidth) { Edge { ShelfHeader(stringResource(R.string.results_tracks), onClick = { onFilter(ResultsFilter.TRACKS) }) } }
                        item(span = FullWidth) { Edge { TrackList(found.copy(tracks = found.tracks.take(4)), state.playingTrackId, onTrack) } }
                    }
                    if (found.works.isNotEmpty()) {
                        item(span = FullWidth) { Edge { ShelfHeader(stringResource(R.string.results_works), onClick = { onFilter(ResultsFilter.WORKS) }) } }
                    }
                }
                ResultsFilter.WORKS -> if (found.works.isEmpty()) none() else WorkGrid(found, state, bottom, onWork, onMore, onRetryMore) {}
                ResultsFilter.TRACKS -> if (found.tracks.isEmpty()) none()
                else LazyColumn(contentPadding = bottom) { item { TrackList(found, state.playingTrackId, onTrack) } }
                ResultsFilter.ARTISTS -> if (found.artists.isEmpty()) none()
                else LazyColumn(contentPadding = bottom) { item { ArtistList(found.artists, onArtist) } }
                ResultsFilter.PLAYLISTS -> if (state.playlists.isEmpty()) none()
                else LazyColumn(contentPadding = bottom) { item { PlaylistList(state.playlists, onPlaylist) } }
            }
        }
    }
}

private val ResultsFilter.label: Int
    get() = when (this) {
        ResultsFilter.ALL -> R.string.results_all
        ResultsFilter.WORKS -> R.string.results_works
        ResultsFilter.TRACKS -> R.string.results_tracks
        ResultsFilter.ARTISTS -> R.string.results_artists
        ResultsFilter.PLAYLISTS -> R.string.results_playlists
    }

/** Nothing found: what was searched, where, and a way on (other words, or the other kinds of result). */
@Composable
private fun NoMatches(query: String, source: String, filter: ResultsFilter, padding: PaddingValues, onSearch: () -> Unit, onAll: () -> Unit) {
    val all = filter == ResultsFilter.ALL || filter == ResultsFilter.WORKS
    val (icon, title) = when (filter) {
        ResultsFilter.TRACKS -> EchoIcons.MusicNote to R.string.results_none_tracks
        ResultsFilter.ARTISTS -> EchoIcons.Person to R.string.results_none_artists
        ResultsFilter.PLAYLISTS -> EchoIcons.QueueMusic to R.string.results_none_playlists
        else -> EchoIcons.Search to R.string.results_no_matches_title
    }
    Box(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
        EmptyState(
            icon, stringResource(title),
            if (filter == ResultsFilter.PLAYLISTS) stringResource(R.string.results_none_playlists_body, query)
            else stringResource(R.string.results_no_matches_body, source, query),
            Modifier.testTag("state:nomatches"),
            action = if (all) EmptyStateAction(stringResource(R.string.results_change_search), EchoIcons.Search, onSearch, ButtonStyle.Tonal)
            else EmptyStateAction(stringResource(R.string.results_show_all), null, onAll, ButtonStyle.Tonal),
        )
    }
}

private val FullWidth: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }

/** Rows inside the grid reach the screen's edges: they bring their own margin. */
@Composable
private fun Edge(content: @Composable () -> Unit) = Box(
    Modifier.layout { measurable, constraints ->
        val extra = EchoSpacing.screenMargin.roundToPx() * 2
        val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = constraints.maxWidth + extra))
        layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
    },
) { content() }

/** [header], then every work found so far; the next page is asked for before the end is reached. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WorkGrid(
    found: AsmrSearchResults,
    state: AsmrResultsUiState,
    padding: PaddingValues,
    onWork: (String) -> Unit,
    onMore: () -> Unit,
    onRetryMore: () -> Unit,
    header: LazyGridScope.() -> Unit,
) {
    val grid = rememberLazyGridState()
    LaunchedEffect(grid, found.works.size, found.hasMore) {
        snapshotFlow { grid.layoutInfo.let { (it.visibleItemsInfo.lastOrNull()?.index ?: 0) >= it.totalItemsCount - LOAD_AHEAD } }
            .collect { near -> if (near && found.hasMore) onMore() }
    }
    CoverGrid(
        columns = 2,
        state = grid,
        contentPadding = PaddingValues(
            start = EchoSpacing.screenMargin, end = EchoSpacing.screenMargin, top = EchoSpacing.s, bottom = padding.calculateBottomPadding(),
        ),
    ) {
        header()
        items(found.works, key = { it.id }) { w ->
            CoverCard(
                w.title, w.circle.ifEmpty { w.voiceActors.joinToString(", ") }.ifEmpty { null }, w.coverUrl, { onWork(w.id) },
                width = Dp.Unspecified, sharedKey = CoverKeys.work(w.id),
            )
        }
        if (found.hasMore) {
            item(span = FullWidth) {
                Box(Modifier.fillMaxWidth().padding(EchoSpacing.l), contentAlignment = Alignment.Center) {
                    if (state.moreFailed) EchoButton(stringResource(R.string.state_try_again), onRetryMore, style = ButtonStyle.Tonal, icon = EchoIcons.Refresh)
                    else ContainedLoadingIndicator()
                }
            }
        }
    }
}

/** Cards left below the screen when the next page is asked for. */
private const val LOAD_AHEAD = 6

@Composable
private fun TrackList(r: AsmrSearchResults, playing: String?, onTrack: (Int) -> Unit) {
    SegmentedList {
        r.tracks.forEachIndexed { i, t ->
            item {
                val open = LocalTrackActions.current
                TrackRow(t.title, t.artist, formatDuration(t.durationMs), t.coverUrl, t.id == playing, { onTrack(i) }, { open(t, emptyList()) })
            }
        }
    }
}

@Composable
private fun ArtistList(artists: List<Artist>, onArtist: (String) -> Unit) {
    SegmentedList {
        artists.forEach { a ->
            item {
                SegmentedListItem(
                    headline = a.name,
                    supporting = pluralStringResource(R.plurals.results_works_found, a.workCount, a.workCount),
                    onClick = { onArtist(a.id) },
                    leading = { ArtistImage(a.imageUrl, Modifier.size(EchoSizes.minTouchTarget)) },
                )
            }
        }
    }
}

@Composable
private fun PlaylistList(playlists: List<Playlist>, onPlaylist: (Long) -> Unit) {
    SegmentedList {
        playlists.forEach { p ->
            item {
                SegmentedListItem(
                    headline = p.name,
                    supporting = pluralStringResource(R.plurals.results_tracks_count, p.trackCount, p.trackCount),
                    onClick = { onPlaylist(p.id) },
                    leading = { Icon(painterResource(EchoIcons.QueueMusic), null) },
                )
            }
        }
    }
}

@EchoScreenPreviews
@Composable
private fun AsmrResultsScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        AsmrResultsScreen(
            state = AsmrResultsUiState(
                query = "rain",
                results = Load.Content(
                    AsmrSearchResults(
                        works = FakeCatalog.works.take(4),
                        artists = FakeCatalog.artists.take(4),
                        tracks = FakeCatalog.works.flatMap { it.tracks }.filter { it.title.contains("Rain") }.take(2),
                    ),
                ),
            ),
            source = "asmr.one", sectionIcon = EchoIcons.MusicNote, profileInitial = "P", contentPadding = PaddingValues(),
            onSearch = {}, onSwitchSource = {}, onProfile = {}, onFilter = {}, onWork = {}, onArtist = {}, onPlaylist = {}, onTrack = {}, onRetry = {},
        )
    }
}

