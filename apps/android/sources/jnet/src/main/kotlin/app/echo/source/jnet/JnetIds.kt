package app.echo.source.jnet

import app.echo.core.text.decodeURIComponent
import app.echo.core.text.encodeURIComponent
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Base64

/**
 * jasmr.net ids (`extension/jnet/constants.ts`). Ids from this source start with `jnet:` so the router sends them
 * here. Album = work (RJ code), track = one track of a work, circle = artist.
 */
public object JnetIds {
    public const val PREFIX: String = "jnet:"
    public const val SITE: String = "https://www.jasmr.net"

    public fun isJnetId(id: String): Boolean = id.startsWith(PREFIX)
    public fun workAlbumId(code: String): String = "$PREFIX$code"
    public fun trackId(code: String, index: Int): String = "$PREFIX$code#$index"
    public fun circleArtistId(name: String): String = "${PREFIX}circle:${encodeURIComponent(name)}"

    /** Stream id: the audio file's address, base64url-encoded (no padding, as Node's `base64url`). */
    public fun streamId(url: String): String =
        "${PREFIX}m:${Base64.getUrlEncoder().withoutPadding().encodeToString(url.toByteArray(Charsets.UTF_8))}"

    /** The audio address inside a stream id, or null when the id isn't ours or the address isn't on the site. */
    public fun decodeStreamId(id: String): String? {
        val encoded = STREAM_ID.matchEntire(id)?.groupValues?.get(1) ?: return null
        val url = try {
            String(Base64.getUrlDecoder().decode(encoded), Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            return null
        }
        val parsed = url.toHttpUrlOrNull() ?: return null
        val origin = "${parsed.scheme}://${parsed.host}" + if (parsed.port == 443) "" else ":${parsed.port}"
        return url.takeIf { origin == SITE && MEDIA.containsMatchIn(parsed.encodedPath) }
    }

    /** The work code inside an album or track id (`jnet:RJ01670247` or `jnet:RJ01670247#2`). */
    public fun workCodeOf(id: String): String = id.removePrefix(PREFIX).substringBefore('#')

    /** The circle name inside an artist id (`jnet:circle:<name>`), or null. */
    public fun circleNameOf(id: String): String? {
        val prefix = "${PREFIX}circle:"
        return if (id.startsWith(prefix)) decodeURIComponent(id.removePrefix(prefix)) else null
    }

    /** A work is one audio file, or one video file (then only its sound is played). */
    private val MEDIA = Regex("^/media/(?:audio|video)/")
    private val STREAM_ID = Regex("^jnet:m:([A-Za-z0-9_-]+)$")
}
