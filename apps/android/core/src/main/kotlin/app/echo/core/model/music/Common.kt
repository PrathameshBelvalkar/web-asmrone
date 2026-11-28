@file:OptIn(ExperimentalSerializationApi::class)

package app.echo.core.model.music

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator
import java.util.Calendar

// Shared value types of the Echo `common` slice (`models/echo/common.ts`). Field names match the
// TypeScript (and the original Kotlin extension API), so encoded JSON compares one to one.

public typealias Extras = Map<String, String>

@Serializable
public enum class HttpMethod { GET, POST, PUT, DELETE, PATCH, HEAD, OPTIONS, TRACE, CONNECT }

@Serializable
public data class NetworkRequest(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val method: HttpMethod = HttpMethod.GET,
    val bodyBase64: String? = null,
)

@Serializable
@JsonClassDiscriminator("kind")
public sealed interface ImageHolder {
    @Serializable
    @SerialName("NetworkRequest")
    public data class Network(val request: NetworkRequest, val crop: Boolean = false) : ImageHolder

    @Serializable
    @SerialName("ResourceUri")
    public data class ResourceUri(val uri: String, val crop: Boolean = false) : ImageHolder

    @Serializable
    @SerialName("ResourceId")
    public data class ResourceId(val resId: Int, val crop: Boolean = false) : ImageHolder

    @Serializable
    @SerialName("HexColor")
    public data class HexColor(val hex: String) : ImageHolder {
        init {
            require(HEX.matches(hex)) { "Invalid hex color format: $hex. Use #RRGGBB or #AARRGGBB." }
        }

        private companion object {
            val HEX = Regex("^#([A-Fa-f0-9]{6}|[A-Fa-f0-9]{8})$")
        }
    }

    public companion object {
        /** Image from a URL. [crop] defaults to false, as in Kotlin's `toImageHolder`. */
        public fun fromUrl(url: String, headers: Map<String, String> = emptyMap(), crop: Boolean = false): ImageHolder =
            Network(NetworkRequest(url, headers), crop)
    }
}

/** Kotlin `Date` of the extension API: a wrapper over epoch milliseconds. */
@Serializable
public data class EchoDate(val epochTimeMs: Long) {
    public companion object {
        /**
         * `Date(year, month?, day?)`: the date fields are replaced and the time of day stays the current
         * time, in local time (`dateFromYmd`), so the value changes with each call, as in Node.
         */
        public fun of(year: Int, month: Int? = null, day: Int? = null, now: Calendar = Calendar.getInstance()): EchoDate {
            val c = now.clone() as Calendar
            c.set(year, (month ?: 1) - 1, day ?: 1)
            return EchoDate(c.timeInMillis)
        }
    }
}

@Serializable
public data class Tab(
    val id: String,
    val title: String,
    val isSort: Boolean = false,
    val extras: Extras = emptyMap(),
)
