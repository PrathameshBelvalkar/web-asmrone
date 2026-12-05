package app.echo.source.jnet

import app.echo.core.model.music.Album
import app.echo.core.model.music.Artist
import app.echo.core.model.music.ImageHolder
import app.echo.core.model.music.Playable
import app.echo.core.model.music.Streamable
import app.echo.core.model.music.Track
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlin.math.abs

// jasmr.net answers → Echo albums and tracks (`extension/jnet/mappers.ts`).

/** The text to show, and whether it should be translated. */
public data class PickedText(val text: String, val needsTranslation: Boolean)

/** The localized title and the Japanese original (kept for search). */
public data class AlbumText(val title: String, val originalTitle: String)

public object JnetMappers {
    /** Site language field for each Translation Language code. */
    private val FIELD: Map<String, (Localized) -> String?> = mapOf(
        "en" to Localized::english,
        "ja" to Localized::japanese,
        "zh" to Localized::chinese,
        "ko" to Localized::korean,
        "es" to Localized::spanish,
    )

    /** The sum of track lengths may differ from the file's length by a few seconds. */
    private const val TRACK_SUM_TOLERANCE_SEC = 5.0

    /**
     * The text to show for a localized field: the site's own translation for the chosen language first, then
     * English, then Japanese (to be translated when the target isn't Japanese).
     */
    public fun pickText(value: Localized?, languageCode: String): PickedText {
        val english = clean(value?.english)
        val japanese = clean(value?.japanese)
        val own = FIELD[languageCode]
        if (own != null) {
            val chosen = clean(value?.let(own))
            if (chosen.isNotEmpty()) return PickedText(chosen, false)
            if (english.isNotEmpty()) return PickedText(english, false)
            return PickedText(japanese, languageCode != "ja" && japanese.isNotEmpty())
        }
        // A language the site doesn't provide: translate the English (or Japanese) text.
        val source = english.ifEmpty { japanese }
        return PickedText(source, source.isNotEmpty())
    }

    /** Descriptions are markdown: drop heading marks and blank lines, keep the line breaks. */
    public fun plainDescription(text: String): String =
        text.split("\n").map { it.replace(HEADING, "").trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    /** A duration as seconds: a number is already seconds; text is "1:48:03" or "12:05". */
    public fun durationSeconds(value: JsonPrimitive?): Double? {
        if (value == null || value is kotlinx.serialization.json.JsonNull) return null
        if (!value.isString) return value.doubleOrNull?.takeIf { it.isFinite() && it > 0 }
        return parseSeconds(value.content)
    }

    /** "1:48:03" or "12:05" → seconds, or null. Each part as JavaScript's `Number()` reads it. */
    public fun parseSeconds(text: String?): Double? {
        if (text.isNullOrEmpty()) return null
        val parts = text.split(":").map { jsNumber(it) }
        if (parts.size < 2 || parts.size > 3 || parts.any { it == null || !it.isFinite() || it < 0 }) return null
        return parts.fold(0.0) { total, part -> total * 60 + part!! }
    }

    /** JavaScript `Number(text)` for plain decimal text: blank is 0, anything else unparsable is NaN (null here). */
    private fun jsNumber(text: String): Double? = text.trim().let { if (it.isEmpty()) 0.0 else it.toDoubleOrNull() }

    public fun coverFrom(path: String?): ImageHolder? =
        if (path.isNullOrEmpty()) null else ImageHolder.fromUrl(JnetIds.SITE.toHttpUrl().resolve(path).toString())

    public fun circleArtists(circle: Circle?): List<Artist> {
        val name = clean(circle?.romaji).ifEmpty { clean(circle?.kana) }
        if (name.isEmpty()) return emptyList()
        return listOf(Artist(id = JnetIds.circleArtistId(name), name = name))
    }

    /** Up to four tag names, most useful first, as the album subtitle. */
    public fun tagLine(tags: List<WorkTag>?): String? =
        tags.orEmpty().map { clean(it.english).ifEmpty { clean(it.japanese) } }.filter { it.isNotEmpty() }.take(4)
            .takeIf { it.isNotEmpty() }?.joinToString(" · ")

    /** A work from a list (search, home, related) as an album. */
    public fun summaryToAlbum(work: WorkSummary, text: AlbumText): Album = Album(
        id = JnetIds.workAlbumId(work.rjCode),
        title = text.title,
        cover = coverFrom(work.image),
        artists = circleArtists(work.circle),
        subtitle = tagLine(work.tags),
        releaseDate = null,
        duration = secondsToMs(durationSeconds(work.duration)),
        extras = mapOf(
            "rjCode" to work.rjCode,
            "subtitled" to (work.subtitled ?: false).toString(),
            "originalTitle" to text.originalTitle,
        ),
        isLikeable = false,
        isRadioSupported = false,
        isFollowable = false,
        isShareable = true,
    )

    /** A full work as an album, with its description and track count. */
    public fun videoToAlbum(video: Video, text: AlbumText, description: String?): Album = Album(
        id = JnetIds.workAlbumId(video.rjCode),
        title = text.title,
        cover = coverFrom(video.thumbnail),
        artists = circleArtists(video.circle),
        subtitle = tagLine(video.tags),
        description = description,
        releaseDate = null,
        trackCount = maxOf(1, video.tracks?.size ?: 1).toLong(),
        duration = secondsToMs(parseSeconds(video.duration)),
        extras = mapOf(
            "rjCode" to video.rjCode,
            "subtitled" to (video.subtitled ?: false).toString(),
            "originalTitle" to text.originalTitle,
        ),
        isLikeable = false,
        isRadioSupported = false,
        isFollowable = false,
        isShareable = true,
    )

    /**
     * The tracks of a work. All of them play from the work's one audio file, so each track starts at the sum of the
     * lengths before it (`extras.start`, `extras.end`, in seconds). When those lengths don't add up to the file's
     * length, the file is treated as one track instead of guessing offsets.
     */
    public fun videoToTracks(video: Video, album: Album, trackTitles: List<String>): List<Track> {
        val totalSec = parseSeconds(video.duration)
        val list = video.tracks.orEmpty()
        val sum = list.sumOf { it.length }
        val streamables = video.source?.let { listOf(Streamable.server(JnetIds.streamId(JnetIds.SITE.toHttpUrl().resolve(it).toString()), 0)) }
            .orEmpty()
        val consistent = list.isNotEmpty() && totalSec != null && list.all { it.length > 0 } &&
            abs(sum - totalSec) <= TRACK_SUM_TOLERANCE_SEC

        fun track(id: String, title: String, duration: Long?, extras: Map<String, String>) = Track(
            id = id, title = title, cover = album.cover, album = album, artists = album.artists, duration = duration,
            extras = extras, isPlayable = Playable.Yes, streamables = streamables,
            isRadioSupported = false, isLikeable = false, isHideable = false,
        )

        if (!consistent) {
            return listOf(
                track(JnetIds.trackId(video.rjCode, 0), album.title, secondsToMs(totalSec), mapOf("start" to "0", "chapter" to "0")),
            )
        }
        var offset = 0.0
        return list.mapIndexed { index, t ->
            val start = offset
            offset += t.length
            val end = minOf(offset, totalSec!!)
            track(
                JnetIds.trackId(video.rjCode, index),
                trackTitles.getOrNull(index)?.takeIf { it.isNotEmpty() } ?: "Track ${index + 1}",
                secondsToMs(t.length),
                mapOf("start" to jsNumberText(start), "end" to jsNumberText(end), "chapter" to index.toString()),
            )
        }
    }

    /** `Math.round(seconds * 1000)`, or null for nothing or zero. */
    public fun secondsToMs(seconds: Double?): Long? =
        if (seconds != null && seconds > 0) Math.floor(seconds * 1000 + 0.5).toLong() else null

    /** JavaScript `String(n)`: `3138`, not `3138.0`. */
    public fun jsNumberText(n: Double): String = if (n == Math.floor(n) && abs(n) < 1e21) n.toLong().toString() else n.toString()

    private fun clean(value: String?): String = value?.trim().orEmpty()

    private val HEADING = Regex("^#{1,6}\\s*")
}
