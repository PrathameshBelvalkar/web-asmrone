package app.echo.source.jasmr

import java.util.Base64

/**
 * japaneseasmr.com ids (`extension/jasmr/constants.ts`). Ids from this source start with `jasmr:`; asmr.one ids have
 * no prefix.
 */
public object JasmrIds {
    public const val PREFIX: String = "jasmr:"
    public const val SITE: String = "https://japaneseasmr.com"

    /** Sent with every site and stream request. The stream hosts refuse requests without this Referer. */
    public const val REFERER: String = "$SITE/"

    /** japaneseasmr keeps a browser User-Agent, as in Node (its stream hosts expect one). */
    public const val USER_AGENT: String =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36"

    public fun isJasmrId(id: String): Boolean = id.startsWith(PREFIX)

    /** Work = album. Work ids are the numbers in the post URL. */
    public fun workAlbumId(workId: String): String = "$PREFIX$workId"

    /** Chapter = track. `#n` is the chapter index in the work's list. */
    public fun chapterTrackId(workId: String, index: Int): String = "$PREFIX$workId#$index"

    /** Circle = artist: the path segment of the circle's category page, as it appears in the link. */
    public fun artistId(slug: String): String = "${PREFIX}cat:$slug"

    /** Streamable id: the HLS playlist URL, base64url-encoded (no padding). */
    public fun streamId(url: String): String =
        "${PREFIX}m3u8:${Base64.getUrlEncoder().withoutPadding().encodeToString(url.toByteArray(Charsets.UTF_8))}"

    public fun workIdOf(id: String): String = id.removePrefix(PREFIX).substringBefore('#')

    public data class ChapterId(val workId: String, val index: Int)

    public fun parseChapterId(id: String): ChapterId? =
        CHAPTER.matchEntire(id)?.let { ChapterId(it.groupValues[1], it.groupValues[2].toInt()) }

    public fun parseArtistId(id: String): String? = ARTIST.matchEntire(id)?.groupValues?.get(1)

    /** The playlist URL inside a stream id, or null when the id is not ours or is not https. */
    public fun decodeStreamId(id: String): String? {
        val encoded = STREAM.matchEntire(id)?.groupValues?.get(1) ?: return null
        val url = try {
            String(Base64.getUrlDecoder().decode(encoded), Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            return null
        }
        return url.takeIf { it.startsWith("https://") }
    }

    private val CHAPTER = Regex("^jasmr:(\\d+)#(\\d+)$")
    private val ARTIST = Regex("^jasmr:cat:(.+)$")
    private val STREAM = Regex("^jasmr:m3u8:([A-Za-z0-9_-]+)$")
}
