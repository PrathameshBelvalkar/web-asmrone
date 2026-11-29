package app.echo.android.feature.asmr.artist

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.width
import androidx.compose.ui.text.style.TextOverflow
import app.echo.core.SourceId
import app.echo.data.model.Track
import app.echo.designsystem.component.echo.ArtistImage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import app.echo.designsystem.component.echo.CoverKeys
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Icon
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.echo.android.R
import app.echo.android.navigation.Route
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.LoadContent
import app.echo.android.ui.echoViewModel
import app.echo.data.fake.FakeCatalog
import app.echo.data.model.ArtistKind
import app.echo.data.model.ArtistPage
import app.echo.data.model.Work
import app.echo.data.remote.AsmrRouting
import app.echo.data.repository.AsmrRepository
import app.echo.data.repository.Load
import app.echo.data.repository.PlaySource
import app.echo.designsystem.component.echo.CoverCard
import app.echo.designsystem.component.echo.ShelfHeader
import app.echo.designsystem.component.m3e.ButtonStyle
import app.echo.designsystem.component.m3e.CoverRow
import app.echo.designsystem.component.m3e.EchoButton
import app.echo.designsystem.component.m3e.EchoButtonGroup
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.component.m3e.EchoSmallAppBar
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoPreviewTheme
import app.echo.designsystem.preview.EchoPreviewThemes
import app.echo.designsystem.preview.EchoScreenPreviews
import app.echo.designsystem.theme.EchoTheme
import app.echo.designsystem.tokens.EchoSizes
import app.echo.designsystem.tokens.EchoSpacing
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

@OptIn(ExperimentalCoroutinesApi::class)
class AsmrArtistViewModel(private val id: String, private val asmr: AsmrRepository) : ViewModel() {
    private val reload = MutableStateFlow(0)
    val state: StateFlow<Load<ArtistPage>> = reload.flatMapLatest { asmr.artist(id) }
        .stateIn(viewModelScope, SharingStarted.Lazily, Load.Loading)
    fun retry() { reload.value++ }

    private val _preparing = MutableStateFlow(false)
    /** Play was tapped: the tracks of a work are being read. */
    val preparing: StateFlow<Boolean> = _preparing

    /**
     * Play or Shuffle. The sites list an artist's works without their tracks, so a work is opened first: the first one
     * that has any (shuffled: a random one). Null when none of them could be opened.
     */
    fun tracks(shuffle: Boolean, onTracks: (List<Track>?) -> Unit) {
        val works = (state.value as? Load.Content)?.value?.popular ?: return
        if (_preparing.value) return
        val listed = works.flatMap { it.tracks }
        if (listed.isNotEmpty()) return onTracks(if (shuffle) listed.shuffled() else listed)
        _preparing.value = true
        viewModelScope.launch {
            val found = (if (shuffle) works.shuffled() else works).take(TRIES).firstNotNullOfOrNull { work ->
                (asmr.work(work.id).first { it !is Load.Loading } as? Load.Content)?.value?.tracks?.ifEmpty { null }
            }
            _preparing.value = false
            onTracks(if (shuffle) found?.shuffled() else found)
        }
    }

    private companion object {
        const val TRIES = 3
    }
}

@Composable
fun AsmrArtistRoute(id: String, shell: ShellActions, contentPadding: PaddingValues) {
    val vm = echoViewModel(key = "artist:$id") { AsmrArtistViewModel(id, it.asmr) }
    val state by vm.state.collectAsStateWithLifecycle()
    val preparing by vm.preparing.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val nothingToPlay = stringResource(R.string.artist_nothing_to_play)
    // Following isn't stored yet (no account, no table): it is kept for this screen only.
    var following by rememberSaveable(id) { mutableStateOf(false) }
    AsmrArtistScreen(
        state = state, following = following, contentPadding = contentPadding,
        onBack = shell::back, onSearch = { shell.open(Route.AsmrSearch) },
        onPlay = { shuffle ->
            vm.tracks(shuffle) { tracks ->
                val name = (state as? Load.Content)?.value?.artist?.name.orEmpty()
                if (tracks != null) shell.play(tracks, 0, name, PlaySource.ARTIST)
                else Toast.makeText(context, nothingToPlay, Toast.LENGTH_SHORT).show()
            }
        },
        onFollow = { following = !following },
        onWork = { shell.open(Route.Work(it)) },
        onArtist = { shell.open(Route.Artist(it)) },
        onRetry = vm::retry,
        onAllWorks = { shell.open(Route.AsmrResults(artistQuery(id, it))) },
        preparing = preparing,
    )
}

/** "See all" of an artist: their own search on asmr.one ($va:name$, $circle:name$), their name elsewhere. */
internal fun artistQuery(id: String, name: String): String = when {
    AsmrRouting.ownerOf(id) != SourceId.ASMRONE -> name
    id.startsWith("circle:") -> "\$circle:$name\$"
    else -> "\$va:$name\$"
}

/** Figma 1.6 Artist (35:666). */
@Composable
fun AsmrArtistScreen(
    state: Load<ArtistPage>,
    following: Boolean,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onPlay: (shuffle: Boolean) -> Unit,
    onFollow: () -> Unit,
    onWork: (String) -> Unit,
    onArtist: (String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    /** A shelf arrow: search results for the artist's name. */
    onAllWorks: (String) -> Unit = {},
    preparing: Boolean = false,
) {
    Column(modifier.fillMaxSize().testTag("screen:1.6")) {
        EchoSmallAppBar(title = "", onBack = onBack) {
            EchoIconButton(EchoIcons.Search, stringResource(R.string.nav_search), onSearch)
            (state as? Load.Content)?.value?.let { ArtistMenu(it.artist.id, it.artist.name) }
        }
        LoadContent(state, onRetry, contentPadding = contentPadding) { page ->
            LazyColumn(contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding() + EchoSpacing.l)) {
                item { ArtistHeader(page) }
                item {
                    EchoButtonGroup(Modifier.padding(vertical = EchoSpacing.s)) {
                        EchoButton(stringResource(R.string.work_play), { onPlay(false) }, icon = EchoIcons.PlayArrowFilled, enabled = !preparing)
                        EchoButton(stringResource(R.string.work_shuffle), { onPlay(true) }, style = ButtonStyle.Tonal, icon = EchoIcons.Shuffle, enabled = !preparing)
                        EchoButton(
                            stringResource(if (following) R.string.artist_following else R.string.artist_follow), onFollow,
                            style = if (following) ButtonStyle.Tonal else ButtonStyle.Outlined,
                            icon = if (following) EchoIcons.Check else EchoIcons.Add,
                        )
                    }
                }
                // The sites list an artist's works in one order only: once, then.
                if (page.popular != page.latest) shelf(R.string.artist_popular, page.popular, onWork) { onAllWorks(page.artist.name) }
                shelf(R.string.artist_latest, page.latest, onWork) { onAllWorks(page.artist.name) }
                if (page.appearsWith.isNotEmpty()) {
                    item { ShelfHeader(stringResource(R.string.artist_appears_with)) }
                    item {
                        CoverRow(page.appearsWith.size) { i ->
                            val a = page.appearsWith[i]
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
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.shelf(title: Int, works: List<Work>, onWork: (String) -> Unit, onAll: () -> Unit) {
    if (works.isEmpty()) return
    item { ShelfHeader(stringResource(title), onClick = onAll) }
    item { CoverRow(works.size) { i -> works[i].let { CoverCard(it.title, it.circle.ifEmpty { null }, it.coverUrl, { onWork(it.id) }, sharedKey = CoverKeys.work(it.id)) } } }
}

/** The artist's ⋮: Share and Open on its site (when it has a page there). */
@Composable
private fun ArtistMenu(id: String, name: String) {
    var open by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val url = AsmrRouting.artistUrl(id, name)
    Box {
        EchoIconButton(EchoIcons.MoreVert, stringResource(app.echo.designsystem.R.string.echo_cd_more), { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_share)) },
                leadingIcon = { Icon(painterResource(EchoIcons.Share), null) },
                onClick = {
                    open = false
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, listOfNotNull(name, url).joinToString("\n")), null))
                },
            )
            if (url != null) DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_open_site, AsmrRouting.siteOf(id))) },
                leadingIcon = { Icon(painterResource(EchoIcons.OpenInNew), null) },
                onClick = { open = false; uri.openUri(url) },
            )
        }
    }
}

/** Large header: 96 dp avatar, name (headlineLarge), role and work count (Figma "App bar (Large flexible)"). */
@Composable
private fun ArtistHeader(page: ArtistPage) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.screenMargin, vertical = EchoSpacing.s),
        horizontalArrangement = Arrangement.spacedBy(EchoSpacing.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtistImage(page.artist.imageUrl, Modifier.size(EchoSizes.avatarArtist))
        Column {
            Text(page.artist.name, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
            Text(
                stringResource(
                    if (page.artist.kind == ArtistKind.CIRCLE) R.string.artist_circle else R.string.artist_voice_actor,
                    page.artist.workCount,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@EchoScreenPreviews
@Composable
private fun AsmrArtistScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        val c = FakeCatalog
        AsmrArtistScreen(
            Load.Content(ArtistPage(c.artists[2], c.works.take(4), c.works.drop(3), c.artists.take(4))),
            following = false, contentPadding = PaddingValues(), {}, {}, {}, {}, {}, {}, {},
        )
    }
}
