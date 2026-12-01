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
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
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
        // Room for four buttons beside it on the narrowest phones.
        val side = if (maxWidth < NarrowHeader) SmallCover else LargeCover
        val textWidth = maxWidth - side - EchoSpacing.l
        // 48 dp touch targets where four fit, and 40 dp ones where they don't.
        val target = if (textWidth < EchoSizes.minTouchTarget * ACTIONS) EchoSizes.Button.s else EchoSizes.minTouchTarget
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
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides target) {
                    // The first button's circle lines up with the text, and the last ones with the cover's bottom.
                    val inset = (target - EchoSizes.Button.s) / 2
                    Row(Modifier.offset(x = -inset, y = inset), verticalAlignment = Alignment.CenterVertically, content = actions)
                }
            }
        }
    }
}

private val LargeCover = 148.dp
private val SmallCover = 108.dp
private val NarrowHeader = 320.dp
private const val ACTIONS = 4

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
private fun MediaHeaderPreview() = EchoThemesPreview {
    MediaHeader("Whispered bedtime story — rain & heartbeat", "Circle Aoi", listOf("RJ01234567 · 12 tracks · 2h 14m"), null)
    MediaHeader(
        "Gallery title placeholder that can wrap onto lines", "Artist Name",
        listOf("52 pages · Japanese · Doujinshi", "Added 2026-11-18"), null, style = MediaHeaderStyle.Gallery,
    )
}
