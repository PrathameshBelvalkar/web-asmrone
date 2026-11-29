package app.echo.android.feature.asmr.feed

import app.echo.designsystem.component.echo.CoverKeys
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Surface
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.echo.android.R
import app.echo.android.navigation.Route
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.LoadContent
import app.echo.android.ui.echoViewModel
import app.echo.data.fake.FakeCatalog
import app.echo.android.feature.asmr.home.title
import app.echo.data.model.AsmrFeedKind
import app.echo.data.model.FeedPeriod
import app.echo.data.model.Work
import app.echo.data.repository.AsmrRepository
import app.echo.data.repository.Load
import app.echo.designsystem.component.echo.CoverCard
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AsmrFeedUiState(
    val kind: AsmrFeedKind,
    /** Null: this source's lists have no periods. */
    val period: FeedPeriod? = null,
    val works: Load<List<Work>> = Load.Loading,
    val total: Int? = null,
    val hasMore: Boolean = false,
)

class AsmrFeedViewModel(private val kind: AsmrFeedKind, private val asmr: AsmrRepository) : ViewModel() {
    private val _state = MutableStateFlow(AsmrFeedUiState(kind, period = FeedPeriod.WEEK.takeIf { asmr.feedHasPeriods }))
    val state: StateFlow<AsmrFeedUiState> = _state
    private var page = 0
    private var job: Job? = null

    init { retry() }

    fun setPeriod(p: FeedPeriod) {
        _state.update { it.copy(period = p, works = Load.Loading) }
        retry()
    }

    fun retry() {
        page = 0
        _state.update { it.copy(works = Load.Loading, hasMore = false) }
        load()
    }

    /** The end of the list came into view. */
    fun loadMore() {
        if (_state.value.hasMore && job?.isActive != true) load()
    }

    private fun load() {
        job?.cancel()
        job = viewModelScope.launch {
            val next = page + 1
            val result = asmr.feed(kind, _state.value.period ?: FeedPeriod.ALL, next).first { it !is Load.Loading }
            // A page of works already shown: on to the next.
            if (result is Load.Empty && _state.value.hasMore) {
                page = next
                return@launch load()
            }
            _state.update { s ->
                val shown = (s.works as? Load.Content)?.value.orEmpty()
                when (result) {
                    is Load.Content -> {
                        page = next
                        val items = shown + result.value.items
                        s.copy(works = if (items.isEmpty()) Load.Empty else Load.Content(items), total = result.value.total, hasMore = result.value.hasMore)
                    }
                    is Load.Error -> if (shown.isEmpty()) s.copy(works = Load.Error(result.kind)) else s.copy(hasMore = false)
                    else -> s.copy(works = if (shown.isEmpty()) Load.Empty else s.works, hasMore = false)
                }
            }
        }
    }
}

@Composable
fun AsmrFeedRoute(tab: Int, shell: ShellActions, sourceName: String, contentPadding: PaddingValues) {
    val kind = AsmrFeedKind.entries[(tab - 1).coerceIn(AsmrFeedKind.entries.indices)]
    val vm = echoViewModel(key = "feed:$sourceName:$kind") { AsmrFeedViewModel(kind, it.asmr) }
    val state by vm.state.collectAsStateWithLifecycle()
    AsmrFeedScreen(
        state = state, sourceName = sourceName, contentPadding = contentPadding,
        onBack = shell::back, onSearch = { shell.open(Route.AsmrSearch) },
        onPeriod = vm::setPeriod, onWork = { shell.open(Route.Work(it)) }, onRetry = vm::retry, onMore = vm::loadMore,
    )
}

/** Cards left below the screen when the next page is asked for. */
private const val LOAD_AHEAD = 6

/** Figma 1.4 Feed (35:404): one of the source's lists, with a time range where it has one, in a 2-column grid. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AsmrFeedScreen(
    state: AsmrFeedUiState,
    sourceName: String,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onPeriod: (FeedPeriod) -> Unit,
    onWork: (String) -> Unit,
    onRetry: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Column(modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection).testTag("screen:1.4")) {
        EchoFlexibleAppBar(
            title = stringResource(state.kind.title),
            subtitle = state.total?.let { stringResource(R.string.asmr_feed_subtitle, sourceName, it) } ?: sourceName,
            onBack = onBack,
            scrollBehavior = scroll,
        ) { EchoIconButton(EchoIcons.Search, stringResource(R.string.nav_search), onSearch) }
        state.period?.let { period ->
            ConnectedButtonGroup(
                options = listOf(R.string.feed_today, R.string.feed_week, R.string.feed_month, R.string.feed_all).map { ConnectedOption(stringResource(it)) },
                selected = period.ordinal,
                onSelect = { onPeriod(FeedPeriod.entries[it]) },
                modifier = Modifier.padding(horizontal = EchoSpacing.screenMargin, vertical = EchoSpacing.s),
            )
        }
        LoadContent(state.works, onRetry, contentPadding = contentPadding) { works ->
            val grid = rememberLazyGridState()
            // Ahead of the end, so scrolling doesn't stop.
            LaunchedEffect(grid, works.size) {
                snapshotFlow { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= works.size - LOAD_AHEAD }
                    .collect { near -> if (near) onMore() }
            }
            CoverGrid(
                columns = 2,
                state = grid,
                contentPadding = PaddingValues(
                    start = EchoSpacing.screenMargin, end = EchoSpacing.screenMargin, top = EchoSpacing.m,
                    bottom = contentPadding.calculateBottomPadding() + EchoSpacing.l,
                ),
            ) {
                items(works, key = { it.id }) { w -> CoverCard(w.title, w.circle.ifEmpty { w.voiceActors.joinToString(", ") }.ifEmpty { null }, w.coverUrl, { onWork(w.id) }, width = Dp.Unspecified, sharedKey = CoverKeys.work(w.id)) }
                if (state.hasMore) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(EchoSpacing.l), contentAlignment = Alignment.Center) { ContainedLoadingIndicator() }
                    }
                }
            }
        }
    }
}

@EchoScreenPreviews
@Composable
private fun AsmrFeedScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        AsmrFeedScreen(
            AsmrFeedUiState(AsmrFeedKind.POPULAR, FeedPeriod.WEEK, Load.Content(FakeCatalog.works), FakeCatalog.TOTAL_WORKS), "asmr.one",
            PaddingValues(), {}, {}, {}, {}, {}, {},
        )
    }
}
