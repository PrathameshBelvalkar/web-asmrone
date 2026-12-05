@file:OptIn(ExperimentalSerializationApi::class)

package app.echo.core.model.music

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

// Streams (`models/echo/streamable.ts`) and lyrics (`models/echo/lyrics.ts`), plus StreamRequest:
// what the phone's player is handed, since it plays sources directly (no `/api/proxy`).

@Serializable
public enum class StreamableType { Background, Server, Subtitle }

@Serializable
public enum class SubtitleType { VTT, SRT, ASS }

@Serializable
public enum class SourceType { Progressive, HLS, DASH }

/** A playable stream reference on a track; resolved to a [StreamMedia] when played. */
@Serializable
public data class Streamable(
    val id: String,
    val quality: Int,
    val type: StreamableType,
    val title: String? = null,
    val extras: Extras = emptyMap(),
) {
    public companion object {
        /** `Streamable.server()` / `serverStreamable`. */
        public fun server(id: String, quality: Int, title: String? = null): Streamable =
            Streamable(id, quality, StreamableType.Server, title)
    }
}

@Serializable
@JsonClassDiscriminator("sourceKind")
public sealed interface StreamSource {
    @Serializable
    @SerialName("Http")
    public data class Http(
        val request: NetworkRequest,
        val type: SourceType = SourceType.Progressive,
        val decryption: String? = null,
        val quality: Int = 0,
        val title: String? = null,
        val isVideo: Boolean = false,
        val isLive: Boolean = false,
    ) : StreamSource
}

@Serializable
@JsonClassDiscriminator("mediaKind")
public sealed interface StreamMedia {
    @Serializable
    @SerialName("Server")
    public data class Server(val sources: List<StreamSource>, val merged: Boolean = false) : StreamMedia

    @Serializable
    @SerialName("Subtitle")
    public data class Subtitle(val url: String, val type: SubtitleType) : StreamMedia

    @Serializable
    @SerialName("Background")
    public data class Background(val request: NetworkRequest) : StreamMedia

    public companion object {
        /** `serverMedia(url)`: one direct progressive source. */
        public fun server(url: String): StreamMedia =
            Server(listOf(StreamSource.Http(NetworkRequest(url))))
    }
}

/**
 * What the player opens: an address, the headers it needs (Referer, User-Agent), its type, and for a
 * chapter inside one long file (jasmr, jnet) where the chapter starts and ends.
 */
@Serializable
public data class StreamRequest(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val type: Type = Type.PROGRESSIVE,
    val startMs: Long? = null,
    val endMs: Long? = null,
) {
    @Serializable
    public enum class Type { PROGRESSIVE, HLS }
}

@Serializable
public data class LyricLine(val text: String, val startTime: Long, val endTime: Long)

@Serializable
@JsonClassDiscriminator("kind")
public sealed interface Lyric {
    @Serializable @SerialName("Simple")
    public data class Simple(val text: String) : Lyric

    @Serializable @SerialName("Timed")
    public data class Timed(val list: List<LyricLine>, val fillTimeGaps: Boolean) : Lyric

    @Serializable @SerialName("WordByWord")
    public data class WordByWord(val list: List<List<LyricLine>>, val fillTimeGaps: Boolean) : Lyric
}

@Serializable
public data class Lyrics(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val lyrics: Lyric? = null,
    val extras: Extras = emptyMap(),
)
