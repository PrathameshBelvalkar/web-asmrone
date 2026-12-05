package app.echo.source.asmrone

import app.echo.core.SourceError
import app.echo.core.cache.LruCache
import app.echo.core.http.HttpResponse
import app.echo.core.http.fetch
import app.echo.core.model.music.SourceSettings
import app.echo.core.text.encodeKeyword
import app.echo.core.text.sortedByText
import app.echo.core.translation.Languages
import app.echo.core.translation.TranslationLanguage
import app.echo.core.translation.moveFirstGroupToEnd
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID

/** How asmr.one's titles reach the user's language (Google gtx; see app.echo.core.translation). */
public class AsmrTranslation(
    /** One text (a work title). Throws on failure. */
    public val text: suspend (String, TranslationLanguage) -> String,
    /** A list in order (works and circles, track titles, lyrics); null when it couldn't be translated. */
    public val list: suspend (List<String>, TranslationLanguage) -> Map<String, String>?,
)

/**
 * HTTP client for the asmr.one API (`extension/asmrone/api/asmr-api.client.ts`): one method per endpoint the phone
 * uses, with the Kotlin extension's filters and translation. Login and server playlists are not ported.
 */
public class AsmrApiClient(
    private val http: OkHttpClient,
    private val settings: () -> SourceSettings?,
    private val translation: AsmrTranslation?,
    private val onWarning: (String, Throwable) -> Unit = { _, _ -> },
) {
    /** The anonymous recommender id (Node makes a new one per run too). */
    private val uuid = UUID.randomUUID().toString()
    @Volatile private var tagsCache: Pair<String, List<Tag>>? = null
    private val treeCache = LruCache<String, FolderNode>(20)

    // settings

    public fun mirror(): String = settings()?.getString(KEY_MIRROR) ?: DEFAULT_MIRROR
    public fun baseUrl(): String = "https://api.${mirror()}.com/api"
    public fun language(): TranslationLanguage = Languages.forCode(settings()?.getString(KEY_LANGUAGE))
    /** "Only works with subtitles": asked of the site, so its pages are full (Node only filters what comes back). */
    private fun subtitle() = if (onlySubtitled()) "1" else "0"

    private fun onlySubtitled() = settings()?.getBoolean(KEY_ONLY_SUBTITLED) == true
    private fun sfw() = settings()?.getBoolean(KEY_ONLY_SFW) == true

    // works

    /** Media tree of a work, with titles translated. Cached per (mirror, language, work). */
    public suspend fun getWorkMediaTree(workId: String): FolderNode {
        val language = language()
        val key = "${mirror()}|${language.code}|$workId"
        treeCache[key]?.let { return MediaTree.deepCopy(it) }
        val root = AsmrOneSchemas.rootFolder(send("GET", "${baseUrl()}/tracks/$workId?v=1"))
        translateList(MediaTree.getAllTitles(root), language)?.let { MediaTree.applyTranslations(root, it) }
        treeCache[key] = MediaTree.deepCopy(root)
        return root
    }

    public suspend fun getWork(workId: String): Work {
        val work = AsmrOneSchemas.work(send("GET", "${baseUrl()}/workInfo/$workId"))
        return work.copy(title = translateWorkTitle(work.title, language()))
    }

    public suspend fun getPopularWorks(page: Int = 1, keyword: String = " "): WorksResponse =
        postWorks("${baseUrl()}/recommender/popular", mapOf("keyword" to keyword, "page" to page, "subtitle" to subtitle().toInt()))

    public suspend fun getRecommendedWorks(page: Int = 1, keyword: String = " "): WorksResponse = postWorks(
        "${baseUrl()}/recommender/recommend-for-user",
        mapOf("keyword" to keyword, "recommenderUuid" to uuid, "page" to page, "subtitle" to subtitle().toInt()),
    )

    /** [seed]: the shuffle of `order = "random"`, the same on every page. */
    public suspend fun getWorks(page: Int = 1, order: String = "release", sort: String = "desc", seed: Int? = null): WorksResponse =
        getFilteredWorks(
            "${baseUrl()}/works",
            mapOf("order" to order, "sort" to sort, "page" to "$page", "subtitle" to subtitle()) + listOfNotNull(seed?.let { "seed" to "$it" }),
        )

    public suspend fun searchWorks(
        page: Int = 1,
        keyword: String = " ",
        order: String = "release",
        sort: String = "desc",
        seed: Int = 64,
    ): WorksResponse = getFilteredWorks(
        "${baseUrl()}/search/${encodeKeyword(keyword)}",
        mapOf(
            "page" to "$page",
            "order" to if (sfw()) "nsfw" else order,
            "sort" to if (sfw()) "asc" else sort,
            "seed" to "$seed",
            "subtitle" to subtitle(),
            "includeTranslationWorks" to "true",
        ),
    )

    public suspend fun getRelatedWorks(itemId: String, keyword: String = " "): WorksResponse =
        postWorks("${baseUrl()}/recommender/item-neighbors", mapOf("keyword" to keyword, "itemId" to itemId))

    /** Tags sorted by English name. Cached per mirror (tags are not translated). */
    public suspend fun getTags(): List<Tag> {
        val key = mirror()
        tagsCache?.takeIf { it.first == key }?.let { return it.second }
        val tags = AsmrOneSchemas.tags(send("GET", "${baseUrl()}/tags/")).sortedByText { it.label }
        tagsCache = key to tags
        return tags
    }

    /** A subtitle file's text (VTT or LRC). */
    public suspend fun getSubtitleFile(url: String): String {
        val res = http.fetch(Request.Builder().url(url).headers(headers(withJson = true)).build())
        if (res.status !in 200..299) throw statusError(res)
        return res.body
    }

    // plumbing

    private suspend fun getFilteredWorks(url: String, query: Map<String, String>): WorksResponse =
        finishWorks(AsmrOneSchemas.works(send("GET", url, query = query)))

    private suspend fun postWorks(url: String, body: Map<String, Any>): WorksResponse =
        finishWorks(AsmrOneSchemas.works(send("POST", url, body = body)))

    /** Subtitle filter first, then translation (the Kotlin extension's order). */
    private suspend fun finishWorks(response: WorksResponse): WorksResponse {
        val filtered = if (onlySubtitled()) response.copy(works = response.works.filter { it.has_subtitle }) else response
        return translateWorks(filtered, language())
    }

    private fun headers(withJson: Boolean): okhttp3.Headers = okhttp3.Headers.Builder().apply {
        add("Origin", "https://asmr.one")
        add("Referer", "https://asmr.one/")
        add("Accept-Language", "zh,zh;q=0.9")
        if (withJson) add("Content-Type", "application/json")
    }.build()

    /**
     * One API call: a network failure is retried once, an HTTP error status is final. Returns the parsed JSON (JSON
     * null for an empty body).
     */
    private suspend fun send(method: String, url: String, body: Map<String, Any>? = null, query: Map<String, String>? = null): JsonElement {
        val target = url.toHttpUrl().newBuilder().apply { query?.forEach { (k, v) -> setQueryParameter(k, v) } }.build()
        val payload = if (method == "GET") null else toJson(body ?: emptyMap()).toRequestBody(JSON)
        val request = Request.Builder().url(target).headers(headers(withJson = true)).method(method, payload).build()
        var last: SourceError.Offline? = null
        repeat(2) {
            val res = try {
                http.fetch(request)
            } catch (e: SourceError.Offline) {
                last = e
                return@repeat
            }
            if (res.status !in 200..299) throw statusError(res)
            return if (res.body.isEmpty()) JsonNull else Json.parseToJsonElement(res.body)
        }
        throw last!!
    }

    /** Node rejects with a plain error (500); the phone says what it was, so a 404 reads as "not found". */
    private fun statusError(res: HttpResponse): SourceError =
        if (res.status == 404) SourceError.NotFound("asmr.one: not found") else SourceError.Upstream(res.status, "asmr.one returned ${res.status}")

    private fun toJson(value: Map<String, Any>): String = JsonObject(
        value.mapValues { (_, v) ->
            when (v) {
                is Number -> JsonPrimitive(v)
                is Boolean -> JsonPrimitive(v)
                else -> JsonPrimitive(v.toString())
            }
        },
    ).toString()

    // translation (the Kotlin extension's Work.translate, WorksResponse.translate, Folder.translate)

    /** Title-only translation for a single work. Keeps the title on error. */
    private suspend fun translateWorkTitle(title: String, language: TranslationLanguage): String = try {
        val t = translation ?: throw IllegalStateException("no translator")
        moveFirstGroupToEnd(t.text(title, language))
    } catch (e: CancellationException) {
        throw e
    } catch (e: app.echo.core.translation.TranslationPaused) {
        title // Google is limiting this network; reported once when the pause began
    } catch (e: Exception) {
        onWarning("title translation failed", e)
        title
    }

    /** Titles and circle names together, in one list. */
    private suspend fun translateWorks(response: WorksResponse, language: TranslationLanguage): WorksResponse {
        val map = translateList(response.works.map { it.title } + response.works.map { it.name }, language) ?: return response
        return response.copy(
            works = response.works.map { w ->
                w.copy(
                    title = map[w.title]?.let(::moveFirstGroupToEnd) ?: w.title,
                    name = map[w.name]?.let(::moveFirstGroupToEnd) ?: w.name,
                )
            },
        )
    }

    private suspend fun translateList(list: List<String>, language: TranslationLanguage): Map<String, String>? =
        translation?.list?.invoke(list, language)

    public companion object {
        public const val DEFAULT_MIRROR: String = "asmr-100"
        public val MIRRORS: List<String> = listOf("asmr-100", "asmr-200", "asmr-300")

        public const val KEY_MIRROR: String = "siteMirror"
        public const val KEY_LANGUAGE: String = "translationLanguage"
        public const val KEY_ONLY_SUBTITLED: String = "onlyShowSubtitled"
        public const val KEY_ONLY_SFW: String = "onlyShowSfw"
        public const val KEY_SHOW_TAGS: String = "showTags"

        private val JSON = "application/json".toMediaType()
    }
}
