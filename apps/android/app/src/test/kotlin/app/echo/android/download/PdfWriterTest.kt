package app.echo.android.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class PdfWriterTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /** SOI, an APP0 of 4 bytes, then a baseline or progressive frame header. */
    private fun jpeg(width: Int, height: Int, parts: Int, sof: Int = 0xC0) = bytes(
        0xFF, 0xD8, 0xFF, 0xE0, 0, 4, 1, 2, 0xFF, sof, 0, 17, 8, height shr 8, height and 255, width shr 8, width and 255, parts, 1, 2, 3, 0xFF, 0xD9,
    )

    @Test
    fun `a jpeg's size comes from its frame header`() {
        assertEquals(JpegInfo(1280, 1807, 3), JpegInfo.of(jpeg(1280, 1807, 3)))
        assertEquals(JpegInfo(800, 600, 1), JpegInfo.of(jpeg(800, 600, 1, sof = 0xC2)))
        assertNull(JpegInfo.of(bytes(0x89, 0x50, 0x4E, 0x47, 1, 2, 3, 4, 5, 6, 7, 8)))
        assertNull(JpegInfo.of(bytes(0xFF, 0xD8, 0xFF, 0xDA, 0, 4, 1, 2, 3, 4, 5, 6)))
        assertNull(JpegInfo.of(ByteArray(0)))
    }

    @Test
    fun `every object is where the table says, and the images are untouched`() {
        val out = ByteArrayOutputStream()
        val first = jpeg(1000, 1500, 3)
        val second = jpeg(500, 400, 1)
        PdfWriter(out, "漫画 (1)").apply {
            addJpeg(first, JpegInfo.of(first)!!)
            addJpeg(second, JpegInfo.of(second)!!)
            finish()
        }
        val pdf = String(out.toByteArray(), Charsets.ISO_8859_1)
        val table = Regex("startxref\n(\\d+)\n").find(pdf)!!.groupValues[1].toInt()
        val rows = pdf.substring(table).lines().drop(3).takeWhile { it.endsWith(" n ") }
        assertEquals(9, rows.size)
        rows.forEachIndexed { i, row -> assertTrue(pdf.startsWith("${i + 1} 0 obj\n", row.take(10).toInt())) }
        assertTrue("/Count 2 /Kids [4 0 R 7 0 R]" in pdf)
        assertTrue("/MediaBox [0 0 595 893]" in pdf && "/MediaBox [0 0 595 476]" in pdf)
        assertTrue("/DeviceGray" in pdf && "/DeviceRGB" in pdf)
        assertTrue("/Title <FEFF6F2B753B0020002800310029>" in pdf)
        assertTrue(String(first, Charsets.ISO_8859_1) in pdf && pdf.endsWith("%%EOF\n"))
    }

    @Test
    fun `file names drop what file systems refuse`() {
        assertEquals("[A] B C.pdf", pdfFileName("[A] B/C?"))
        assertEquals("gallery.pdf", pdfFileName(" /// "))
        assertEquals(84, pdfFileName("x".repeat(300)).length)
    }
}
