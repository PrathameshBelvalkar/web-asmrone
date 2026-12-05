package app.echo.designsystem.component.echo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.echo.designsystem.R
import app.echo.designsystem.component.m3e.ComponentSize
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.component.m3e.IconButtonShape
import app.echo.designsystem.component.m3e.IconButtonStyle
import app.echo.designsystem.component.m3e.IconButtonWidth
import app.echo.designsystem.component.m3e.SeekSlider
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoPreviews
import app.echo.designsystem.preview.EchoThemesPreview
import app.echo.designsystem.tokens.EchoSpacing

/** State the player controls show. Times are preformatted ("1:42", "−16:58"). */
data class PlaybackUi(
    val isPlaying: Boolean,
    val progress: Float,
    val elapsed: String,
    val remaining: String,
    val shuffle: Boolean = false,
    val repeat: Boolean = false,
    /** The track is opening or buffering. */
    val loading: Boolean = false,
)

/** What the player controls can ask for. */
data class PlaybackActions(
    val onPlayPause: () -> Unit,
    val onPrevious: () -> Unit,
    val onNext: () -> Unit,
    val onSeek: (Float) -> Unit,
    val onShuffle: () -> Unit,
    val onRepeat: () -> Unit,
)

/**
 * Seek slider, elapsed / remaining, and the transport row: shuffle · previous (tonal) · play/pause (filled, wide,
 * square) · next · repeat. [large] is the full player (1.8): a play button
 * between M3's M and L; otherwise M, under the lyrics (1.10).
 */
@Composable
fun PlayerControls(
    state: PlaybackUi,
    actions: PlaybackActions,
    modifier: Modifier = Modifier,
    large: Boolean = true,
) {
    val previous = rememberIconMotion()
    val next = rememberIconMotion()
    val playPauseLabel = stringResource(if (state.isPlaying) R.string.echo_cd_pause else R.string.echo_cd_play)
    Column(modifier.fillMaxWidth()) {
        SeekSlider(
            progress = { state.progress }, onSeek = actions.onSeek, animateWave = state.isPlaying && !state.loading,
            modifier = Modifier.padding(horizontal = EchoSpacing.sheetPadding),
            // Over the cover's colours a container tone can be the same as what is behind it.
            inactive = if (large) MaterialTheme.colorScheme.onSurface.copy(alpha = TRACK_ALPHA) else MaterialTheme.colorScheme.secondaryContainer,
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.sheetPadding)) {
            Time(state.elapsed)
            Row(Modifier.weight(1f)) {}
            Time(state.remaining)
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.s, vertical = EchoSpacing.s),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EchoIconButton(
                EchoIcons.Shuffle, stringResource(R.string.echo_cd_shuffle), actions.onShuffle,
                checked = state.shuffle, iconModifier = Modifier.squeezeOnChange(state.shuffle),
            )
            EchoIconButton(
                EchoIcons.SkipPreviousFilled, stringResource(R.string.echo_cd_previous), { previous.play(); actions.onPrevious() },
                style = IconButtonStyle.Tonal, size = ComponentSize.M, iconModifier = Modifier.nudge(previous, -1),
            )
            EchoIconButton(
                icon = if (state.isPlaying) EchoIcons.PauseFilled else EchoIcons.PlayArrowFilled,
                contentDescription = playPauseLabel,
                onClick = actions.onPlayPause,
                style = IconButtonStyle.Filled,
                size = ComponentSize.M,
                shape = IconButtonShape.Square,
                width = IconButtonWidth.Wide,
                containerSize = if (large) LargePlay else null,
                iconSize = if (large) LargePlayIcon else null,
                loading = state.loading,
                iconContent = { PlayPauseIcon(state.isPlaying, playPauseLabel, it) },
            )
            EchoIconButton(
                EchoIcons.SkipNextFilled, stringResource(R.string.echo_cd_next), { next.play(); actions.onNext() },
                style = IconButtonStyle.Tonal, size = ComponentSize.M, iconModifier = Modifier.nudge(next, 1),
            )
            EchoIconButton(
                EchoIcons.Repeat, stringResource(R.string.echo_cd_repeat), actions.onRepeat,
                checked = state.repeat, iconModifier = Modifier.spinOnChange(state.repeat),
            )
        }
    }
}

/** M3's M (56 × 72) is small for a full screen, L (96 × 128) takes it over. */
private val LargePlay = DpSize(104.dp, 76.dp)

/** The glyph fills about half of its box, so M's 24 dp looks lost in there. */
private val LargePlayIcon = 44.dp

private const val TRACK_ALPHA = 0.24f

@Composable
private fun Time(text: String) =
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

internal val PreviewPlayback = PlaybackUi(isPlaying = true, progress = 0.42f, elapsed = "7:42", remaining = "−10:58")
internal val NoPlaybackActions = PlaybackActions({}, {}, {}, {}, {}, {})

@EchoPreviews
@Composable
private fun PlayerControlsPreview() = EchoThemesPreview {
    PlayerControls(PreviewPlayback.copy(isPlaying = false), NoPlaybackActions)
    PlayerControls(PreviewPlayback.copy(isPlaying = false, repeat = true), NoPlaybackActions, large = false)
}
