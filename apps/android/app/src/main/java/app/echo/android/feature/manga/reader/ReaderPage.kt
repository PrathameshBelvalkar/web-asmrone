package app.echo.android.feature.manga.reader

import app.echo.data.model.ReaderFilters
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.echo.android.R
import app.echo.data.model.Gallery
import app.echo.data.model.PageImage
import app.echo.designsystem.component.echo.PageMock
import app.echo.designsystem.component.echo.PageMockMargin
import app.echo.designsystem.component.m3e.ButtonStyle
import app.echo.designsystem.component.m3e.ComponentSize
import app.echo.designsystem.component.m3e.EchoButton
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.tokens.EchoSpacing
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.transformations
import coil3.size.Size
import kotlin.math.roundToInt

/** Width / height of a page with no size of its own (Figma: 412 × 640). */
internal const val PAGE_RATIO = 412f / 640f

/** A page's own width when the source doesn't say, for the Original scale type (the Figma page is 412 dp wide). */
internal val PAGE_WIDTH = 412.dp

/** A gallery's pages and their sizes: from the source, then from the images themselves (a cropped page is smaller). */
@Stable
internal class ReaderBook(val gallery: Gallery) {
    private val measured = mutableStateMapOf<Pair<Int, Boolean>, Pair<Int, Int>>()

    fun image(number: Int): PageImage? = gallery.pages.getOrNull(number - 1)

    /** Pixels, or null while unknown. */
    fun size(number: Int, crop: Boolean): Pair<Int, Int>? = measured[number to crop] ?: image(number)?.let { page ->
        val w = page.width ?: 0
        val h = page.height ?: 0
        (w to h).takeIf { w > 0 && h > 0 }
    }

    fun measured(number: Int, crop: Boolean, width: Int, height: Int) {
        if (width > 0 && height > 0) measured[number to crop] = width to height
    }

    /** Width / height as drawn. */
    fun ratio(number: Int, crop: Boolean): Float =
        size(number, crop)?.let { (w, h) -> w.toFloat() / h } ?: if (image(number) == null) mockRatio(crop) else PAGE_RATIO
}

/**
 * A stand-in page's ratio: with "Crop borders" the paper margin is gone on all four sides. The margin is a share of
 * the page's shorter side (its width), so the height loses as much as the width does.
 */
private fun mockRatio(crop: Boolean) =
    if (!crop) PAGE_RATIO else (1 - 2 * PageMockMargin) / (1 / PAGE_RATIO - 2 * PageMockMargin)

/** One page's request: the same for the page on screen and for loading it ahead, so the cache has it. */
private fun pageRequest(context: PlatformContext, url: String, crop: Boolean): ImageRequest = ImageRequest.Builder(context)
    .data(url)
    .size(Size.ORIGINAL)
    .apply { if (crop) transformations(CropBorders) }
    .build()

/** Loads the next pages before they are turned to. */
@Composable
internal fun PreloadPages(book: ReaderBook, page: Int, crop: Boolean) {
    val context = LocalContext.current
    LaunchedEffect(book, page, crop) {
        for (n in page + 1..page + PRELOAD) book.image(n)?.let { SingletonImageLoader.get(context).enqueue(pageRequest(context, it.url, crop)) }
    }
}

private const val PRELOAD = 2

/** A page filling [modifier]'s size: its image, with loading and Try again; or a stand-in panel (sample galleries). */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ReaderPageImage(book: ReaderBook, number: Int, crop: Boolean, modifier: Modifier, filters: ReaderFilters = ReaderFilters()) {
    val label = stringResource(R.string.reader_page_label, number)
    val described = modifier.semantics { contentDescription = label }
    val page = book.image(number)
    if (page == null) {
        MockPage(crop, described)
        return
    }
    var attempt by remember(page.url) { mutableIntStateOf(0) }
    var failed by remember(page.url, crop) { mutableStateOf(false) }
    var loading by remember(page.url, crop) { mutableStateOf(true) }
    val context = LocalContext.current
    Box(described, contentAlignment = Alignment.Center) {
        if (!failed) {
            val request = remember(page.url, crop, attempt) { pageRequest(context, page.url, crop) }
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                colorFilter = remember(filters) { filters.colorFilter() },
                modifier = Modifier.fillMaxSize(),
                onState = { state ->
                    loading = state is AsyncImagePainter.State.Loading
                    if (state is AsyncImagePainter.State.Error) failed = true
                    if (state is AsyncImagePainter.State.Success) {
                        val image = state.result.image
                        book.measured(number, crop, image.width, image.height)
                    }
                },
            )
        }
        if (failed) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(EchoSpacing.m)) {
                Text(stringResource(R.string.reader_page_failed, number), style = MaterialTheme.typography.bodyMedium)
                EchoButton(
                    stringResource(R.string.state_try_again),
                    { attempt++; loading = true; failed = false },
                    style = ButtonStyle.Tonal, size = ComponentSize.S, icon = EchoIcons.Refresh,
                )
            }
        } else if (loading) {
            ContainedLoadingIndicator()
        }
    }
}

/** With [crop], the stand-in is drawn larger than its box, centred, and its paper margin clipped away. */
@Composable
private fun MockPage(crop: Boolean, modifier: Modifier) {
    if (!crop) {
        PageMock(modifier)
        return
    }
    Box(modifier.clipToBounds()) {
        PageMock(
            Modifier.layout { measurable, constraints ->
                val width = (constraints.maxWidth / (1 - 2 * PageMockMargin)).roundToInt()
                val height = (width / PAGE_RATIO).roundToInt()
                val placeable = measurable.measure(Constraints.fixed(width, height))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.place((constraints.maxWidth - width) / 2, (constraints.maxHeight - height) / 2)
                }
            },
        )
    }
}

/**
 * Two fingers zoom a page (up to [MAX_ZOOM]×); while zoomed, one finger moves it and pages don't turn by swiping.
 * [active] false (another page is showing) puts it back.
 */
internal fun Modifier.pinchZoom(active: Boolean): Modifier = composed {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(active) {
        if (!active) {
            scale = 1f
            offset = Offset.Zero
        }
    }
    clipToBounds()
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                do {
                    // Before the pager and the scrolling page: they only see what this leaves.
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val fingers = event.changes.count { it.pressed }
                    if (fingers >= 2 || scale > 1f) {
                        val next = (scale * event.calculateZoom()).coerceIn(1f, MAX_ZOOM)
                        val middle = Offset(size.width / 2f, size.height / 2f)
                        val centroid = event.calculateCentroid(useCurrent = false).let { if (it == Offset.Unspecified) middle else it } - middle
                        val moved = (offset - centroid) * (next / scale) + centroid + event.calculatePan()
                        val limit = Offset(size.width * (next - 1) / 2, size.height * (next - 1) / 2)
                        scale = next
                        offset = Offset(moved.x.coerceIn(-limit.x, limit.x), moved.y.coerceIn(-limit.y, limit.y))
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                } while (event.changes.any { it.pressed })
            }
        }
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            translationX = offset.x
            translationY = offset.y
        }
}

private const val MAX_ZOOM = 4f
