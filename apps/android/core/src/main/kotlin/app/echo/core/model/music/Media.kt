@file:OptIn(ExperimentalSerializationApi::class)

package app.echo.core.model.music

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.JsonContentPolymorphicSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// Media items of the Echo `common` slice (`models/echo/media.ts`). Constructor defaults are the
// factories' defaults (`makeAlbum`, `makeTrack`, …): `background` defaults to `cover`, and so on.
//
// Every item carries `kind` as a real field, as the TypeScript objects do, so an Album inside a Track
// encodes with `"kind": "Album"` too. EchoMediaItem picks the class from that field.

@Serializable
public enum class AlbumType { PreRelease, Single, EP, LP, Compilation, Show, Book }

@Serializable
public enum class TrackType { Song, Podcast, VideoSong, Video, HorizontalVideo }

@Serializable(with = EchoMediaItemSerializer::class)
public sealed interface EchoMediaItem {
    public val kind: String
    public val id: String
    public val extras: Extras
}

/** Albums, playlists and radios: lists of tracks. */
public sealed interface MediaList : EchoMediaItem {
    public val title: String
    public val cover: ImageHolder?
    public val trackCount: Long?
}

internal object EchoMediaItemSerializer : JsonContentPolymorphicSerializer<EchoMediaItem>(EchoMediaItem::class) {
    override fun selectDeserializer(element: JsonElement): DeserializationStrategy<EchoMediaItem> =
        when (val kind = element.jsonObject["kind"]?.jsonPrimitive?.content) {
            "Artist" -> Artist.serializer()
            "Album" -> Album.serializer()
            "Playlist" -> Playlist.serializer()
            "Radio" -> Radio.serializer()
            "Track" -> Track.serializer()
            else -> throw SerializationException("Unknown media kind: $kind")
        }
}

@Serializable
public data class Artist(
    override val id: String,
    val name: String,
    val cover: ImageHolder? = null,
    val bio: String? = null,
    val background: ImageHolder? = cover,
    val banners: List<ImageHolder> = emptyList(),
    val subtitle: String? = null,
    override val extras: Extras = emptyMap(),
    val isRadioSupported: Boolean = true,
    val isFollowable: Boolean = true,
    val isSaveable: Boolean = true,
    val isLikeable: Boolean = false,
    val isHideable: Boolean = false,
    val isShareable: Boolean = true,
) : EchoMediaItem {
    override val kind: String = "Artist"
}

@Serializable
public data class Album(
    override val id: String,
    override val title: String,
    val type: AlbumType? = null,
    override val cover: ImageHolder? = null,
    val artists: List<Artist> = emptyList(),
    override val trackCount: Long? = null,
    val duration: Long? = null,
    val releaseDate: EchoDate? = null,
    val description: String? = null,
    val background: ImageHolder? = cover,
    val label: String? = null,
    val isExplicit: Boolean = false,
    val subtitle: String? = null,
    override val extras: Extras = emptyMap(),
    val isRadioSupported: Boolean = true,
    val isFollowable: Boolean = false,
    val isSaveable: Boolean = true,
    val isLikeable: Boolean = false,
    val isHideable: Boolean = false,
    val isShareable: Boolean = true,
) : MediaList {
    override val kind: String = "Album"

    /** Kotlin `subtitleWithOutE`: the subtitle, else the artist names. */
    public val subtitleWithOutE: String? get() = subtitle ?: artists.joinToString(", ") { it.name }.trim().ifBlank { null }
}

@Serializable
public data class Playlist(
    override val id: String,
    override val title: String,
    val isEditable: Boolean,
    val isPrivate: Boolean = true,
    override val cover: ImageHolder? = null,
    val authors: List<Artist> = emptyList(),
    override val trackCount: Long? = null,
    val duration: Long? = null,
    val creationDate: EchoDate? = null,
    val description: String? = null,
    val background: ImageHolder? = cover,
    val subtitle: String? = null,
    override val extras: Extras = emptyMap(),
    val isRadioSupported: Boolean = true,
    val isFollowable: Boolean = false,
    val isSaveable: Boolean = true,
    val isLikeable: Boolean = false,
    val isHideable: Boolean = false,
    val isShareable: Boolean = true,
) : MediaList {
    override val kind: String = "Playlist"
}

/** Radio: the Kotlin API sets isRadioSupported = false and background = null in the body (not serialised). */
@Serializable
public data class Radio(
    override val id: String,
    override val title: String,
    override val cover: ImageHolder? = null,
    val authors: List<Artist> = emptyList(),
    override val trackCount: Long? = null,
    val description: String? = null,
    val subtitle: String? = null,
    override val extras: Extras = emptyMap(),
    val isFollowable: Boolean = false,
    val isSaveable: Boolean = false,
    val isLikeable: Boolean = false,
    val isHideable: Boolean = false,
    val isShareable: Boolean = true,
) : MediaList {
    override val kind: String = "Radio"
}

@Serializable
@JsonClassDiscriminator("kind")
public sealed interface Playable {
    @Serializable @SerialName("Yes")
    public data object Yes : Playable

    @Serializable @SerialName("RegionLocked")
    public data object RegionLocked : Playable

    @Serializable @SerialName("Unreleased")
    public data object Unreleased : Playable

    @Serializable @SerialName("No")
    public data class No(val reason: String) : Playable
}

@Serializable
public data class Track(
    override val id: String,
    val title: String,
    val type: TrackType = TrackType.Song,
    val cover: ImageHolder? = null,
    val artists: List<Artist> = emptyList(),
    val album: Album? = null,
    /** Milliseconds. */
    val duration: Long? = null,
    val playedDuration: Long? = null,
    val plays: Long? = null,
    val releaseDate: EchoDate? = null,
    val description: String? = null,
    val background: ImageHolder? = cover,
    val genres: List<String> = emptyList(),
    val isrc: String? = null,
    val albumOrderNumber: Long? = null,
    val albumDiscNumber: Long? = null,
    val playlistAddedDate: EchoDate? = null,
    val isExplicit: Boolean = false,
    val subtitle: String? = null,
    override val extras: Extras = emptyMap(),
    val isPlayable: Playable = Playable.Yes,
    val streamables: List<Streamable> = emptyList(),
    val isRadioSupported: Boolean = true,
    val isFollowable: Boolean = false,
    val isSaveable: Boolean = true,
    val isLikeable: Boolean = true,
    val isHideable: Boolean = true,
    val isShareable: Boolean = true,
) : EchoMediaItem {
    override val kind: String = "Track"

    /** The streamables of type Server (`Track.servers`). */
    public val servers: List<Streamable> get() = streamables.filter { it.type == StreamableType.Server }

    /** Kotlin `subtitleWithOutE`: the subtitle, else "duration • artists". */
    public val subtitleWithOutE: String?
        get() {
            if (subtitle != null) return subtitle
            val artists = artists.joinToString(", ") { it.name }
            val text = buildString {
                if (duration != null) append(durationString(duration))
                if (artists.isNotBlank()) {
                    if (duration != null) append(" • ")
                    append(artists)
                }
            }
            return text.trim().ifBlank { null }
        }

    /** Kotlin `subtitleWithE`: a 🅴 prefix when explicit, then [subtitleWithOutE]. */
    public val subtitleWithE: String?
        get() = ((if (isExplicit) "🅴 " else "") + (subtitleWithOutE ?: "")).trim().ifBlank { null }
}

/** Kotlin `Long.toDurationString()`: "mm:ss", or "hh:mm:ss" from one hour. Input is milliseconds. */
public fun durationString(ms: Long): String {
    val seconds = ms / 1000
    val minutes = seconds / 60
    val hours = minutes / 60
    fun pad(n: Long) = n.toString().padStart(2, '0')
    val head = if (hours > 0) "${pad(hours)}:" else ""
    return "$head${pad(minutes % 60)}:${pad(seconds % 60)}"
}
