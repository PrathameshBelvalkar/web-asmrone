package app.echo.designsystem.component.echo

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.echo.designsystem.preview.EchoPreviews
import app.echo.designsystem.preview.EchoThemesPreview
import app.echo.designsystem.tokens.EchoSpacing
import coil3.compose.SubcomposeAsyncImage

/** A cover with other addresses to try, in order, when the first one isn't an image (3hentai). */
data class CoverSource(val urls: List<String>)

/**
 * A cover with a shape (Figma: every "Cover", "Thumbnail", "Art" box). With no image, or while loading, it shows
 * Figma's placeholder: surfaceContainerHighest with a thin cross in outlineVariant.
 *
 * @param image anything Coil can load (URL, Uri, File …), or null for the placeholder.
 * @param shape the clip shape; null when the parent already clips (carousel mask).
 * @param fit show the whole image (letterboxed on the placeholder colour) instead of filling the box.
 */
@Composable
fun CoverImage(
    image: Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shape: Shape? = MaterialTheme.shapes.large,
    onClick: (() -> Unit)? = null,
    fit: Boolean = false,
) {
    var m = modifier
    val scale = if (fit) ContentScale.Fit else ContentScale.Crop
    // The placeholder has no image to describe: the description goes on the cover itself.
    if (contentDescription != null) m = m.semantics { this.contentDescription = contentDescription }
    if (shape != null) m = m.clip(shape)
    if (onClick != null) m = m.clickable(onClick = onClick)
    if (fit && image != null) m = m.background(MaterialTheme.colorScheme.surfaceContainerHigh)
    if (image is CoverSource) {
        var at by remember(image) { mutableIntStateOf(0) }
        SubcomposeAsyncImage(
            model = image.urls.getOrNull(at),
            contentDescription = contentDescription,
            modifier = m,
            contentScale = scale,
            onError = { if (at < image.urls.lastIndex) at++ },
            loading = { CoverPlaceholder(Modifier.fillMaxSize()) },
            error = { CoverPlaceholder(Modifier.fillMaxSize()) },
        )
    } else if (image == null) {
        CoverPlaceholder(m)
    } else {
        SubcomposeAsyncImage(
            model = image,
            contentDescription = contentDescription,
            modifier = m,
            contentScale = scale,
            loading = { CoverPlaceholder(Modifier.fillMaxSize()) },
            error = { CoverPlaceholder(Modifier.fillMaxSize()) },
        )
    }
}

@Composable
private fun CoverPlaceholder(modifier: Modifier) {
    val line = MaterialTheme.colorScheme.outlineVariant
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 1.dp.toPx()
            drawLine(line, Offset.Zero, Offset(size.width, size.height), stroke)
            drawLine(line, Offset(size.width, 0f), Offset(0f, size.height), stroke)
        }
    }
}

@EchoPreviews
@Composable
private fun CoverImagePreview() = EchoThemesPreview {
    Row(Modifier.padding(horizontal = EchoSpacing.screenMargin)) {
        CoverImage(null, null, Modifier.size(96.dp))
        CoverImage(null, null, Modifier.padding(start = EchoSpacing.m).size(48.dp), shape = MaterialTheme.shapes.small)
        CoverImage(null, null, Modifier.padding(start = EchoSpacing.m).size(72.dp, 108.dp), shape = MaterialTheme.shapes.medium)
    }
}

