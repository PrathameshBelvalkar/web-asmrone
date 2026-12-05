package app.echo.source.hanime

import app.echo.core.SourceError
import app.echo.core.model.EchoJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.net.URI

/** One title in the catalog answer (`search_hvs`), after the checks of `extension/hanime/schema.ts`. */
@Serializable
public data class RawTitle(
    val id: Int,
    val name: String,
    @SerialName("search_titles") val searchTitles: String,
    val slug: String,
    val description: String,
    val views: Long,
    @SerialName("cover_url") val coverUrl: String,
    @SerialName("poster_url") val posterUrl: String,
    val brand: String,
    @SerialName("brand_id") val brandId: Long,
    val likes: Long,
    val dislikes: Long,
    val downloads: Long,
    val tags: List<String>,
    @SerialName("created_at_unix") val createdAtUnix: Long,
    @SerialName("released_at_unix") val releasedAtUnix: Long,
)

/**
 * The zod schemas of `schema.ts`, by hand: numbers may arrive as strings (`z.coerce.number()`), counts that can't be
 * read become 0 (`.catch(0)`), and a title missing what the app needs is rejected on its own, so one bad title
 * doesn't sink the rest.
 */
public object HanimeSchema {
    private val SLUG = Regex("^[a-z0-9][a-z0-9-]*$", RegexOption.IGNORE_CASE)

    /** The answer's titles, unchecked (`catalogSchema`). Throws when the answer isn't `{ data: [...] }`. */
    public fun catalogItems(body: String): List<JsonElement> {
        val json = try {
            EchoJson.parseToJsonElement(body)
        } catch (e: Exception) {
            throw SourceError.Upstream(502, "hanime’s catalog was not valid JSON")
        }
        val data = (json as? JsonObject)?.get("data") as? JsonArray
            ?: throw SourceError.Upstream(502, "hanime’s catalog has an unexpected shape")
        return data
    }

    /** One title (`rawTitleSchema.safeParse`), or null when it can't be read. */
    public fun rawTitle(item: JsonElement): RawTitle? {
        val o = item as? JsonObject ?: return null
        val id = number(o["id"]).takeIf { it.isWhole() && it > 0 } ?: return null
        val name = string(o["name"])?.takeIf { it.isNotEmpty() } ?: return null
        val slug = string(o["slug"])?.takeIf { SLUG.matches(it) } ?: return null
        val description = when (val d = o["description"]) {
            null, JsonNull -> ""
            else -> string(d) ?: return null
        }
        val cover = string(o["cover_url"])?.takeIf(::isUrl) ?: return null
        val poster = string(o["poster_url"])?.takeIf(::isUrl) ?: return null
        val brand = when (val b = o["brand"]) {
            null, JsonNull -> ""
            else -> string(b) ?: return null
        }
        val created = number(o["created_at_unix"]).takeIf { it.isWhole() } ?: return null
        val released = number(o["released_at_unix"]).takeIf { it.isWhole() } ?: return null
        return RawTitle(
            id = id.toInt(),
            name = name,
            searchTitles = string(o["search_titles"]) ?: "",
            slug = slug,
            description = description,
            views = count(o["views"]),
            coverUrl = cover,
            posterUrl = poster,
            brand = brand,
            brandId = number(o["brand_id"]).takeIf { it.isWhole() }?.toLong() ?: 0,
            likes = count(o["likes"]),
            dislikes = count(o["dislikes"]),
            downloads = count(o["downloads"]),
            tags = tagsOf(o),
            createdAtUnix = created.toLong(),
            releasedAtUnix = released.toLong(),
        )
    }

    /** `z.array(z.string()).catch([])`: one non-string tag empties the list. */
    private fun tagsOf(o: JsonObject): List<String> {
        val array = o["tags"] as? JsonArray ?: return emptyList()
        val out = ArrayList<String>(array.size)
        for (e in array) out += string(e) ?: return emptyList()
        return out
    }

    /** `z.coerce.number().int().min(0).catch(0)`. */
    private fun count(e: JsonElement?): Long = number(e).takeIf { it.isWhole() && it >= 0 }?.toLong() ?: 0

    /** JavaScript's `Number(value)`; NaN when it can't be a number (and for a missing field). */
    private fun number(e: JsonElement?): Double = when (e) {
        null -> Double.NaN
        JsonNull -> 0.0
        is JsonPrimitive -> when {
            e.isString -> e.content.trim().let { if (it.isEmpty()) 0.0 else it.toDoubleOrNull() ?: Double.NaN }
            else -> e.booleanOrNull?.let { if (it) 1.0 else 0.0 } ?: e.doubleOrNull ?: Double.NaN
        }
        else -> Double.NaN
    }

    private fun Double.isWhole(): Boolean = !isNaN() && !isInfinite() && this == Math.floor(this)

    private fun string(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** `z.url()`: an absolute address with a scheme. */
    private fun isUrl(s: String): Boolean = try {
        URI(s.trim()).let { it.isAbsolute && !it.scheme.isNullOrEmpty() }
    } catch (e: Exception) {
        false
    }
}
