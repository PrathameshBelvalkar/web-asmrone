package app.echo.android.feature.jav.idols

import androidx.compose.runtime.mutableIntStateOf
import android.content.Intent
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import app.echo.data.repository.SettingsRepository
import app.echo.android.feature.jav.bleed
import app.echo.android.ui.LoadMoreAtEnd
import app.echo.android.ui.MoreIndicator
import app.echo.android.ui.PagedItems
import app.echo.android.ui.PagedLoader
import app.echo.data.model.IdolFacet
import app.echo.data.model.IdolFilter
import app.echo.data.model.IdolOrder
import app.echo.data.model.IdolProfile
import app.echo.data.model.Paged
import app.echo.designsystem.component.echo.IdolCard
import app.echo.designsystem.component.m3e.CoverRow
import app.echo.designsystem.component.m3e.EchoRangeSlider
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.map
import app.echo.android.feature.jav.fullWidth
import app.echo.android.feature.jav.gridPadding
import app.echo.android.feature.manga.LoadFallback
import app.echo.android.navigation.Route
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.echoViewModel
import app.echo.data.fake.FakeCatalog
import app.echo.data.model.Idol
import app.echo.data.model.Movie
import app.echo.data.model.Source
import app.echo.data.repository.JavRepository
import app.echo.data.repository.Load
import app.echo.designsystem.component.echo.CoverImage
import app.echo.designsystem.component.echo.IdolPortraitCard
import app.echo.designsystem.component.echo.ShelfHeader
import app.echo.designsystem.component.m3e.ButtonStyle
import app.echo.designsystem.component.m3e.ChipRow
import app.echo.designsystem.component.m3e.ChipSpec
import app.echo.designsystem.component.m3e.ComponentSize
import app.echo.designsystem.component.m3e.CoverGrid
import app.echo.designsystem.component.m3e.EchoButton
import app.echo.designsystem.component.m3e.EchoButtonGroup
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.component.m3e.EchoSheet
import app.echo.designsystem.component.m3e.IconButtonStyle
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

// 3.8 Idols ----------------------------------------------------------------------------------------------------------

/** The debut-year slider's ends: the first debuts the source lists, and this year. */
const val FIRST_DEBUT_YEAR = 1990
val LAST_DEBUT_YEAR: Int get() = java.time.LocalDate.now().year

data class JavIdolsUiState(val filter: IdolFilter = IdolFilter(), val idols: PagedItems<Idol> = PagedItems())

class JavIdolsViewModel(jav: JavRepository) : ViewModel() {
    private val filter = MutableStateFlow(IdolFilter())
    private val loader = PagedLoader(viewModelScope, Idol::id) { page -> jav.idols(filter.value, page) }

    val state: StateFlow<JavIdolsUiState> = combine(filter, loader.state) { f, idols -> JavIdolsUiState(f, idols) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JavIdolsUiState())

    init { loader.restart() }

    fun setFilter(value: IdolFilter) {
        if (value == filter.value) return
        filter.value = value
        loader.restart()
    }

    fun retry() = loader.restart()
    fun more() = loader.more()
    fun retryMore() = loader.retryMore()
}

@Composable
fun JavIdolsRoute(shell: ShellActions, source: Source, contentPadding: PaddingValues) {
    val vm = echoViewModel(key = "idols") { JavIdolsViewModel(it.jav) }
    val state by vm.state.collectAsStateWithLifecycle()
    JavIdolsScreen(
        state = state,
        header = { action -> JavHeader(JavTab.IDOLS, shell, source, action) },
        contentPadding = contentPadding,
        onFilter = vm::setFilter,
        onIdol = { shell.open(Route.Idol(it)) },
        onRetry = vm::retry,
        onMore = vm::more,
        onRetryMore = vm::retryMore,
    )
}

@Composable
private fun IdolOrder.label(): String = stringResource(
    when (this) {
        IdolOrder.NEWEST_DEBUT -> R.string.jav_sort_newest_debut
        IdolOrder.NAME -> R.string.jav_sort_name
        IdolOrder.TOP_RATED -> R.string.jav_top_rated
        IdolOrder.MOST_FAVORITED -> R.string.jav_most_favorited
        IdolOrder.RECENTLY_ADDED -> R.string.jav_sort_recently_added
    },
)

@Composable
private fun IdolFacet.label(): String = stringResource(
    when (this) {
        IdolFacet.CONTENT_TYPE -> R.string.jav_facet_content_type
        IdolFacet.AGE_GROUP -> R.string.jav_facet_age_group
        IdolFacet.CUP_SIZE -> R.string.jav_facet_cup_size
        IdolFacet.BODY_TYPE -> R.string.jav_facet_body_type
        IdolFacet.HAIR_LENGTH -> R.string.jav_facet_hair_length
        IdolFacet.HAIR_COLOR -> R.string.jav_facet_hair_color
    },
)

/** A facet value as a chip says it: `big-tits` → "Big tits", cup `g` → "G cup". */
@Composable
private fun IdolFacet.valueLabel(value: String): String =
    if (this == IdolFacet.CUP_SIZE) stringResource(R.string.jav_cup_value, value.uppercase())
    else FACET_NAMES[value] ?: value.replace('-', ' ').replaceFirstChar { it.uppercase() }

/** Values that aren't just capitalised. */
private val FACET_NAMES = mapOf("milf" to "MILF")

/**
 * 3.8 Idols (like H.3): the Filters button (icon, with a count) at the end of the tab row; under the tabs, only the
 * filters that are on, as chips (× turns one off); then 3 columns of idols with their age. The sort, every facet and
 * the debut years are set in the sheet.
 */
@Composable
fun JavIdolsScreen(
    state: JavIdolsUiState,
    header: @Composable (action: @Composable () -> Unit) -> Unit,
    contentPadding: PaddingValues,
    onFilter: (IdolFilter) -> Unit,
    onIdol: (String) -> Unit,
    onRetry: () -> Unit = {},
    onMore: () -> Unit = {},
    onRetryMore: () -> Unit = {},
) {
    var sheet by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().testTag("screen:3.8")) {
        header { FiltersButton(state.filter.count) { sheet = true } }
        ActiveFilters(state.filter, onFilter)
        val grid = rememberLazyGridState()
        val idols = state.idols
        LoadMoreAtEnd(grid, idols.list.size, idols.hasMore, onMore)
        CoverGrid(columns = 3, modifier = Modifier.weight(1f), state = grid, contentPadding = gridPadding(contentPadding)) {
            when (val items = idols.items) {
                is Load.Content -> {
                    items(items.value, key = { it.id }) { idol ->
                        IdolPortraitCard(idol.name, idol.age?.let { stringResource(R.string.jav_age, it) }, idol.imageUrl, onClick = { onIdol(idol.id) })
                    }
                    if (idols.hasMore) fullWidth("more") { MoreIndicator(idols.moreFailed, onRetryMore) }
                }
                else -> fullWidth("state") { LoadFallback(items, onRetry = onRetry) }
            }
        }
    }
    if (sheet) {
        FiltersSheet(state.filter, onApply = { onFilter(it); sheet = false }, onDismiss = { sheet = false })
    }
}

/** The tab row's Filters button: an icon, with how many filters are on. */
@Composable
private fun FiltersButton(count: Int, onOpen: () -> Unit) {
    BadgedBox(badge = { if (count > 0) Badge(Modifier.offset(x = (-6).dp, y = 6.dp)) { Text(count.toString()) } }) {
        EchoIconButton(EchoIcons.Tune, stringResource(R.string.jav_filters), onOpen, style = if (count > 0) IconButtonStyle.Tonal else IconButtonStyle.Standard)
    }
}

/** The filters that are on, as input chips; × turns one off. Nothing shows when every filter is at its default. */
@Composable
private fun ActiveFilters(filter: IdolFilter, onFilter: (IdolFilter) -> Unit) {
    val chips = buildList {
        if (filter.order != IdolOrder.NEWEST_DEBUT) add(filter.order.label() to filter.copy(order = IdolOrder.NEWEST_DEBUT))
        filter.facets.forEach { (facet, values) ->
            values.forEach { v ->
                val rest = values - v
                add(facet.valueLabel(v) to filter.copy(facets = if (rest.isEmpty()) filter.facets - facet else filter.facets + (facet to rest)))
            }
        }
        filter.debutYears?.let { add(stringResource(R.string.jav_debut_years, it.first, it.last) to filter.copy(debutYears = null)) }
    }
    if (chips.isEmpty()) return
    LazyRow(
        contentPadding = PaddingValues(horizontal = EchoSpacing.screenMargin, vertical = EchoSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(chips, key = { it.first }) { (label, without) ->
            InputChip(
                selected = false,
                onClick = { onFilter(without) },
                label = { Text(label) },
                trailingIcon = { Icon(painterResource(EchoIcons.Close), null, Modifier.size(InputChipDefaults.IconSize)) },
            )
        }
    }
}

/** The filters sheet: sort, the source's six facets (any of each facet's values) and the debut years. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FiltersSheet(current: IdolFilter, onApply: (IdolFilter) -> Unit, onDismiss: () -> Unit) {
    var draft by remember { mutableStateOf(current) }
    EchoSheet(onDismiss = onDismiss) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = EchoSpacing.m), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.jav_filters), style = MaterialTheme.typography.titleLargeEmphasized, modifier = Modifier.weight(1f))
            EchoButton(stringResource(R.string.jav_reset), { draft = IdolFilter() }, style = ButtonStyle.Text)
        }
        // The filters scroll; Cancel · Show stay pinned under them.
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(EchoSpacing.xs),
        ) {
            GroupLabel(stringResource(R.string.jav_sort_by))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s)) {
                IdolOrder.entries.forEach { order -> Choice(order.label(), draft.order == order) { draft = draft.copy(order = order) } }
            }
            IdolFacet.entries.forEach { facet ->
                GroupLabel(facet.label())
                val on = draft.facets[facet].orEmpty()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s)) {
                    facet.values.forEach { v ->
                        Choice(facet.valueLabel(v), v in on) {
                            val next = if (v in on) on - v else on + v
                            draft = draft.copy(facets = if (next.isEmpty()) draft.facets - facet else draft.facets + (facet to next))
                        }
                    }
                }
            }
            val first = FIRST_DEBUT_YEAR
            val last = LAST_DEBUT_YEAR
            val years = draft.debutYears ?: first..last
            GroupLabel(stringResource(R.string.jav_debut_years, years.first, years.last))
            EchoRangeSlider(
                value = years.first.toFloat()..years.last.toFloat(),
                onValueChange = { r ->
                    // The whole range means no limit.
                    val picked = r.start.toInt()..r.endInclusive.toInt()
                    draft = draft.copy(debutYears = picked.takeIf { it != first..last })
                },
                valueRange = first.toFloat()..last.toFloat(),
                steps = last - first - 1,
            )
        }
        EchoButtonGroup(Modifier.padding(vertical = EchoSpacing.l)) {
            EchoButton(stringResource(android.R.string.cancel), onDismiss, Modifier.weight(1f), ButtonStyle.Outlined, ComponentSize.M)
            EchoButton(stringResource(R.string.jav_show_idols), { onApply(draft) }, Modifier.weight(1f), size = ComponentSize.M)
        }
    }
}

@Composable
private fun GroupLabel(text: String) = Text(
    text.uppercase(),
    style = MaterialTheme.typography.labelMediumEmphasized,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(top = EchoSpacing.m, bottom = EchoSpacing.xxs),
)

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) = FilterChip(
    selected = selected,
    onClick = onClick,
    label = { Text(label) },
    leadingIcon = if (selected) {
        { Icon(painterResource(EchoIcons.Check), null, Modifier.size(FilterChipDefaults.IconSize)) }
    } else {
        null
    },
)

// 3.9 Idol page ------------------------------------------------------------------------------------------------------

/** 3.9: the profile (from the first page) and her movies; [solo]: only those where she is the one actress. */
data class JavIdolUiState(val profile: Load<IdolProfile> = Load.Loading, val solo: Boolean = false, val movies: PagedItems<Movie> = PagedItems())

class JavIdolViewModel(id: String, jav: JavRepository, settings: SettingsRepository) : ViewModel() {
    private val solo = MutableStateFlow(false)
    private val profile = MutableStateFlow<Load<IdolProfile>>(Load.Loading)
    private val loader = PagedLoader(viewModelScope, Movie::id) { page ->
        jav.idol(id, solo.value, page).map { load ->
            when (load) {
                is Load.Content -> {
                    if (page == 1) profile.value = load
                    Load.Content(load.value.movies)
                }
                is Load.Error -> {
                    if (page == 1 && profile.value !is Load.Content) profile.value = load
                    load
                }
                Load.Empty -> {
                    if (page == 1 && profile.value !is Load.Content) profile.value = Load.Empty
                    Load.Empty
                }
                Load.Loading -> Load.Loading
            }
        }
    }

    val state: StateFlow<JavIdolUiState> = combine(profile, solo, settings.hideUpcoming(), loader.state) { p, s, hide, movies ->
        JavIdolUiState(p, s, movies.withoutUpcoming(hide))
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JavIdolUiState())

    init { loader.restart() }

    fun setSolo(value: Boolean) {
        if (value == solo.value) return
        solo.value = value
        loader.restart()
    }

    fun retry() {
        profile.value = Load.Loading
        loader.restart()
    }

    fun more() = loader.more()
    fun retryMore() = loader.retryMore()
}

private const val IDOLS_URL = "https://www.javdatabase.com/idols/"

@Composable
fun JavIdolRoute(id: String, shell: ShellActions, contentPadding: PaddingValues) {
    val vm = echoViewModel(key = "idol-$id") { JavIdolViewModel(id, it.jav, it.settings) }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    JavIdolScreen(
        state = state,
        contentPadding = contentPadding,
        onBack = shell::back,
        onShare = { idol ->
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${idol.name}\n$IDOLS_URL${idol.id}/")
            context.startActivity(Intent.createChooser(send, null))
        },
        onOpenSite = { uri.openUri("$IDOLS_URL$id/") },
        onSolo = vm::setSolo,
        onMovie = { shell.open(Route.Movie(it)) },
        onIdol = { shell.open(Route.Idol(it)) },
        onRetry = vm::retry,
        onMore = vm::more,
        onRetryMore = vm::retryMore,
    )
}

/** 3.9 Idol page: photo, name and profile facts, Follow, related idols, All · Only her, then her movies. */
@Composable
fun JavIdolScreen(
    state: JavIdolUiState,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onShare: (Idol) -> Unit,
    onOpenSite: () -> Unit,
    onSolo: (Boolean) -> Unit,
    onMovie: (String) -> Unit,
    onIdol: (String) -> Unit,
    onRetry: () -> Unit = {},
    onMore: () -> Unit = {},
    onRetryMore: () -> Unit = {},
) {
    var following by rememberSaveable { mutableStateOf(false) }
    val profile = (state.profile as? Load.Content)?.value
    Column(Modifier.fillMaxSize().statusBarsPadding().testTag("screen:3.9")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            EchoIconButton(EchoIcons.ArrowBack, stringResource(app.echo.designsystem.R.string.echo_cd_back), onBack)
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            if (profile != null) EchoIconButton(EchoIcons.Share, stringResource(R.string.jav_share), { onShare(profile.idol) })
            EchoIconButton(EchoIcons.OpenInNew, stringResource(R.string.jav_open_site), onOpenSite)
        }
        if (profile == null) {
            LoadFallback(state.profile, onRetry = onRetry)
            return@Column
        }
        PagedMovieGrid(
            state.movies, contentPadding, onMovie, onMore, onRetryMore, onRetry,
            top = {
                fullWidth("head") { Head(profile) }
                fullWidth("follow") {
                    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth()) {
                        EchoButton(
                        stringResource(if (following) R.string.jav_following else R.string.jav_follow), { following = !following },
                        style = if (following) ButtonStyle.Tonal else ButtonStyle.Filled,
                            icon = if (following) EchoIcons.Check else EchoIcons.Add,
                        )
                    }
                }
                fullWidth("facts") { Facts(profile) }
                profile.bio?.let { bio ->
                    fullWidth("bio") { Text(bio, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                if (profile.related.isNotEmpty()) {
                    fullWidth("related-head") { ShelfHeader(stringResource(R.string.jav_related), Modifier.bleed()) }
                    fullWidth("related") {
                        CoverRow(profile.related.size, Modifier.bleed()) { i ->
                            val idol = profile.related[i]
                            IdolCard(idol.name, null, idol.imageUrl, { onIdol(idol.id) }, width = 80.dp)
                        }
                    }
                }
                fullWidth("filter") {
                    ChipRow(
                        chips = listOf(ChipSpec(stringResource(R.string.jav_all)), ChipSpec(stringResource(R.string.jav_only_her), EchoIcons.PersonFilled)),
                        onClick = { onSolo(it == 1) },
                        selected = setOf(if (state.solo) 1 else 0),
                        modifier = Modifier.bleed(),
                    )
                }
            },
        )
    }
}

/** The photo, the name (36 sp), the Japanese name and "Age 26 · 126 movies". */
@Composable
private fun Head(profile: IdolProfile) {
    val idol = profile.idol
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EchoSpacing.l)) {
        val shape = MaterialTheme.shapes.extraLarge
        CoverImage(
            profile.photoFullUrl ?: idol.imageUrl, null,
            Modifier.size(88.dp, 112.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
            shape = shape,
        )
        Column(verticalArrangement = Arrangement.spacedBy(EchoSpacing.xs)) {
            Text(idol.name, style = MaterialTheme.typography.displaySmallEmphasized.copy(fontSize = 36.sp, lineHeight = 44.sp))
            profile.nameJapanese?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            val count = listOfNotNull(profile.censoredCount, profile.uncensoredCount).takeIf { it.isNotEmpty() }?.sum()
            val meta = listOfNotNull(
                idol.age?.let { stringResource(R.string.jav_age, it) },
                count?.let { androidx.compose.ui.res.pluralStringResource(R.plurals.jav_movies, it, app.echo.android.feature.manga.formatCount(it)) },
            ).joinToString(" · ")
            if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The profile facts the source has: born, debut, height, measurements, cup, blood type, birthplace, hair. */
@Composable
private fun Facts(profile: IdolProfile) {
    val rows = listOfNotNull(
        profile.born?.let { R.string.jav_born to it },
        profile.debut?.let { R.string.jav_debut to it },
        profile.heightCm?.let { R.string.jav_height to stringResource(R.string.jav_height_value, it) },
        profile.measurements?.let { R.string.jav_measurements to it },
        profile.cup?.let { R.string.jav_cup to it },
        profile.blood?.let { R.string.jav_blood to it },
        profile.birthplace?.let { R.string.jav_birthplace to it },
        profile.hair.takeIf { it.isNotEmpty() }?.let { R.string.jav_hair to it.joinToString(", ") },
    )
    if (rows.isEmpty()) return
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(EchoSpacing.l), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { (label, value) ->
                Row(horizontalArrangement = Arrangement.spacedBy(EchoSpacing.m)) {
                    Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(width = 96.dp, height = 20.dp))
                    Text(value, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

// Previews -----------------------------------------------------------------------------------------------------------

@EchoScreenPreviews
@Composable
private fun JavIdolsScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        JavIdolsScreen(
            state = JavIdolsUiState(
                filter = IdolFilter(facets = mapOf(IdolFacet.CUP_SIZE to setOf("g"), IdolFacet.HAIR_LENGTH to setOf("long")), debutYears = 2020..2024),
                idols = loaded(FakeCatalog.idols),
            ),
            header = { action -> JavHeader(JavTab.IDOLS, "javdatabase", EchoIcons.Movie, "P", {}, {}, {}, {}, action) },
            contentPadding = PaddingValues(), onFilter = {}, onIdol = {},
        )
    }
}

@EchoScreenPreviews
@Composable
private fun JavIdolScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        val idol = FakeCatalog.idols.first()
        JavIdolScreen(
            state = JavIdolUiState(
                profile = Load.Content(
                    IdolProfile(
                        idol, nameJapanese = "水野あおい", born = "2000-04-12", debut = "2018-05", heightCm = 158, measurements = "B88 W58 H86",
                        cup = "G", birthplace = "Tokyo", censoredCount = 38, uncensoredCount = 2, related = FakeCatalog.idols.drop(1),
                    ),
                ),
                movies = loaded(FakeCatalog.movies.filter { !it.upcoming }.take(4)),
            ),
            contentPadding = PaddingValues(), onBack = {}, onShare = {}, onOpenSite = {}, onSolo = {}, onMovie = {}, onIdol = {},
        )
    }
}
