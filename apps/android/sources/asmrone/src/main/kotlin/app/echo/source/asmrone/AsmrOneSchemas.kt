package app.echo.source.asmrone

import app.echo.core.SourceError
import app.echo.core.model.EchoJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// asmr.one payloads (`extension/asmrone/api/upstream.schemas.ts`). Required fields match the Kotlin extension's
// models; unknown fields are dropped; a missing required field fails the decode, as zod does.

@Serializable
public data class Pagination(val currentPage: Int, val pageSize: Int, val totalCount: Int) {
    /** True when another page exists (Kotlin: `currentPage * pageSize < totalCount`). */
    val hasMore: Boolean get() = currentPage.toLong() * pageSize < totalCount
}

@Serializable
public data class TagLanguage(val name: String? = null)

@Serializable
public data class TagI18n(
    @SerialName("en-us") val enUs: TagLanguage,
    @SerialName("ja-jp") val jaJp: TagLanguage,
    @SerialName("zh-cn") val zhCn: TagLanguage,
)

@Serializable
public data class Tag(val id: Int, val i18n: TagI18n, val name: String, val count: Int = 0) {
    /** The English name, else the raw one. */
    val label: String get() = i18n.enUs.name ?: name
}

@Serializable
public data class VoiceActor(val id: String, val name: String)

@Serializable
public data class WorkCircle(val id: Int, val name: String, val source_id: String, val source_type: String)

@Serializable
public data class Work(
    val id: Int,
    val title: String,
    val circle_id: Int,
    val name: String,
    val nsfw: Boolean,
    val release: String,
    val dl_count: Double,
    val price: Double,
    val review_count: Double,
    val rate_count: Double,
    val rate_average_2dp: Double,
    val rate_count_detail: JsonArray,
    val rank: JsonArray? = null,
    val has_subtitle: Boolean,
    val create_date: String,
    val vas: List<VoiceActor>,
    val tags: List<Tag>,
    val language_editions: JsonElement = JsonArray(emptyList()),
    val original_workno: String? = null,
    val other_language_editions_in_db: JsonArray,
    val translation_info: JsonObject,
    val work_attributes: String,
    val age_category_string: String,
    val duration: Double,
    val source_type: String,
    val source_id: String,
    val source_url: String,
    val userRating: Int? = null,
    val circle: WorkCircle,
    val samCoverUrl: String,
    val thumbnailCoverUrl: String,
    val mainCoverUrl: String,
)

public data class WorksResponse(val works: List<Work>, val pagination: Pagination)

public object AsmrOneSchemas {
    /** `currentPage`, or `page` on the endpoints that call it that. */
    public fun pagination(json: JsonElement): Pagination {
        val o = json.jsonObject
        val current = (o["currentPage"] as? JsonPrimitive)?.intOrNull ?: (o["page"] as? JsonPrimitive)?.intOrNull
            ?: throw SourceError.Upstream(502, "asmr.one: currentPage is required")
        return Pagination(current, o.getValue("pageSize").jsonPrimitive.int, o.getValue("totalCount").jsonPrimitive.int)
    }

    public fun work(json: JsonElement): Work = EchoJson.decodeFromJsonElement(Work.serializer(), json)

    public fun works(json: JsonElement): WorksResponse {
        val o = json.jsonObject
        return WorksResponse(o.getValue("works").jsonArray.map(::work), pagination(o.getValue("pagination")))
    }

    public fun tags(json: JsonElement): List<Tag> = EchoJson.decodeFromJsonElement(ListSerializer(Tag.serializer()), json)

    /** A media tree as the API sends it. Unknown `type` values are rejected, as in Kotlin and Node. */
    public fun rootFolder(json: JsonElement): FolderNode = FolderNode("root", json.jsonArray.map(::node).toMutableList())

    private fun node(json: JsonElement): MediaNode {
        val o = json.jsonObject
        val type = o["type"]?.jsonPrimitive?.content
        if (type == "folder") return FolderNode(o.str("title"), o.getValue("children").jsonArray.map(::node).toMutableList())
        val work = o.getValue("work").jsonObject
        val file = FileFields(
            hash = o.str("hash"),
            work = FolderWork(work.getValue("id").jsonPrimitive.int, work.str("source_id"), work.str("source_type")),
            workTitle = o.str("workTitle"),
            mediaStreamUrl = o.str("mediaStreamUrl"),
            mediaDownloadUrl = o.str("mediaDownloadUrl"),
            size = o.getValue("size").jsonPrimitive.double,
        )
        val title = o.str("title")
        return when (type) {
            "audio" -> AudioNode(
                title, file,
                streamLowQualityUrl = (o["streamLowQualityUrl"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content,
                duration = o.getValue("duration").jsonPrimitive.double,
            )
            "text" -> TextNode(title, file, duration = (o["duration"] as? JsonPrimitive)?.doubleOrNull)
            "image" -> ImageNode(title, file)
            "other" -> OtherNode(title, file)
            else -> throw SourceError.Upstream(502, "asmr.one: unknown media node type $type")
        }
    }

    private fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content
}
