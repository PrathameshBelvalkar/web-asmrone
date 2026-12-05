package app.echo.android.download

import java.io.OutputStream

/** A JPEG's size and colour parts (1 grey, 3 colour, 4 print colours), read from its frame header; null for anything else. */
internal data class JpegInfo(val width: Int, val height: Int, val components: Int) {
    companion object {
        fun of(bytes: ByteArray): JpegInfo? {
            fun u8(i: Int) = bytes[i].toInt() and 0xFF
            fun u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
            if (bytes.size < 4 || u8(0) != 0xFF || u8(1) != 0xD8) return null
            var i = 2
            while (i + 9 < bytes.size) {
                if (u8(i) != 0xFF) return null
                val marker = u8(i + 1)
                when {
                    marker == 0xFF -> { i++; continue } // padding
                    marker == 0x01 || marker in 0xD0..0xD7 -> { i += 2; continue } // no length
                    // SOF0–SOF15 but not DHT (C4), JPG (C8) or DAC (CC).
                    marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC -> {
                        val info = JpegInfo(height = u16(i + 5), width = u16(i + 7), components = u8(i + 9))
                        return info.takeIf { it.width > 0 && it.height > 0 }
                    }
                    marker == 0xDA || marker == 0xD9 -> return null // the image data, with no frame header before it
                }
                i += 2 + u16(i + 2)
            }
            return null
        }
    }
}

/**
 * Writes a PDF with one image per page, as it goes (nothing but the object offsets is kept). JPEGs go in as they are:
 * no quality is lost and the file is as big as the images.
 */
internal class PdfWriter(private val out: OutputStream, private val title: String) {
    private var written = 0L
    /** Object n starts at offsets[n - 1]. 1 catalog, 2 page tree, 3 info; then three per page. */
    private val offsets = ArrayList<Long>(List(FIRST_PAGE_OBJECT - 1) { 0L })
    private var pages = 0

    init {
        // The second line tells tools the file is binary.
        raw("%PDF-1.4\n%".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))
    }

    fun addJpeg(jpeg: ByteArray, info: JpegInfo) {
        val page = FIRST_PAGE_OBJECT + pages * OBJECTS_PER_PAGE
        val content = page + 1
        val image = page + 2
        // Every page as wide as A4, as tall as its image makes it.
        val height = Math.round(PAGE_WIDTH.toDouble() * info.height / info.width).coerceAtLeast(1)
        val draw = "q $PAGE_WIDTH 0 0 $height 0 0 cm /Im0 Do Q"
        obj(page, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $PAGE_WIDTH $height] /Resources << /XObject << /Im0 $image 0 R >> >> /Contents $content 0 R >>")
        obj(content, "<< /Length ${draw.length} >>\nstream\n$draw\nendstream")
        offsets.add(written)
        val space = if (info.components == 1) "/DeviceGray" else "/DeviceRGB"
        text(
            "$image 0 obj\n<< /Type /XObject /Subtype /Image /Width ${info.width} /Height ${info.height} /ColorSpace $space " +
                "/BitsPerComponent 8 /Filter /DCTDecode /Length ${jpeg.size} >>\nstream\n",
        )
        raw(jpeg)
        text("\nendstream\nendobj\n")
        pages++
    }

    /** The page list and the table of objects. The stream stays open. */
    fun finish() {
        val kids = (0 until pages).joinToString(" ") { "${FIRST_PAGE_OBJECT + it * OBJECTS_PER_PAGE} 0 R" }
        fixed(1, "<< /Type /Catalog /Pages 2 0 R >>")
        fixed(2, "<< /Type /Pages /Count $pages /Kids [$kids] >>")
        // UTF-16 with a byte-order mark: titles are often Japanese.
        val hex = (Char(0xFEFF) + title).toByteArray(Charsets.UTF_16BE).joinToString("") { "%02X".format(it) }
        fixed(3, "<< /Title <$hex> /Producer (Nekohub) >>")
        val table = written
        text("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { text("%010d 00000 n \n".format(java.util.Locale.ROOT, it)) }
        text("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R /Info 3 0 R >>\nstartxref\n$table\n%%EOF\n")
        out.flush()
    }

    private fun fixed(n: Int, body: String) {
        offsets[n - 1] = written
        text("$n 0 obj\n$body\nendobj\n")
    }

    private fun obj(n: Int, body: String) {
        check(n == offsets.size + 1)
        offsets.add(written)
        text("$n 0 obj\n$body\nendobj\n")
    }

    private fun text(s: String) = raw(s.toByteArray(Charsets.ISO_8859_1))

    private fun raw(bytes: ByteArray) {
        out.write(bytes)
        written += bytes.size
    }

    private companion object {
        const val FIRST_PAGE_OBJECT = 4
        const val OBJECTS_PER_PAGE = 3
        const val PAGE_WIDTH = 595
    }
}

/** A file name for [title]: no characters file systems refuse, not too long, never empty. */
internal fun pdfFileName(title: String): String {
    val clean = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().trim('.').take(MAX_NAME).trim()
    return "${clean.ifEmpty { "gallery" }}.pdf"
}

private const val MAX_NAME = 80
