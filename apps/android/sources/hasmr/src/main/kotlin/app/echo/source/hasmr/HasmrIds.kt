package app.echo.source.hasmr

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Base64

/**
 * hentaiasmr.moe ids (`extension/hasmr/constants.ts`). Ids from this source start with `hasmr:`. Album = work (its
 * page's name: `rj01742594` or `rj305210-<title>`; one code can have several pages), track = one MP3 of a work, actor and circle = artists.
 */
public object HasmrIds {
    public const val PREFIX: String = "hasmr:"
    public const val SITE: String = "https://hentaiasmr.moe"

    /**
     * Where a work's audio may come from: the site's own servers (`cdn`, `cdn3`, `cdn16`, `cdn-otome`, …) and the
     * one outside media server its player uses.
     */
    private val AUDIO_HOST = Regex("^(?:[a-z0-9-]+\\.hentaiasmr\\.moe|raw\\.kiko-play-niptan\\.one)$")
    private val AUDIO_FILE = Regex("\\.(?:mp3|m4a)$", RegexOption.IGNORE_CASE)

    /** The address, escaped, when it is an audio file on one of the allowed servers; null for anything else. */
    public fun audioUrl(value: String): String? {
        val url = value.toHttpUrlOrNull() ?: return null
        val ok = url.scheme == "https" && url.port == 443 && AUDIO_HOST.matches(url.host) && AUDIO_FILE.containsMatchIn(url.encodedPath)
        return url.toString().takeIf { ok }
    }

    public fun isHasmrId(id: String): Boolean = id.startsWith(PREFIX)
    public fun workAlbumId(slug: String): String = "$PREFIX$slug"
    public fun trackId(slug: String, index: Int): String = "$PREFIX$slug#$index"
    public fun actorArtistId(slug: String): String = "${PREFIX}actor:$slug"
    public fun categoryArtistId(slug: String): String = "${PREFIX}cat:$slug"

    /** Stream id: the MP3's address, base64url-encoded (no padding). */
    public fun streamId(url: String): String =
        "${PREFIX}m:${Base64.getUrlEncoder().withoutPadding().encodeToString(url.toByteArray(Charsets.UTF_8))}"

    /** The MP3 address inside a stream id, or null unless it is one of the site's own audio files. */
    public fun decodeStreamId(id: String): String? {
        val encoded = STREAM_ID.matchEntire(id)?.groupValues?.get(1) ?: return null
        val url = try {
            String(Base64.getUrlDecoder().decode(encoded), Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            return null
        }
        return audioUrl(url)
    }

    /** The work slug inside an album or track id (`hasmr:rj01742594` or `hasmr:rj01742594#2`). */
    public fun workSlugOf(id: String): String = id.removePrefix(PREFIX).substringBefore('#')

    /** `new URL(href, base)`: null when it can't be resolved. */
    internal fun resolve(base: String, href: String): HttpUrl? = base.toHttpUrlOrNull()?.resolve(href)

    private val STREAM_ID = Regex("^hasmr:m:([A-Za-z0-9_-]+)$")
}
