package app.echo.source.jnet

import app.echo.core.model.EchoJson
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The jasmr.net API answers (`extension/jnet/api/schemas.ts`). Only the fields the app reads are kept; zod's
// `looseObject` also passes the others through, which the goldens compare with `onlyActualFields`.

/** Titles and descriptions come in five languages. Any of them can be empty or missing. */
@Serializable
public data class Localized(
    val english: String? = null,
    val japanese: String? = null,
    val chinese: String? = null,
    val korean: String? = null,
    val spanish: String? = null,
)

@Serializable
public data class WorkTag(val english: String? = null, val japanese: String? = null)

@Serializable
public data class Circle(val romaji: String? = null, val kana: String? = null)

/** A work in a list: search results, home buckets and related works. */
@Serializable
public data class WorkSummary(
    val id: Long,
    val rjCode: String,
    val image: String? = null,
    /** `"2:47:25"` in search results, whole seconds on the home screen. */
    val duration: JsonPrimitive? = null,
    val subtitled: Boolean? = null,
    val title: Localized? = null,
    val circle: Circle? = null,
    val tags: List<WorkTag>? = null,
    val views: Long? = null,
    val likes: Long? = null,
)

/** One track of a work. [length] is in whole seconds. */
@Serializable
public data class JnetTrack(val title: Localized? = null, val length: Double)

/** A full work from `/api/v1/videos?code=`. */
@Serializable
public data class Video(
    val id: Long,
    val rjCode: String,
    val type: String? = null,
    val duration: String? = null,
    val thumbnail: String? = null,
    val likes: Long? = null,
    val title: Localized,
    val description: Localized? = null,
    val circle: Circle? = null,
    val tags: List<WorkTag>? = null,
    val tracks: List<JnetTrack>? = null,
    /** Path of the single file that holds the whole work: `/media/audio/RJ….m4a`, or `/media/video/RJ….mp4`. */
    val source: String? = null,
    val subtitled: Boolean? = null,
    val related: List<WorkSummary>? = null,
)

@Serializable
public data class Search(val results: List<WorkSummary>, val totalCount: Long)

@Serializable
public data class Bucket(val key: String, val title: String, val videos: List<WorkSummary>)

@Serializable
public data class Home(val buckets: List<Bucket>)

@Serializable
public data class JnetTag(
    val id: Long,
    val name: Localized,
    val videoCount: Long? = null,
    val explicit: Boolean? = null,
    val type: String? = null,
)

public object JnetSchemas {
    /**
     * Some fields arrive as JSON text inside JSON (`"tags": "[{...}]"`). Parse them; anything that doesn't parse
     * becomes null instead of failing the whole page (`parseJsonField`).
     */
    public fun parseJsonField(value: JsonElement?): JsonElement? {
        if (value !is JsonPrimitive || !value.isString) return value
        if (value.content.isBlank()) return JsonNull
        return try {
            Json.parseToJsonElement(value.content)
        } catch (e: Exception) {
            JsonNull
        }
    }

    /** Decodes the JSON-in-JSON fields (`circle`, `tags`, `tracks`) of a work object, and of its related works. */
    private fun normalizeWork(work: JsonElement): JsonElement {
        if (work !is JsonObject) return work
        return JsonObject(
            work.mapValues { (key, value) ->
                when (key) {
                    "circle", "tags", "tracks" -> parseJsonField(value) ?: JsonNull
                    "related" -> (value as? JsonArray)?.let { JsonArray(it.map(::normalizeWork)) } ?: value
                    else -> value
                }
            },
        )
    }

    private fun <T> decode(strategy: DeserializationStrategy<T>, element: JsonElement): T = EchoJson.decodeFromJsonElement(strategy, element)

    public fun video(json: JsonElement): Video = decode(Video.serializer(), normalizeWork(json))

    public fun search(json: JsonElement): Search = decode(
        Search.serializer(),
        (json as JsonObject).let { o -> JsonObject(o + ("results" to JsonArray((o["results"] as JsonArray).map(::normalizeWork)))) },
    )

    public fun home(json: JsonElement): Home = decode(
        Home.serializer(),
        (json as JsonObject).let { o ->
            JsonObject(
                o + ("buckets" to JsonArray(
                    (o["buckets"] as JsonArray).map { b ->
                        val bucket = b as JsonObject
                        JsonObject(bucket + ("videos" to JsonArray((bucket["videos"] as JsonArray).map(::normalizeWork))))
                    },
                )),
            )
        },
    )

    public fun circle(json: JsonElement): Circle = decode(Circle.serializer(), json)

    public fun tags(json: JsonElement): List<JnetTag> = decode(kotlinx.serialization.builtins.ListSerializer(JnetTag.serializer()), json)
}
