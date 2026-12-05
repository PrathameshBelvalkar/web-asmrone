package app.echo.designsystem.component.echo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.echo.designsystem.R
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.component.m3e.SegmentedList
import app.echo.designsystem.component.m3e.SegmentPosition
import app.echo.designsystem.component.m3e.SegmentedListItem
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoPreviews
import app.echo.designsystem.preview.EchoThemesPreview
import app.echo.designsystem.preview.PreviewData
import app.echo.designsystem.tokens.EchoSizes

private const val UNKNOWN = "0:00"

/**
 * A track in an ASMR list (Figma "List item/01 · Opening, whispered"): thumbnail, title, "artist · duration",
 * more button. The playing track is selected (primaryContainer, emphasized title) with an equalizer that moves
 * while audio plays.
 * Use inside a [SegmentedList].
 */
@Composable
fun TrackRow(
    title: String,
    artist: String,
    duration: String,
    cover: Any?,
    playing: Boolean,
    onClick: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    position: SegmentPosition? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    SegmentedListItem(
        headline = title,
        // Some sites give no artist, or no length per track.
        supporting = listOf(artist, duration.takeUnless { it == UNKNOWN }.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { null },
        selected = if (playing) true else null,
        onClick = onClick,
        modifier = modifier,
        position = position,
        leading = {
            CoverImage(cover, contentDescription = null, modifier = Modifier.size(EchoSizes.minTouchTarget), shape = MaterialTheme.shapes.small)
        },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (playing) {
                    NowPlayingIcon(Modifier.size(EchoSizes.iconSmall))
                }
                if (trailing != null) trailing() else EchoIconButton(EchoIcons.MoreVert, stringResource(R.string.echo_cd_more), onMore)
            }
        },
    )
}

/** A track's cover in a list; the playing one is dimmed under the moving equalizer (1.5 Work). */
@Composable
fun TrackCover(cover: Any?, playing: Boolean, modifier: Modifier = Modifier, size: Dp = EchoSizes.Button.s) {
    val shape = MaterialTheme.shapes.small
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        CoverImage(cover, contentDescription = null, modifier = Modifier.size(size), shape = shape)
        if (playing) {
            Box(Modifier.size(size).clip(shape).background(Color.Black.copy(alpha = PLAYING_SCRIM)))
            CompositionLocalProvider(LocalContentColor provides Color.White) { NowPlayingIcon(Modifier.size(EchoSizes.iconSmall)) }
        }
    }
}

private const val PLAYING_SCRIM = 0.5f

@EchoPreviews
@Composable
private fun TrackRowPreview() = EchoThemesPreview {
    SegmentedList {
        PreviewData.tracks.forEachIndexed { i, (title, artist, duration) ->
            item { TrackRow(title, artist, duration, cover = null, playing = i == 0, onClick = {}, onMore = {}) }
        }
    }
}
