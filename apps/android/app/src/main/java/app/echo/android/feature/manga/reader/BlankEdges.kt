package app.echo.android.feature.manga.reader

import android.graphics.Bitmap
import coil3.size.Size
import coil3.transform.Transformation
import kotlin.math.abs

/** "Crop borders" (2.8): cuts the blank white or black margin off a page. */
internal object CropBorders : Transformation() {
    override val cacheKey: String = "crop-borders"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val pixels = IntArray(input.width * input.height)
        input.getPixels(pixels, 0, input.width, 0, 0, input.width, input.height)
        val r = contentBounds(input.width, input.height) { x, y -> pixels[y * input.width + x] }
        if (r.left == 0 && r.top == 0 && r.right == input.width && r.bottom == input.height) return input
        return Bitmap.createBitmap(input, r.left, r.top, r.width(), r.height())
    }
}

internal class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun width() = right - left
    fun height() = bottom - top
    override fun toString() = "$left,$top,$right,$bottom"
}

/**
 * The part of a page inside its blank edges: lines from each side that are all one shade (white, or black), up to
 * [MAX_TRIM] of the side. A page that is blank right through is left whole. [argb] gives a pixel.
 */
internal fun contentBounds(width: Int, height: Int, argb: (x: Int, y: Int) -> Int): Bounds {
    fun luma(color: Int) = ((color shr 16 and 0xFF) * 299 + (color shr 8 and 0xFF) * 587 + (color and 0xFF) * 114) / 1000

    /** How many of [count] lines, in order, are blank. [at] gives the pixel [i] along line [line]. */
    fun blankLines(count: Int, length: Int, at: (line: Int, i: Int) -> Int): Int {
        val paper = if (luma(at(0, length / 2)) > 127) 255 else 0
        val step = (length / SAMPLES).coerceAtLeast(1)
        for (line in 0 until count) {
            var odd = 0
            var seen = 0
            var i = 0
            while (i < length) {
                if (abs(luma(at(line, i)) - paper) > TOLERANCE) odd++
                seen++
                i += step
            }
            // A speck of dust is not content.
            if (odd > seen * DUST) return line
        }
        return count
    }

    val maxX = (width * MAX_TRIM).toInt()
    val maxY = (height * MAX_TRIM).toInt()
    if (width < 3 || height < 3) return Bounds(0, 0, width, height)
    val top = blankLines(height, width) { line, i -> argb(i, line) }
    if (top == height) return Bounds(0, 0, width, height)
    val bottom = blankLines(height, width) { line, i -> argb(i, height - 1 - line) }
    val left = blankLines(width, height) { line, i -> argb(line, i) }
    val right = blankLines(width, height) { line, i -> argb(width - 1 - line, i) }
    return Bounds(left.coerceAtMost(maxX), top.coerceAtMost(maxY), width - right.coerceAtMost(maxX), height - bottom.coerceAtMost(maxY))
}

private const val MAX_TRIM = 0.25f
/** JPEG noise round pure white and black. */
private const val TOLERANCE = 30
private const val SAMPLES = 400
private const val DUST = 0.005f
