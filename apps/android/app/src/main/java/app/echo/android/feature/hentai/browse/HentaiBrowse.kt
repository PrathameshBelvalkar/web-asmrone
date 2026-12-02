package app.echo.android.feature.hentai.browse

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Spacer
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.echo.android.R
import app.echo.android.feature.hentai.HentaiHeader
import app.echo.android.feature.hentai.HentaiTab
import app.echo.android.feature.hentai.TitleCard
import app.echo.android.feature.hentai.openHentaiTab
import app.echo.android.feature.hentai.titleCount
import app.echo.android.feature.hentai.titles.TitleSort
import app.echo.android.feature.manga.LoadFallback
import app.echo.android.navigation.Route
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.echoViewModel
import app.echo.data.fake.FakeCatalog
import app.echo.data.model.HentaiTag
import app.echo.data.model.HentaiTitle
import app.echo.data.model.Shelf
import app.echo.data.model.Source
import app.echo.data.repository.HentaiRepository
import app.echo.data.repository.Load
import app.echo.designsystem.component.echo.CoverImage
import app.echo.designsystem.component.echo.ShelfHeader
import app.echo.designsystem.component.m3e.ChipRow
import app.echo.designsystem.component.m3e.ChipSpec
import app.echo.designsystem.component.m3e.CoverRow
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoPreviewTheme
import app.echo.designsystem.preview.EchoPreviewThemes
import app.echo.designsystem.preview.EchoScreenPreviews
import app.echo.designsystem.theme.EchoTheme
import app.echo.designsystem.tokens.EchoSpacing
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

// H.2 Browse ---------------------------------------------------------------------------------------------------------

data class HentaiBrowseUiState(
    val titles: List<HentaiTitle> = emptyList(),
    val tags: List<HentaiTag> = emptyList(),
    val loaded: Load<Unit> = Load.Loading,
)

class HentaiBrowseViewModel(hentai: HentaiRepository) : ViewModel() {
    val state: StateFlow<HentaiBrowseUiState> = combine(hentai.catalog(), hentai.tags()) { titles, tags ->
        HentaiBrowseUiState(
            (titles as? Load.Content)?.value.orEmpty(), (tags as? Load.Content)?.value.orEmpty(),
            if (titles is Load.Content) Load.Content(Unit) else titles as Load<Unit>,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HentaiBrowseUiState())
}

@Composable
fun HentaiBrowseRoute(shell: ShellActions, source: Source, contentPadding: PaddingValues) {
    // Try again builds a fresh ViewModel, which loads again.
    var attempt by rememberSaveable { mutableIntStateOf(0) }
    val vm = echoViewModel(key = "browse-$attempt") { HentaiBrowseViewModel(it.hentai) }
    val state by vm.state.collectAsStateWithLifecycle()
    HentaiBrowseScreen(
        onRetry = { attempt++ },
        state = state,
        header = { HentaiHeader(HentaiTab.BROWSE, shell, source) },
        contentPadding = contentPadding,
        onTrending = { shell.open(Route.HentaiTitles(sort = TitleSort.TRENDING.name)) },
        onSeasons = { shell.openHentaiTab(HentaiTab.BROWSE, HentaiTab.SEASONS) },
        onRandom = { state.titles.randomOrNull()?.let { shell.open(Route.HentaiTitle(it.id)) } },
        onAll = { shell.openHentaiTab(HentaiTab.BROWSE, HentaiTab.TITLES) },
        onTag = { shell.open(Route.HentaiTitles(tag = it)) },
    )
}

/**
 * Figma H.2 Browse (28:4852), as the web app lays it out: four big picture cards (Trending, Seasons, Random, All
 * titles; hanime's own art), then every tag as a picture card with its name in a 2-column grid (more on wide screens), A–Z. No tag groups and no
 * studios list (studios are still in H.4 Filters and on each title).
 */
@Composable
fun HentaiBrowseScreen(
    state: HentaiBrowseUiState,
    header: @Composable () -> Unit,
    contentPadding: PaddingValues,
    onTrending: () -> Unit,
    onSeasons: () -> Unit,
    onRandom: () -> Unit,
    onAll: () -> Unit,
    onTag: (String) -> Unit,
    onRetry: () -> Unit = {},
) {
    Column(Modifier.fillMaxSize().testTag("screen:H.2")) {
        header()
        if (state.loaded !is Load.Content) {
            LoadFallback(state.loaded, onRetry = onRetry)
            return@Column
        }
        val tags = state.tags.sortedBy { it.name.lowercase() }
        BoxWithConstraints(Modifier.weight(1f)) {
        // 2 columns on a phone, up to 8 on a big screen (Figma T · H.2: 6, B · H.2: 8).
        val columns = (maxWidth / TAG_MIN_WIDTH).toInt().coerceIn(TAG_COLUMNS, TAG_MAX_COLUMNS)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = EchoSpacing.m, bottom = contentPadding.calculateBottomPadding() + EchoSpacing.l),
            verticalArrangement = Arrangement.spacedBy(EchoSpacing.s),
        ) {
            item("entries") {
                Column(Modifier.padding(horizontal = EchoSpacing.screenMargin), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        EntryCard(ART_TRENDING, EchoIcons.TrendingUp, R.string.hentai_trending, stringResource(R.string.hentai_trending_body), onTrending, Modifier.weight(1f))
                        EntryCard(ART_SEASONS, EchoIcons.CalendarToday, R.string.hentai_tab_seasons, stringResource(R.string.hentai_seasons_body), onSeasons, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        EntryCard(ART_RANDOM, EchoIcons.Shuffle, R.string.hentai_random, stringResource(R.string.hentai_random_body), onRandom, Modifier.weight(1f))
                        EntryCard(ART_ALL, EchoIcons.GridView, R.string.hentai_tab_titles, titleCount(state.titles.size), onAll, Modifier.weight(1f))
                    }
                }
            }
            item("tags-head") { ShelfHeader(stringResource(R.string.hentai_categories)) }
            items(tags.chunked(columns), key = { "tags-" + it.first().name }) { row ->
                Row(Modifier.padding(horizontal = EchoSpacing.screenMargin), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { tag -> TagCard(tag, { onTag(tag.name) }, Modifier.weight(1f)) }
                    // Keep the last row's cards the same width as the others.
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        }
    }
}

private const val TAG_COLUMNS = 2
private const val TAG_MAX_COLUMNS = 8
private val TAG_MIN_WIDTH = 190.dp

/** hanime.tv's Browse art, as the web app uses it. */
private const val ART = "https://hanime-cdn.com/images"
private const val ART_TRENDING = "$ART/bg-trending.min.jpg"
private const val ART_SEASONS = "$ART/bg-seasons.min.jpg"
private const val ART_RANDOM = "$ART/bg-random.min.jpg"
private const val ART_ALL = "$ART/bg-images.min.jpg"

/** A big entry card: the picture behind a dark fade, then the icon, title and one line in white. */
@Composable
private fun EntryCard(image: String, @DrawableRes icon: Int, title: Int, body: String, onClick: () -> Unit, modifier: Modifier) {
    Box(
        modifier.height(ENTRY_HEIGHT).clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.BottomStart,
    ) {
        CoverImage(image, null, Modifier.matchParentSize(), shape = null)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.3f), Color.Black.copy(alpha = 0.85f)))))
        Column(Modifier.padding(EchoSpacing.l), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Icon(painterResource(icon), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(title), style = MaterialTheme.typography.titleMediumEmphasized, color = Color.White)
            Text(body, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.75f), maxLines = 1)
        }
    }
}

/** A tag card (4:5): the site's picture with a soft fade at the bottom and the tag's name. */
@Composable
private fun TagCard(tag: HentaiTag, onClick: () -> Unit, modifier: Modifier) {
    Box(
        modifier.aspectRatio(4f / 5f).clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.BottomStart,
    ) {
        CoverImage(tag.imageUrl, null, Modifier.matchParentSize(), shape = null)
        Box(
            Modifier.fillMaxWidth().fillMaxHeight(TAG_FADE)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f)))),
        )
        Text(
            tag.name.replaceFirstChar { it.titlecase() },
            style = MaterialTheme.typography.titleMediumEmphasized,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = EchoSpacing.m, vertical = EchoSpacing.m),
        )
    }
}

/** The fade covers the lower part of the picture, behind the name. */
private const val TAG_FADE = 0.45f

/** Web: 176 dp on a phone. */
private val ENTRY_HEIGHT = 176.dp

// H.5 Seasons --------------------------------------------------------------------------------------------------------

class HentaiSeasonsViewModel(hentai: HentaiRepository) : ViewModel() {
    val seasons: StateFlow<Load<List<Shelf<HentaiTitle>>>> =
        hentai.seasons().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Load.Loading)
}

@Composable
fun HentaiSeasonsRoute(shell: ShellActions, source: Source, contentPadding: PaddingValues) {
    // Try again builds a fresh ViewModel, which loads again.
    var attempt by rememberSaveable { mutableIntStateOf(0) }
    val vm = echoViewModel(key = "seasons-$attempt") { HentaiSeasonsViewModel(it.hentai) }
    val seasons by vm.seasons.collectAsStateWithLifecycle()
    HentaiSeasonsScreen(
        onRetry = { attempt++ },
        seasons = seasons,
        header = { HentaiHeader(HentaiTab.SEASONS, shell, source) },
        contentPadding = contentPadding,
        onSeason = { shell.open(Route.HentaiTitles(season = it)) },
        onTitle = { shell.open(Route.HentaiTitle(it)) },
    )
}

/** Figma H.5 Seasons (28:5451): a year chip row, then one shelf per season of that year. */
@Composable
fun HentaiSeasonsScreen(
    seasons: Load<List<Shelf<HentaiTitle>>>,
    header: @Composable () -> Unit,
    contentPadding: PaddingValues,
    onSeason: (String) -> Unit,
    onTitle: (String) -> Unit,
    onRetry: () -> Unit = {},
) {
    Column(Modifier.fillMaxSize().testTag("screen:H.5")) {
        header()
        if (seasons !is Load.Content) {
            LoadFallback(seasons, onRetry = onRetry)
            return@Column
        }
        val years = seasons.value.map { it.title.substringAfterLast(' ') }.distinct()
        var year by rememberSaveable { mutableStateOf(years.firstOrNull().orEmpty()) }
        ChipRow(
            chips = years.map { ChipSpec(it) }, onClick = { year = years[it] }, selected = setOf(years.indexOf(year)),
            modifier = Modifier.padding(vertical = EchoSpacing.xs),
        )
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + EchoSpacing.l),
            verticalArrangement = Arrangement.spacedBy(EchoSpacing.s),
        ) {
            items(seasons.value.filter { it.title.endsWith(year) }, key = { it.title }) { shelf ->
                Column {
                    ShelfHeader(stringResource(R.string.hentai_season_shelf, shelf.title, titleCount(shelf.items.size)), onClick = { onSeason(shelf.title) })
                    CoverRow(shelf.items.size) { i -> TitleCard(shelf.items[i], { onTitle(shelf.items[i].id) }) }
                }
            }
        }
    }
}

// Previews -----------------------------------------------------------------------------------------------------------

@EchoScreenPreviews
@Composable
private fun HentaiBrowseScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        HentaiBrowseScreen(
            state = HentaiBrowseUiState(FakeCatalog.hentaiTitles, FakeCatalog.hentaiTags, Load.Content(Unit)),
            header = { HentaiHeader(HentaiTab.BROWSE, "Hentai", EchoIcons.PlayArrow, "P", {}, {}, {}, {}) },
            contentPadding = PaddingValues(), onTrending = {}, onSeasons = {}, onRandom = {}, onAll = {}, onTag = {},
        )
    }
}
