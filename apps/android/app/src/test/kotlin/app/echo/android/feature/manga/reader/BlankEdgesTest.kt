package app.echo.android.feature.manga.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class BlankEdgesTest {
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()
    private fun bounds(w: Int, h: Int, argb: (Int, Int) -> Int) = contentBounds(w, h, argb).toString()

    @Test
    fun `white and black margins are cut on each side`() {
        assertEquals("10,20,95,180", bounds(100, 200) { x, y -> if (x in 10..94 && y in 20..179) 0xFF808080.toInt() else white })
        assertEquals("5,0,100,200", bounds(100, 200) { x, _ -> if (x >= 5) 0xFF808080.toInt() else black })
    }

    @Test
    fun `noise near white is still blank, drawing to the edge is not`() {
        assertEquals("10,10,90,190", bounds(100, 200) { x, y -> if (x in 10..89 && y in 10..189) black else 0xFFF0F2EE.toInt() })
        assertEquals("0,0,100,200", bounds(100, 200) { x, y -> if ((x + y) % 2 == 0) black else white })
    }

    @Test
    fun `no more than a quarter of a side goes, and a blank page stays whole`() {
        assertEquals("25,50,75,150", bounds(100, 200) { x, y -> if (x in 48..51 && y in 98..101) black else white })
        assertEquals("0,0,100,200", bounds(100, 200) { _, _ -> white })
    }
}
