package app.echo.source.threehentai

import app.echo.core.model.manga.MangaPage
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Image addresses of a gallery (`extension/threehentai/mappers.ts`). They load without a Referer. */
public object ThreehentaiMappers {
    public const val MEDIA: String = "https://3-hentai.xyz"
    public const val MEDIA_HOST: String = "3-hentai.xyz"

    /** File type letter in the gallery JSON → file extension. */
    private val EXT = mapOf("j" to "jpg", "w" to "webp", "p" to "png", "g" to "gif")
    private val SAVED_COVER = Regex(Regex.escape(MEDIA) + "/(\\d+)/(?:cover|thumb)\\.\\w+")
    private val ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

    /** Unknown letters fall back to jpg. */
    public fun extOf(letter: String?): String = EXT[letter] ?: "jpg"
    public fun pageUrl(mediaId: String, n: Int, ext: String): String = "$MEDIA/$mediaId/$n.$ext"
    public fun thumbUrl(mediaId: String, n: Int, ext: String): String = "$MEDIA/$mediaId/${n}t.$ext"
    public fun coverUrl(mediaId: String, ext: String): String = "$MEDIA/$mediaId/cover.$ext"

    /**
     * Covers to try after [cover]: the other file types, the small card thumbnail, then the first page's thumbnail and
     * the first page itself (the page list is what the reader uses, so those exist most often).
     */
    public fun coverFallbacks(mediaId: String, cover: String, firstPage: MangaPage?): List<String> = (
        listOf("webp", "jpg").map { coverUrl(mediaId, it) } +
            listOf("webp", "jpg").map { "$MEDIA/$mediaId/thumb.$it" } +
            listOfNotNull(firstPage?.thumb, firstPage?.url)
        ).distinct().filter { it != cover }

    /**
     * Covers to try after a saved [cover] (history, bookmarks), when its page list isn't at hand: the same as
     * [coverFallbacks], with the first page's thumbnail in each file type. None for an address of another kind.
     */
    public fun savedCoverFallbacks(cover: String): List<String> {
        val mediaId = SAVED_COVER.matchEntire(cover)?.groupValues?.get(1) ?: return emptyList()
        return (coverFallbacks(mediaId, cover, null) + listOf("jpg", "webp", "png").map { thumbUrl(mediaId, 1, it) }).filter { it != cover }
    }

    /** Seconds since 1970 → ISO 8601, or null. */
    public fun isoFromUnix(seconds: Double?): String? =
        seconds?.takeIf { it.isFinite() && it > 0 }?.let { ISO.format(Instant.ofEpochMilli((it * 1000).toLong())) }
}
