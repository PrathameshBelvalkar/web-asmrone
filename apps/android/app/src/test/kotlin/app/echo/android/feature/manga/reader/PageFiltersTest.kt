package app.echo.android.feature.manga.reader

import app.echo.data.model.ReaderFilters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageFiltersTest {
    /** What [filters] make of a colour. */
    private fun draw(filters: ReaderFilters, r: Float, g: Float, b: Float): List<Int> {
        val v = filters.colorMatrix()!!.values
        return (0..2).map { row -> (v[row * 5] * r + v[row * 5 + 1] * g + v[row * 5 + 2] * b + v[row * 5 + 4]).coerceIn(0f, 255f).toInt() }
    }

    @Test
    fun `nothing set leaves the page alone`() = assertNull(ReaderFilters().colorMatrix())

    @Test
    fun `invert swaps black and white, grayscale drops the colour`() {
        assertEquals(listOf(0, 0, 0), draw(ReaderFilters(invert = true), 255f, 255f, 255f))
        assertEquals(listOf(255, 255, 255), draw(ReaderFilters(invert = true), 0f, 0f, 0f))
        assertEquals(1, draw(ReaderFilters(grayscale = true), 200f, 30f, 90f).toSet().size)
    }

    @Test
    fun `brightness scales, contrast keeps the middle, warm takes blue away`() {
        assertEquals(listOf(50, 50, 50), draw(ReaderFilters(brightness = -50), 100f, 100f, 100f))
        assertEquals(listOf(127, 127, 127), draw(ReaderFilters(contrast = 50), 127.5f, 127.5f, 127.5f))
        assertEquals(listOf(255, 229, 183), draw(ReaderFilters(warm = true), 255f, 255f, 255f))
    }

    @Test
    fun `filters follow each other, brightness last`() {
        // White turns black, and black stays black however bright.
        assertEquals(listOf(0, 0, 0), draw(ReaderFilters(invert = true, brightness = 50), 255f, 255f, 255f))
        assertEquals(listOf(127, 127, 127), draw(ReaderFilters(invert = true, brightness = -50), 0f, 0f, 0f))
    }
}
