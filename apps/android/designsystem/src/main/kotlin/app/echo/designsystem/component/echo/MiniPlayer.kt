package app.echo.designsystem.component.echo

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.echo.designsystem.R
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.component.m3e.IconButtonShape
import app.echo.designsystem.component.m3e.IconButtonStyle
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoPreviews
import app.echo.designsystem.preview.EchoThemesPreview
import app.echo.designsystem.preview.PreviewData
import app.echo.designsystem.theme.EchoShapes
import app.echo.designsystem.tokens.EchoElevation
import app.echo.designsystem.tokens.EchoSizes
import app.echo.designsystem.tokens.EchoSpacing

/**
 * The player above Up next (Figma "Echo · Mini player (Bottom sheet, collapsed)"): cover, title, artist,
 * square filled play/pause, next, and a wavy progress line. extraLarge shape on surfaceContainer, level 3,
 * 12 dp from the screen edges. Tapping it opens 1.8 Full player.
 */
@Composable
fun MiniPlayer(
    title: String,
    artist: String,
    cover: Any?,
    isPlaying: Boolean,
    progress: () -> Float,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** The track is opening or buffering. */
    loading: Boolean = false,
    /** Shown instead of [artist] when the track can't be played. */
    error: String? = null,
) {
    val next = rememberIconMotion()
    val playPauseLabel = stringResource(if (isPlaying) R.string.echo_cd_pause else R.string.echo_cd_play)
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().padding(horizontal = EchoSpacing.m),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = EchoElevation.level3,
    ) {
        Column {
            Row(
                Modifier.padding(start = EchoSpacing.s, end = EchoSpacing.s, top = EchoSpacing.s),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(EchoSpacing.m),
            ) {
                CoverImage(cover, contentDescription = null, modifier = Modifier.size(EchoSizes.minTouchTarget), shape = MaterialTheme.shapes.medium)
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        error ?: artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                EchoIconButton(
                    icon = if (isPlaying) EchoIcons.PauseFilled else EchoIcons.PlayArrowFilled,
                    contentDescription = playPauseLabel,
                    onClick = onPlayPause,
                    style = IconButtonStyle.Filled,
                    shape = IconButtonShape.Square,
                    loading = loading,
                    iconContent = { PlayPauseIcon(isPlaying, playPauseLabel, it) },
                )
                EchoIconButton(
                    EchoIcons.SkipNextFilled, stringResource(R.string.echo_cd_next), { next.play(); onNext() },
                    iconModifier = Modifier.nudge(next, 1),
                )
            }
            LinearWavyProgressIndicator(
                progress = progress,
                modifier = Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.l, vertical = EchoSpacing.s),
            )
        }
    }
}

/**
 * The collapsed player (Figma "Nav bar options" › F): a pill in the bottom row, beside the compact navigation bar.
 * Cover in a progress ring, title, artist and play/pause; tapping the rest opens 1.8 Full player. The ring is
 * bright while it plays and dim when paused.
 */
@Composable
fun CompactMiniPlayer(
    title: String,
    artist: String,
    cover: Any?,
    isPlaying: Boolean,
    progress: () -> Float,
    onPlayPause: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** The track is opening or buffering. */
    loading: Boolean = false,
    /** Shown instead of [artist] when the track can't be played. */
    error: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val playPauseLabel = stringResource(if (isPlaying) R.string.echo_cd_pause else R.string.echo_cd_play)
    // Two lines of large text don't fit the row.
    val oneLine = LocalDensity.current.fontScale > ONE_LINE_FONT_SCALE
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(EchoSizes.navigationBarHeight),
        shape = EchoShapes.Full,
        color = colors.surfaceContainer,
        shadowElevation = EchoElevation.level2,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Row(Modifier.padding(start = 6.dp, end = EchoSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            RingedCover(cover, progress, bright = isPlaying)
            Column(Modifier.weight(1f).padding(start = EchoSpacing.s)) {
                if (!oneLine || error == null) {
                    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!oneLine || error != null) {
                    Text(
                        error ?: artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (error != null) colors.error else colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            EchoIconButton(
                icon = if (isPlaying) EchoIcons.PauseFilled else EchoIcons.PlayArrowFilled,
                contentDescription = playPauseLabel,
                onClick = onPlayPause,
                loading = loading,
                iconContent = { PlayPauseIcon(isPlaying, playPauseLabel, it) },
            )
        }
    }
}

@Composable
private fun RingedCover(cover: Any?, progress: () -> Float, bright: Boolean) {
    val colors = MaterialTheme.colorScheme
    val alpha by animateFloatAsState(if (bright) 1f else PAUSED_RING, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "ring")
    Box(
        Modifier.size(EchoSizes.miniPlayerCover).drawBehind {
            val line = Stroke(RingWidth.toPx(), cap = StrokeCap.Round)
            val inset = line.width / 2
            val area = Size(size.width - line.width, size.height - line.width)
            drawArc(colors.outlineVariant, 0f, 360f, false, Offset(inset, inset), area, style = line)
            drawArc(colors.primary, -90f, 360f * progress().coerceIn(0f, 1f), false, Offset(inset, inset), area, alpha, line)
        },
        contentAlignment = Alignment.Center,
    ) {
        CoverImage(cover, contentDescription = null, modifier = Modifier.size(EchoSizes.miniPlayerCover - (RingWidth + 1.dp) * 2), shape = EchoShapes.Full)
    }
}

private val RingWidth = 3.dp
private const val PAUSED_RING = 0.45f

internal const val ONE_LINE_FONT_SCALE = 1.3f

@EchoPreviews
@Composable
private fun CompactMiniPlayerPreview() = EchoThemesPreview {
    val width = Modifier.width(212.dp)
    CompactMiniPlayer(PreviewData.TRACK, PreviewData.ARTIST, cover = null, isPlaying = true, progress = { 0.4f }, onPlayPause = {}, onClick = {}, modifier = width)
    CompactMiniPlayer(
        PreviewData.TRACK, PreviewData.ARTIST, cover = null, isPlaying = false, progress = { 0.4f }, onPlayPause = {}, onClick = {}, modifier = width,
        error = "Can't play this track",
    )
}

@EchoPreviews
@Composable
private fun MiniPlayerPreview() = EchoThemesPreview {
    MiniPlayer(
        title = PreviewData.TRACK, artist = PreviewData.ARTIST, cover = null, isPlaying = false, progress = { 0.35f },
        onPlayPause = {}, onNext = {}, onClick = {},
    )
}
