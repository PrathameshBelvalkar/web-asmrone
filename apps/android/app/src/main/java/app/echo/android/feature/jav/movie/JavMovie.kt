package app.echo.android.feature.jav.movie

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.minimumInteractiveComponentSize
import app.echo.designsystem.component.echo.sharedCover
import app.echo.designsystem.component.echo.CoverKeys
import androidx.compose.runtime.mutableIntStateOf
import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.echo.android.R
import app.echo.android.feature.jav.cardMeta
import app.echo.android.feature.jav.cardCode
import app.echo.android.feature.jav.cardRatio
import app.echo.android.feature.jav.clock
import app.echo.android.feature.manga.LoadFallback
import app.echo.android.navigation.Route
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.echoViewModel
import app.echo.data.fake.FakeCatalog
import app.echo.data.model.Movie
import app.echo.data.model.Section
import app.echo.data.repository.JavRepository
import app.echo.data.repository.LibraryRepository
import app.echo.data.repository.Load
import app.echo.designsystem.component.echo.CoverImage
import app.echo.designsystem.component.echo.IdolCard
import app.echo.designsystem.component.echo.MovieCard
import app.echo.designsystem.component.echo.ShelfHeader
import app.echo.designsystem.component.m3e.ButtonStyle
import app.echo.designsystem.component.m3e.ChipRow
import app.echo.designsystem.component.m3e.ChipSpec
import app.echo.designsystem.component.m3e.ChipStyle
import app.echo.designsystem.component.m3e.ComponentSize
import app.echo.designsystem.component.m3e.CoverCarousel
import app.echo.designsystem.component.m3e.CoverRow
import app.echo.designsystem.component.m3e.EchoButton
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.component.m3e.EchoSmallAppBar
import app.echo.designsystem.component.m3e.EchoSplitButton
import app.echo.designsystem.component.m3e.IconButtonStyle
import app.echo.designsystem.component.m3e.SplitMenuItem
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
import kotlinx.coroutines.launch

/** 3.6: the movie (with its cast, genres and similar movies) and where it was left. */
data class JavMovieUiState(
    val movie: Load<Movie> = Load.Loading,
    /** Null: not started (or finished), so the button says Watch. */
    val resumeMs: Long? = null,
)

class JavMovieViewModel(id: String, jav: JavRepository, library: LibraryRepository) : ViewModel() {
    val state: StateFlow<JavMovieUiState> = combine(jav.movie(id), library.history(Section.JAV)) { movie, history ->
        JavMovieUiState(movie, history.firstOrNull { it.id == id && !it.finished }?.positionMs)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JavMovieUiState())
}

private const val SITE = "https://www.javdatabase.com"

/** The movie on the source: …/movies/savr-1268/ or …/uncensored/<slug>/. */
fun Movie.siteUrl(): String = "$SITE/${if (censored) "movies" else "uncensored"}/$slug/"

@Composable
fun JavMovieRoute(id: String, shell: ShellActions, contentPadding: PaddingValues) {
    // Try again builds a fresh ViewModel, which loads again.
    var attempt by rememberSaveable { mutableIntStateOf(0) }
    val vm = echoViewModel(key = "movie-$id-$attempt") { JavMovieViewModel(id, it.jav, it.library) }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    JavMovieScreen(
        onRetry = { attempt++ },
        state = state,
        contentPadding = contentPadding,
        onBack = shell::back,
        onShare = { m ->
            val name = listOf(m.code, m.title).filter { it.isNotBlank() }.joinToString(" · ")
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "$name\n${m.siteUrl()}")
            context.startActivity(Intent.createChooser(send, null))
        },
        onWatch = { fromStart -> shell.open(Route.JavTheater(id, fromStart)) },
        onTrailer = { shell.open(Route.JavTheater(id, trailer = true)) },
        onCopyCode = { code -> scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(code, code))) } },
        onList = { shell.open(Route.MovieList(it)) },
        onOpenSite = { m -> uri.openUri(m.siteUrl()) },
        onIdol = { shell.open(Route.Idol(it)) },
        onMovie = { shell.open(Route.Movie(it)) },
    )
}

/** Figma 3.6 Movie page (28:3867). */
@Composable
fun JavMovieScreen(
    state: JavMovieUiState,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onShare: (Movie) -> Unit,
    onWatch: (fromStart: Boolean) -> Unit,
    onTrailer: () -> Unit,
    onCopyCode: (String) -> Unit,
    /** A 3.5 list: `studio:<slug>`, `director:<slug>` or `genre:<slug>`. */
    onList: (String) -> Unit,
    onOpenSite: (Movie) -> Unit,
    onIdol: (String) -> Unit,
    onMovie: (String) -> Unit,
    onRetry: () -> Unit = {},
) {
    val movie = (state.movie as? Load.Content)?.value
    var menu by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().testTag("screen:3.6")) {
        EchoSmallAppBar(
            title = "",
            onBack = onBack,
            actions = {
                if (movie != null) {
                    EchoIconButton(EchoIcons.Share, stringResource(R.string.jav_share), { onShare(movie) })
                    Box {
                        EchoIconButton(EchoIcons.MoreVert, stringResource(app.echo.designsystem.R.string.echo_cd_more), { menu = true })
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.jav_open_site)) }, onClick = { menu = false; onOpenSite(movie) })
                            DropdownMenuItem(text = { Text(stringResource(R.string.jav_start_over)) }, onClick = { menu = false; onWatch(true) })
                        }
                    }
                }
            },
        )
        if (movie == null) {
            LoadFallback(state.movie, onRetry = onRetry)
            return@Column
        }
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + EchoSpacing.l),
            verticalArrangement = Arrangement.spacedBy(EchoSpacing.m),
        ) {
            item { Head(movie, if (movie.upcoming) null else ({ onWatch(false) })) }
            item {
                Text(
                    movie.title, style = MaterialTheme.typography.titleLargeEmphasized,
                    modifier = Modifier.padding(horizontal = EchoSpacing.screenMargin),
                )
            }
            item {
                // The DVD ID (copies) and the studio (opens its list), when the source has them.
                val chips = buildList {
                    if (movie.code.isNotBlank()) add(ChipSpec(movie.code, EchoIcons.ContentCopy) to { onCopyCode(movie.code) })
                    val studio = movie.studioId
                    if (movie.studio.isNotBlank() && studio != null) add(ChipSpec(movie.studio, EchoIcons.OpenInNew) to { onList(studio) })
                }
                if (chips.isNotEmpty()) ChipRow(chips.map { it.first }, onClick = { chips[it].second() }, style = ChipStyle.Assist)
            }
            item { Actions(state.resumeMs, canWatch = !movie.upcoming, trailer = movie.trailerUrl != null, onWatch, onTrailer) }
            item { Details(movie, onList) { onOpenSite(movie) } }
            if (movie.cast.isNotEmpty()) {
                item { ShelfHeader(stringResource(R.string.jav_cast)) }
                item {
                    CoverRow(movie.cast.size) { i ->
                        val idol = movie.cast[i]
                        IdolCard(idol.name, null, idol.imageUrl, { onIdol(idol.id) }, width = 80.dp)
                    }
                }
            }
            if (movie.genreTags.isNotEmpty()) {
                item { ShelfHeader(stringResource(R.string.jav_genres)) }
                item {
                    ChipRow(movie.genreTags.map { ChipSpec(it.name) }, onClick = { onList(movie.genreTags[it].id) }, style = ChipStyle.Assist)
                }
            }
            if (movie.sampleImages.isNotEmpty()) {
                item { ShelfHeader(stringResource(R.string.jav_samples)) }
                item {
                    CoverCarousel(movie.sampleImages.size, height = 150.dp) { i ->
                        Box(Modifier.fillMaxSize().maskClip(MaterialTheme.shapes.extraLarge)) {
                            CoverImage(movie.sampleImages[i], null, Modifier.fillMaxSize(), shape = null, fit = true)
                        }
                    }
                }
            }
            if (movie.similar.isNotEmpty()) {
                item { ShelfHeader(stringResource(R.string.jav_more_like)) }
                item {
                    CoverRow(movie.similar.size) { i ->
                        val m = movie.similar[i]
                        MovieCard(m.cardCode, m.title, m.cardMeta(), m.coverUrl, { onMovie(m.id) }, width = 140.dp, sharedKey = CoverKeys.movie(m.id), imageRatio = m.cardRatio)
                    }
                }
            }
        }
    }
}

/** The head: the movie's full cover, as the video it opens (a play button over it when there's something to play). */
@Composable
private fun Head(movie: Movie, onPlay: (() -> Unit)?) {
    val shape = MaterialTheme.shapes.extraLarge
    Box(
        // The cover is the one a movie card opened this page from.
        Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.screenMargin).then(sharedCover(CoverKeys.movie(movie.id)))
            .aspectRatio(COVER_RATIO).clip(shape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        contentAlignment = Alignment.Center,
    ) {
        CoverImage(movie.coverFullUrl ?: movie.coverUrl, movie.title, Modifier.fillMaxSize(), shape = null, onClick = onPlay, fit = true)
        if (onPlay != null) {
            EchoIconButton(
                EchoIcons.PlayArrowFilled, stringResource(R.string.jav_play), onPlay,
                style = IconButtonStyle.Filled, size = ComponentSize.M,
            )
        }
    }
}

/** javdatabase's full covers (front and back, 800 × 538). */
private const val COVER_RATIO = 800f / 538f

/** "▶ Resume 42:07 ▾" (or Watch) with Start over in its menu, then Trailer when the studio has one. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Actions(resumeMs: Long?, canWatch: Boolean, trailer: Boolean, onWatch: (Boolean) -> Unit, onTrailer: () -> Unit) {
    if (!canWatch && !trailer) return
    // Wraps at large font sizes instead of squeezing Trailer (accessibility pass).
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.screenMargin),
        horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s),
        verticalArrangement = Arrangement.spacedBy(EchoSpacing.s),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (canWatch) {
            EchoSplitButton(
                text = if (resumeMs != null) stringResource(R.string.jav_resume, clock(resumeMs)) else stringResource(R.string.jav_watch),
                onClick = { onWatch(false) },
                menu = listOf(SplitMenuItem(stringResource(R.string.jav_start_over)) { onWatch(true) }),
                icon = EchoIcons.PlayArrowFilled,
            )
        }
        if (trailer) {
            EchoButton(
                stringResource(R.string.jav_trailer), onTrailer,
                style = ButtonStyle.Tonal, size = ComponentSize.M, icon = EchoIcons.MovieFilled,
            )
        }
    }
}

/** The details card: Released, Runtime, Studio, Director, Series (what the source has), then Open on javdatabase. */
@Composable
private fun Details(movie: Movie, onList: (String) -> Unit, onOpenSite: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.screenMargin),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(EchoSpacing.l), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (movie.releaseDate.isNotBlank()) DetailRow(stringResource(R.string.jav_released_label), movie.releaseDate)
            movie.durationMin?.let { DetailRow(stringResource(R.string.jav_runtime), stringResource(R.string.jav_runtime_value, it)) }
            if (movie.studio.isNotBlank()) DetailRow(stringResource(R.string.jav_studio), movie.studio, movie.studioId?.let { id -> { onList(id) } })
            movie.director?.let { DetailRow(stringResource(R.string.jav_director), it, movie.directorId?.let { id -> { onList(id) } }) }
            movie.series?.let { DetailRow(stringResource(R.string.jav_series), it) }
            EchoButton(stringResource(R.string.jav_open_site), onOpenSite, style = ButtonStyle.Text, icon = EchoIcons.OpenInNew)
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String, onClick: (() -> Unit)? = null) {
    Row(horizontalArrangement = Arrangement.spacedBy(EchoSpacing.m), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(84.dp))
        Text(
            value,
            style = MaterialTheme.typography.labelLarge,
            color = if (onClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = if (onClick != null) Modifier.clickable(onClick = onClick).minimumInteractiveComponentSize() else Modifier,
        )
    }
}

@EchoScreenPreviews
@Composable
private fun JavMovieScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        val movie = FakeCatalog.movies.first().copy(trailerUrl = "https://example.com/trailer.mp4")
        JavMovieScreen(
            state = JavMovieUiState(movie = Load.Content(movie), resumeMs = 42 * 60_000L + 7_000L),
            contentPadding = PaddingValues(), onBack = {}, onShare = {}, onWatch = {}, onTrailer = {}, onCopyCode = {},
            onList = {}, onOpenSite = {}, onIdol = {}, onMovie = {},
        )
    }
}
