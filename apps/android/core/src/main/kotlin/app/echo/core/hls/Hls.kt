package app.echo.core.hls

import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * HLS helpers (`lib/hls.ts`, `extension/jasmr/parsers/playlist.ts`). The phone plays playlists directly
 * with ExoPlayer, so the Node proxy's URI rewriting has no counterpart here.
 */
public object Hls {
    /** True for an HLS playlist, by content type or by the `.m3u8` path. */
    public fun isPlaylist(url: String, contentType: String?): Boolean {
        if (contentType != null && contentType.lowercase().contains("mpegurl")) return true
        return url.toHttpUrl().encodedPath.lowercase().endsWith(".m3u8")
    }

    /** What [read] found in a playlist. */
    public sealed interface Playlist {
        /** A media playlist: the sum of its `#EXTINF` durations, rounded to the millisecond. */
        public data class Media(val seconds: Double) : Playlist

        /** A master playlist: the absolute address of its first variant. */
        public data class Master(val variant: String) : Playlist
    }

    /**
     * The total length of a media playlist, or the first variant of a master playlist. Null when it has
     * neither. (jasmr reads a work's length this way.)
     */
    public fun read(text: String, url: String): Playlist? {
        val lines = text.split(LINE_BREAK).map { it.trim() }
        val variantAt = lines.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF") }
        if (variantAt >= 0) {
            val next = lines.drop(variantAt + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                ?: return null
            val resolved = url.toHttpUrl().resolve(next) ?: throw IllegalArgumentException("Invalid URL: $next")
            return Playlist.Master(resolved.toString())
        }
        var seconds = 0.0
        var found = false
        for (line in lines) {
            val match = EXTINF.find(line) ?: continue
            // Number('1.2.3') is NaN in JavaScript, and NaN poisons the sum the same way here.
            seconds += match.groupValues[1].toDoubleOrNull() ?: Double.NaN
            found = true
        }
        // Rounded to the millisecond: adding many fractional durations leaves float noise.
        return if (found) Playlist.Media(jsRound(seconds * 1000) / 1000.0) else null
    }

    /** JavaScript's `Math.round`: halves go up (towards +∞), NaN stays NaN. */
    private fun jsRound(x: Double): Double = if (x.isNaN() || x.isInfinite()) x else Math.floor(x + 0.5)

    private val LINE_BREAK = Regex("\r?\n")
    private val EXTINF = Regex("""^#EXTINF:([\d.]+)""")
}
