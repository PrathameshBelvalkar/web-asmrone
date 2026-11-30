package app.echo.designsystem.component.echo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.util.lerp
import app.echo.designsystem.theme.LocalEchoTheme
import app.echo.designsystem.theme.ReducedMotionScheme
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Behind the full player: the cover, blurred, drifting and zooming slowly under a gradient that is clear around the art
 * and turns to the surface colour at the edges. A new track's cover fades in. [reading] puts more of the surface over
 * it, for the pages that are mostly text. With no cover, or Blurred cover background off, a gradient from
 * primaryContainer; with animations off, it stays still.
 */
@Composable
fun PlayerBackground(cover: Any?, modifier: Modifier = Modifier, reading: Boolean = false) {
    val theme = LocalEchoTheme.current
    val colors = MaterialTheme.colorScheme
    val image by rememberBlurredCover(cover.takeIf { theme.config.blurredPlayerBackground }, theme.isDark)
    val still = MaterialTheme.motionScheme === ReducedMotionScheme
    val veil by animateFloatAsState(if (reading) READING_VEIL else 0f, MaterialTheme.motionScheme.slowEffectsSpec(), label = "veil")
    Box(
        modifier.fillMaxSize().clipToBounds()
            .background(Brush.verticalGradient(listOf(colors.primaryContainer.copy(alpha = 0.55f), colors.surface))),
    ) {
        Crossfade(image, Modifier.fillMaxSize(), animationSpec = if (still) snap() else tween(FADE_MS), label = "cover") { shown ->
            if (shown != null) Box(Modifier.fillMaxSize()) {
                Drifting(shown, still)
                val surface = colors.surface
                Box(
                    Modifier.fillMaxSize().drawBehind {
                        fun over(alpha: Float) = surface.copy(alpha = lerp(alpha, 1f, veil))
                        drawRect(
                            Brush.radialGradient(
                                0f to over(0.08f), 0.5f to over(0.26f), 1f to over(0.66f),
                                center = Offset(size.width / 2, size.height / 3),
                                radius = size.maxDimension * 0.62f,
                            ),
                        )
                        // More behind the text (the bar at the top, the title and controls below the art): with readable(),
                        // small text has 4.5:1 even on a white or a black cover.
                        val clear = surface.copy(alpha = 0f)
                        val text = surface.copy(alpha = 0.42f)
                        drawRect(Brush.verticalGradient(0f to text, 0.1f to text, 0.2f to clear, 0.42f to clear, 0.58f to text, 1f to surface.copy(alpha = 0.7f)))
                    },
                )
            }
        }
    }
}

/** Covers the box, a little larger than it, and never shows an edge: it moves only within what the zoom adds. */
@Composable
private fun Drifting(image: ImageBitmap, still: Boolean) {
    // Three periods that do not divide one another, so the path takes minutes to repeat.
    val zoom = drift(still, 13_000)
    val x = drift(still, 17_000)
    val y = drift(still, 23_000)
    Image(
        image, null,
        Modifier.fillMaxSize().graphicsLayer {
            val scale = lerp(MIN_ZOOM, MAX_ZOOM, zoom.value)
            scaleX = scale
            scaleY = scale
            translationX = (x.value - 0.5f) * (scale - 1f) * size.width
            translationY = (y.value - 0.5f) * (scale - 1f) * size.height
        },
        contentScale = ContentScale.Crop,
        // Smooth already, so bilinear is enough; it is drawn every frame.
        filterQuality = FilterQuality.Low,
    )
}

@Composable
private fun drift(still: Boolean, millis: Int): State<Float> =
    if (still) remember { mutableFloatStateOf(0.5f) }
    else rememberInfiniteTransition(label = "drift").animateFloat(
        0f, 1f, infiniteRepeatable(tween(millis, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "drift",
    )

/** Richer colours, held to the darker part of the range in the dark theme and the lighter in light: text reads on any cover. */
private fun readable(dark: Boolean): ColorMatrix {
    val scale = if (dark) 0.49f else 0.32f
    val lift = if (dark) 0f else 173f
    val range = ColorMatrix(
        floatArrayOf(
            scale, 0f, 0f, 0f, lift,
            0f, scale, 0f, 0f, lift,
            0f, 0f, scale, 0f, lift,
            0f, 0f, 0f, 1f, 0f,
        ),
    )
    range *= ColorMatrix().apply { setToSaturation(SATURATION) }
    return range
}

/** [cover] small and blurred, drawn scaled up: cheap to move every frame, and works before Android 12. The last one stays while the next loads. */
@Composable
private fun rememberBlurredCover(cover: Any?, dark: Boolean): State<ImageBitmap?> {
    val context = LocalContext.current
    return produceState<ImageBitmap?>(null, cover, dark) {
        value = if (cover == null) null else withContext(Dispatchers.Default) {
            runCatching {
                val request = ImageRequest.Builder(context).data(cover).allowHardware(false).size(BLUR_PX).build()
                val bitmap = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
                bitmap?.let { blurred(it, dark) }?.asImageBitmap()
            }.getOrNull()
        }
    }
}

/** Three box blurs, which together are close to a Gaussian, in [readable] colours. */
private fun blurred(source: Bitmap, dark: Boolean): Bitmap {
    // Whatever size came back (a cached one may be larger), at most BLUR_PX on its long side.
    val shrink = BLUR_PX.toFloat() / maxOf(source.width, source.height)
    val w = (source.width * shrink).toInt().coerceAtLeast(1)
    val h = (source.height * shrink).toInt().coerceAtLeast(1)
    val small = Bitmap.createScaledBitmap(source, w, h, true)
    var pixels = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
    // Each pass blurs the rows and turns the image on its side, so two of them do both directions.
    repeat(BLUR_PASSES) {
        pixels = blurRowsTransposed(pixels, w, h)
        pixels = blurRowsTransposed(pixels, h, w)
    }
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(readable(dark).values) }
    Canvas(out).drawBitmap(Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888), 0f, 0f, paint)
    return out
}

private fun blurRowsTransposed(pixels: IntArray, w: Int, h: Int): IntArray {
    val out = IntArray(pixels.size)
    val count = BLUR_RADIUS * 2 + 1
    for (y in 0 until h) {
        fun at(x: Int) = pixels[y * w + x.coerceIn(0, w - 1)]
        var r = 0
        var g = 0
        var b = 0
        fun add(pixel: Int, sign: Int) {
            r += sign * (pixel shr 16 and 0xFF)
            g += sign * (pixel shr 8 and 0xFF)
            b += sign * (pixel and 0xFF)
        }
        for (x in -BLUR_RADIUS..BLUR_RADIUS) add(at(x), 1)
        for (x in 0 until w) {
            out[x * h + y] = (0xFF shl 24) or (r / count shl 16) or (g / count shl 8) or (b / count)
            add(at(x + BLUR_RADIUS + 1), 1)
            add(at(x - BLUR_RADIUS), -1)
        }
    }
    return out
}

private const val BLUR_PX = 96
private const val BLUR_RADIUS = 5
private const val BLUR_PASSES = 3
private const val MIN_ZOOM = 1.25f
private const val MAX_ZOOM = 1.9f
private const val SATURATION = 1.8f
private const val READING_VEIL = 0.45f

/** A dissolve between two covers, not a transition of a control, so a duration rather than a motion token. */
private const val FADE_MS = 900
