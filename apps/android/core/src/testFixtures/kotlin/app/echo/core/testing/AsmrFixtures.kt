package app.echo.core.testing

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Upstream payloads in the shape asmr.one sends; only the fields the client reads. asmr.one has no
 * recorded fixtures, so this is the Kotlin copy of `web/backend-express/tests/helpers/asmr-fixtures.ts`.
 * Keep the two in step.
 */
public object AsmrFixtures {
    /** A work, with any top-level field replaced by [overrides]. */
    public fun work(overrides: Map<String, JsonElement> = emptyMap()): JsonObject = JsonObject(
        buildJsonObject {
            put("id", 123)
            put("title", "[RJ123] Title")
            put("circle_id", 1)
            put("name", "Circle")
            put("nsfw", false)
            put("release", "2024-01-02")
            put("dl_count", 1)
            put("price", 0)
            put("review_count", 2)
            put("rate_count", 3)
            put("rate_average_2dp", 4)
            putJsonArray("rate_count_detail") {}
            put("has_subtitle", true)
            put("create_date", "2024-01-02")
            putJsonArray("vas") { add(obj("id" to "v1", "name" to "VA One")) }
            putJsonArray("tags") { add(tag(1, "Tag EN", "タグ", "标签")) }
            putJsonArray("language_editions") {}
            putJsonArray("other_language_editions_in_db") {}
            putJsonObject("translation_info") { put("lang", JsonNull) }
            put("work_attributes", "")
            put("age_category_string", "")
            put("duration", 100)
            put("source_type", "dlsite")
            put("source_id", "RJ123")
            put("source_url", "")
            put("userRating", 4)
            put("circle", obj("id" to 1, "name" to "Circle", "source_id" to "1", "source_type" to "x"))
            put("samCoverUrl", "https://img/s.jpg")
            put("thumbnailCoverUrl", "https://img/t.jpg")
            put("mainCoverUrl", "https://img/m.jpg")
        } + overrides,
    )

    public val TAGS: JsonArray = buildJsonArray {
        add(JsonObject(tag(2, "Zeta", "ゼータ", "Z") + ("count" to JsonPrimitive(1))))
        add(JsonObject(tag(1, "Alpha", "アルファ", "A") + ("count" to JsonPrimitive(1))))
    }

    public fun worksResponse(
        works: List<JsonObject>,
        currentPage: Int = 1,
        pageSize: Int = 20,
        totalCount: Int = works.size,
    ): JsonObject = buildJsonObject {
        put("works", JsonArray(works))
        put("pagination", obj("currentPage" to currentPage, "pageSize" to pageSize, "totalCount" to totalCount))
    }

    /** A media tree with a "mp3" folder (the main audio folder) and a subtitle file. */
    public val TREE: JsonArray = buildJsonArray {
        add(
            folder(
                "Scripts",
                file("text", "b.wav.vtt", "hv", "https://cdn/vtt", "https://cdn/dl/sub.vtt", duration = null),
            ),
        )
        add(
            folder(
                "mp3",
                file("audio", "b.wav", "h2", "https://cdn/s2", "https://cdn/d2", duration = 12.5, lowQuality = true),
                file("audio", "a.wav", "h1", "https://cdn/s1", "https://cdn/d1", duration = 3, lowQuality = true),
            ),
        )
    }

    private fun tag(id: Int, en: String, ja: String, zh: String): JsonObject = buildJsonObject {
        put("id", id)
        putJsonObject("i18n") {
            put("en-us", obj("name" to en))
            put("ja-jp", obj("name" to ja))
            put("zh-cn", obj("name" to zh))
        }
        put("name", ja)
    }

    private fun folder(title: String, vararg children: JsonObject): JsonObject = buildJsonObject {
        put("type", "folder")
        put("title", title)
        put("children", JsonArray(children.toList()))
    }

    private fun file(
        type: String,
        title: String,
        hash: String,
        stream: String,
        download: String,
        duration: Number?,
        lowQuality: Boolean = false,
    ): JsonObject = buildJsonObject {
        put("type", type)
        put("title", title)
        put("hash", hash)
        put("work", obj("id" to 123, "source_id" to "RJ123", "source_type" to "dlsite"))
        put("workTitle", "Title")
        put("mediaStreamUrl", stream)
        put("mediaDownloadUrl", download)
        put("size", 1)
        put("duration", duration)
        if (lowQuality) put("streamLowQualityUrl", JsonNull)
    }

    private fun obj(vararg fields: Pair<String, Any>): JsonObject = JsonObject(
        fields.associate { (k, v) ->
            k to when (v) {
                is String -> JsonPrimitive(v)
                is Number -> JsonPrimitive(v)
                is Boolean -> JsonPrimitive(v)
                is JsonElement -> v
                else -> error("unsupported $v")
            }
        },
    )
}
