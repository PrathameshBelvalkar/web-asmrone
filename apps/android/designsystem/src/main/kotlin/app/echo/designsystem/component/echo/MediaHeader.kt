package app.echo.designsystem.component.echo

import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.echo.designsystem.component.m3e.ComponentSize
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.component.m3e.IconButtonStyle
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.tokens.EchoSizes
import app.echo.designsystem.preview.EchoPreviews
import app.echo.designsystem.preview.EchoThemesPreview
import app.echo.designsystem.tokens.EchoElevation
import app.echo.designsystem.tokens.EchoSpacing

/** Figma "Echo · Media header" (square cover, 1.5 Work) or "(gallery)" (2:3 cover with a shadow, 2.5 Gallery). */
enum class MediaHeaderStyle { Square, Gallery }

/**
 * The top of a work / gallery page: cover on the left, title (headlineSmall), artist and meta lines on the right.
 * The chips, button group or split button under it are separate components the screen places. With [actions] (1.5) a
 * row of small icon buttons sits under the text, and the text gives way so that nothing goes below the cover: the
 * title gets smaller, then ends in "…".
 */
@Composable
fun MediaHeader(
    title: String,
    artist: String?,
    meta: List<String>,
    cover: Any?,
    modifier: Modifier = Modifier,
    style: MediaHeaderStyle = MediaHeaderStyle.Square,
    onArtistClick: (() -> Unit)? = null,
    /** Shared-element key matching the card that opened this page ([CoverKeys]). */
    coverKey: String? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    if (actions != null) {
        ActionsHeader(title, artist, meta, cover, modifier, onArtistClick, coverKey, actions)
        return
    }
    Row(
        modifier.fillMaxWidth().padding(horizontal = EchoSpacing.screenMargin),
        horizontalArrangement = Arrangement.spacedBy(EchoSpacing.l),
    ) {
        when (style) {
            MediaHeaderStyle.Square -> CoverImage(cover, null, sharedCover(coverKey).size(148.dp), shape = MaterialTheme.shapes.extraLarge)
            MediaHeaderStyle.Gallery -> CoverImage(
                cover, null,
                sharedCover(coverKey).size(132.dp, 188.dp).shadow(EchoElevation.level3, MaterialTheme.shapes.largeIncreased),
                shape = MaterialTheme.shapes.largeIncreased,
            )
        }
        Column(Modifier.weight(1f).padding(top = EchoSpacing.s), verticalArrangement = Arrangement.spacedBy(EchoSpacing.xs)) {
            Text(title, style = MaterialTheme.typography.headlineSmallEmphasized, maxLines = 4, overflow = TextOverflow.Ellipsis)
            if (artist != null) {
                Text(
                    artist,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = if (onArtistClick != null) Modifier.clickable(onClick = onArtistClick).minimumInteractiveComponentSize() else Modifier,
                )
            }
            meta.forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Cover beside the text and [actions], which are together exactly as tall as the cover. */
@Composable
private fun ActionsHeader(
    title: String,
    artist: String?,
    meta: List<String>,
    cover: Any?,
    modifier: Modifier,
    onArtistClick: (() -> Unit)?,
    coverKey: String?,
    actions: @Composable RowScope.() -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = EchoSpacing.screenMargin)) {
        // The cover gives way on small screens, so the buttons keep the gaps between them.
        val side = (maxWidth - EchoSpacing.l - ActionsWidth).coerceIn(SmallCover, LargeCover)
        // Below that (340 dp wide and less) the whole row gets a little smaller, gaps and all.
        val scale = ((maxWidth - side - EchoSpacing.l) / ActionsWidth).coerceAtMost(1f)
        Row(Modifier.height(side), horizontalArrangement = Arrangement.spacedBy(EchoSpacing.l)) {
            CoverImage(cover, null, sharedCover(coverKey).size(side), shape = MaterialTheme.shapes.extraLarge)
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleLargeEmphasized.copy(lineHeight = 1.2.em),
                        overflow = TextOverflow.Ellipsis,
                        autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = 20.sp, stepSize = 1.sp),
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (artist != null) {
                        Text(
                            artist,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (onArtistClick != null) Modifier.clickable(onClick = onArtistClick) else Modifier,
                        )
                    }
                    meta.forEach {
                        Text(
                            it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                // 40 dp circles in 48 dp touch targets: the first circle lines up with the text, all with the cover's
                // bottom, and the targets reach past the row (4 dp up, into the text's room).
                val inset = (EchoSizes.minTouchTarget - EchoSizes.Button.s) / 2
                Row(
                    Modifier
                        .height(EchoSizes.minTouchTarget - inset)
                        .wrapContentSize(Alignment.BottomStart, unbounded = true)
                        .offset(x = -inset, y = inset)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            // From the first circle's bottom left.
                            transformOrigin = TransformOrigin(inset.toPx() / size.width, 1f - inset.toPx() / size.height)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
        }
    }
}

private val LargeCover = 148.dp
private val SmallCover = 116.dp
/** Four 40 dp circles and the 8 dp gaps between them. */
private val ActionsWidth = 184.dp

@EchoPreviews
@Composable
private fun MediaHeaderActionsPreview() = EchoThemesPreview {
    listOf(
        "Rain",
        "Whispered bedtime story — rain & heartbeat",
        "03. Ear cleaning and whispered talk on a rainy night, from the left ear to the right and back again, with a heartbeat",
    ).forEach { title ->
        MediaHeader(title, "A circle with a rather long name", listOf("RJ01234567 · 12 tracks · 2h 14m"), null) {
            EchoIconButton(EchoIcons.PlayArrowFilled, "Play", {}, style = IconButtonStyle.Filled)
            EchoIconButton(EchoIcons.Shuffle, "Shuffle", {}, style = IconButtonStyle.Tonal)
            LikeButton(liked = true, onToggle = {}, size = ComponentSize.S)
            EchoIconButton(EchoIcons.PlaylistAdd, "Add to playlist", {}, style = IconButtonStyle.Tonal)
        }
    }
}

@EchoPreviews
@Composable
private fun MediaHeaderNarrowPreview() = EchoThemesPreview {
    listOf(320.dp, 340.dp, 360.dp).forEach { width ->
        MediaHeader("Whispered bedtime story — rain & heartbeat", "Circle Aoi", listOf("RJ01234567 · 12 tracks · 2h 14m"), null, Modifier.width(width)) {
            EchoIconButton(EchoIcons.PlayArrowFilled, "Play", {}, style = IconButtonStyle.Filled)
            EchoIconButton(EchoIcons.Shuffle, "Shuffle", {}, style = IconButtonStyle.Tonal)
            LikeButton(liked = true, onToggle = {}, size = ComponentSize.S)
            EchoIconButton(EchoIcons.PlaylistAdd, "Add to playlist", {}, style = IconButtonStyle.Tonal)
        }
    }
}

@EchoPreviews
@Composable
private fun MediaHeaderPreview() = EchoThemesPreview {
    MediaHeader("Whispered bedtime story — rain & heartbeat", "Circle Aoi", listOf("RJ01234567 · 12 tracks · 2h 14m"), null)
    MediaHeader(
        "Gallery title placeholder that can wrap onto lines", "Artist Name",
        listOf("52 pages · Japanese · Doujinshi", "Added 2026-11-18"), null, style = MediaHeaderStyle.Gallery,
    )
}
