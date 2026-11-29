package app.echo.android.feature.shared

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.echo.android.R
import app.echo.android.feature.asmr.playlists.NewPlaylistDialog
import app.echo.android.ui.echoViewModel
import app.echo.data.model.Playlist
import app.echo.data.model.Track
import app.echo.data.repository.PlaylistRepository
import app.echo.designsystem.component.echo.CoverImage
import app.echo.designsystem.component.m3e.EchoSheet
import app.echo.designsystem.component.m3e.SegmentedList
import app.echo.designsystem.component.m3e.SegmentedListItem
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.tokens.EchoSpacing
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AddToPlaylistViewModel(private val repo: PlaylistRepository) : ViewModel() {
    val playlists: StateFlow<List<Playlist>> = repo.playlists.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** [onAdded]: whether anything was new; a track already there isn't added again. */
    fun add(playlistId: Long, tracks: List<Track>, onAdded: (Boolean) -> Unit = {}) = viewModelScope.launch {
        onAdded(tracks.count { repo.add(playlistId, it) } > 0)
    }

    /** A new playlist with [tracks] in it. */
    fun create(name: String, tracks: List<Track>) = viewModelScope.launch {
        val id = repo.create(name.trim())
        tracks.forEach { repo.add(id, it) }
    }
}

/** "Add to playlist" for one track or a whole work: New playlist first, then yours. The same sheet everywhere. */
@Composable
fun AddToPlaylistSheet(tracks: List<Track>, onDismiss: () -> Unit) {
    val vm = echoViewModel { AddToPlaylistViewModel(it.playlists) }
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    var naming by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val added = stringResource(R.string.playlist_added)
    val already = stringResource(R.string.playlist_already)
    val done = { name: String, new: Boolean ->
        Toast.makeText(context, (if (new) added else already).format(name), Toast.LENGTH_SHORT).show()
        onDismiss()
    }
    EchoSheet(onDismiss = onDismiss, title = stringResource(R.string.work_add_to_playlist), modifier = Modifier.testTag("overlay:add")) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = EchoSpacing.xxl)) {
            SegmentedList {
                item {
                    SegmentedListItem(
                        stringResource(R.string.playlists_new), onClick = { naming = true },
                        leading = { Icon(painterResource(EchoIcons.Add), null) },
                    )
                }
                playlists.forEach { p ->
                    item {
                        SegmentedListItem(
                            p.name, onClick = { vm.add(p.id, tracks) { done(p.name, it) } },
                            supporting = pluralStringResource(R.plurals.results_tracks_count, p.trackCount, p.trackCount),
                            leading = {
                                if (p.coverUrl != null) CoverImage(p.coverUrl, null, Modifier.size(40.dp), shape = MaterialTheme.shapes.small)
                                else Icon(painterResource(EchoIcons.QueueMusic), null)
                            },
                        )
                    }
                }
            }
        }
    }
    if (naming) {
        NewPlaylistDialog(
            onDismiss = { naming = false },
            onCreate = { name -> naming = false; vm.create(name, tracks); done(name.trim(), true) },
        )
    }
}
