package app.echo.android.feature.jav.genres

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.echo.designsystem.component.echo.EmptyState
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.theme.EchoShapes
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.echo.android.R
import app.echo.android.feature.jav.JavHeader
import app.echo.android.feature.jav.JavTab
import app.echo.android.feature.manga.LoadFallback
import app.echo.android.navigation.Route
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.echoViewModel
import app.echo.data.fake.FakeCatalog
import app.echo.data.model.GenreGroup
import app.echo.data.model.Source
import app.echo.data.repository.JavRepository
import app.echo.data.repository.Load
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoPreviewTheme
import app.echo.designsystem.preview.EchoPreviewThemes
import app.echo.designsystem.preview.EchoScreenPreviews
import app.echo.designsystem.theme.EchoTheme
import app.echo.designsystem.tokens.EchoSpacing
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class JavGenresViewModel(jav: JavRepository) : ViewModel() {
    val groups: StateFlow<Load<List<GenreGroup>>> =
        jav.genreGroups().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Load.Loading)
}

@Composable
fun JavGenresRoute(shell: ShellActions, source: Source, contentPadding: PaddingValues) {
    // Try again builds a fresh ViewModel, which loads again.
    var attempt by rememberSaveable { mutableIntStateOf(0) }
    val vm = echoViewModel(key = "genres-$attempt") { JavGenresViewModel(it.jav) }
    val groups by vm.groups.collectAsStateWithLifecycle()
    JavGenresScreen(
        onRetry = { attempt++ },
        groups = groups,
        header = { JavHeader(JavTab.GENRES, shell, source) },
        contentPadding = contentPadding,
        onGenre = { shell.open(Route.MovieList(it)) },
    )
}

/** The genre groups whose genres show as big colour tiles (the site's "Top Genres"). */
private fun GenreGroup.isTop() = name.startsWith("Top", ignoreCase = true)

/**
 * 3.10 Genres, browse style: a field that filters the genres, the top genres as big colour tiles, then every group as
 * two columns of tonal tiles under a header that stays at the top while its group scrolls. A tile opens its 3.5 list.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun JavGenresScreen(
    groups: Load<List<GenreGroup>>,
    header: @Composable () -> Unit,
    contentPadding: PaddingValues,
    onGenre: (String) -> Unit,
    onRetry: () -> Unit = {},
    initialFilter: String = "",
) {
    var filter by rememberSaveable { mutableStateOf(initialFilter) }
    Column(Modifier.fillMaxSize().testTag("screen:3.10")) {
        header()
        if (groups !is Load.Content) {
            LoadFallback(groups, onRetry = onRetry)
            return@Column
        }
        FilterField(filter, { filter = it })
        val q = filter.trim()
        val shown = groups.value.map { g -> g.copy(genres = g.genres.filter { q.isEmpty() || it.name.contains(q, ignoreCase = true) }) }
            .filter { it.genres.isNotEmpty() }
        if (shown.isEmpty()) {
            EmptyState(EchoIcons.Search, stringResource(R.string.jav_genres_none, q), stringResource(R.string.jav_genres_none_body), Modifier.padding(top = EchoSpacing.xxl))
            return@Column
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(
                start = EchoSpacing.screenMargin, end = EchoSpacing.screenMargin,
                bottom = contentPadding.calculateBottomPadding() + EchoSpacing.l,
            ),
            horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s),
            verticalArrangement = Arrangement.spacedBy(EchoSpacing.s),
        ) {
            shown.forEachIndexed { g, group ->
                stickyHeader(key = "h-${group.name}") { GroupHeader(group) }
                itemsIndexed(group.genres, key = { _, it -> "${group.name}/${it.id}" }) { i, genre ->
                    if (group.isTop()) TopTile(genre.name, i) { onGenre(genre.id) } else GenreTile(genre.name, g) { onGenre(genre.id) }
                }
            }
        }
    }
}

/** The filter field: a pill with a search icon and, once something is typed, a clear button. */
@Composable
private fun FilterField(value: String, onChange: (String) -> Unit) {
    TextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        placeholder = { Text(stringResource(R.string.jav_genres_filter)) },
        leadingIcon = { Icon(painterResource(EchoIcons.Search), null) },
        trailingIcon = if (value.isNotEmpty()) {
            { EchoIconButton(EchoIcons.Close, stringResource(R.string.jav_clear), { onChange("") }) }
        } else {
            null
        },
        shape = EchoShapes.Full,
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.screenMargin, vertical = EchoSpacing.s),
    )
}

/** "THEME · 34" on the page's background, so the tiles slide under it. */
@Composable
private fun GroupHeader(group: GenreGroup) = Row(
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(top = EchoSpacing.m, bottom = EchoSpacing.xs),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(
        group.name.uppercase(),
        style = MaterialTheme.typography.labelLargeEmphasized,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.weight(1f),
    )
    Text(
        pluralStringResource(R.plurals.jav_genre_count, group.genres.size, group.genres.size),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The theme's container colours, in turn: tiles next to each other never share one. */
@Composable
private fun tileColors(index: Int): Pair<Color, Color> {
    val c = MaterialTheme.colorScheme
    return when (index % 3) {
        0 -> c.primaryContainer to c.onPrimaryContainer
        1 -> c.tertiaryContainer to c.onTertiaryContainer
        else -> c.secondaryContainer to c.onSecondaryContainer
    }
}

/** A top genre: an 88 dp colour tile, its name at the bottom and its initial, large and faint, in the corner. */
@Composable
private fun TopTile(name: String, index: Int, onClick: () -> Unit) {
    // Three colours over two columns: neighbours differ across and down.
    val (container, content) = tileColors(index)
    Surface(onClick = onClick, shape = MaterialTheme.shapes.extraLarge, color = container, contentColor = content, modifier = Modifier.height(88.dp)) {
        Box(Modifier.fillMaxSize()) {
            Text(
                name.take(1).uppercase(),
                style = MaterialTheme.typography.displayLargeEmphasized,
                color = content.copy(alpha = 0.16f),
                modifier = Modifier.align(Alignment.TopEnd).padding(end = EchoSpacing.m).offset(y = (-6).dp).rotate(12f),
            )
            Text(
                name,
                style = MaterialTheme.typography.titleMediumEmphasized,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(EchoSpacing.m),
            )
        }
    }
}

/** A genre: a 56 dp tonal tile with a dot in its group's colour. */
@Composable
private fun GenreTile(name: String, group: Int, onClick: () -> Unit) {
    val (accent, _) = tileColors(group)
    Surface(onClick = onClick, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.height(56.dp)) {
        Row(Modifier.padding(horizontal = EchoSpacing.m), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(EchoShapes.Full).background(accent))
            Text(
                name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = EchoSpacing.s + EchoSpacing.xxs),
            )
        }
    }
}

@EchoScreenPreviews
@Composable
private fun JavGenresScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        JavGenresScreen(
            groups = Load.Content(listOf(GenreGroup("Top Genres", FakeCatalog.genres.take(6))) + FakeCatalog.genreGroups),
            header = { JavHeader(JavTab.GENRES, "javdatabase", EchoIcons.Movie, "P", {}, {}, {}, {}) },
            contentPadding = PaddingValues(), onGenre = {},
        )
    }
}
