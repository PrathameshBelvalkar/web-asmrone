package app.echo.core.translation

import app.echo.core.Clock
import app.echo.core.cache.LruCache
import app.echo.core.http.BlockBackoff
import app.echo.core.http.get
import app.echo.core.model.music.SettingKeys
import app.echo.core.model.music.SourceSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol

// Translation of titles and descriptions (`extension/asmrone/translation/*`, `extension/jasmr/translation.ts`):
// Google's "gtx" endpoint, the same one the original Kotlin extension (translator-1.1.2) uses.

public open class TranslationError(message: String) : Exception(message)

/** Google has limited this network (429 or its "unusual traffic" page): no request was made. */
public class TranslationPaused(public val until: Long) : TranslationError("Translation is paused: Google is limiting requests from this network")

/**
 * Translates one text block with the gtx endpoint. Throws on any failure.
 *
 * Google answering 429 (or its "unusual traffic" page) is a block like any site's: translation pauses (15 min,
 * doubling to 2 h, [BlockBackoff]) and nothing is sent until the pause ends. It never tries another endpoint.
 */
public class GtxTranslator(http: OkHttpClient, clock: Clock = Clock.System) {
    /**
     * HTTP/1.1 only. The gtx endpoint answers HTTP/2 requests with 429 and its "unusual traffic" page, and HTTP/1.1
     * requests normally; Node's undici (the desktop app) and the original Kotlin extension speak HTTP/1.1, OkHttp
     * would negotiate HTTP/2.
     */
    private val http: OkHttpClient = http.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build()
    private val backoff = BlockBackoff(clock)

    /** True while Google's block pauses translation. */
    public val isPaused: Boolean get() = backoff.isPaused

    public suspend fun translate(text: String, target: TranslationLanguage): String {
        require(target.code != "auto") { "The target language cannot be auto" }
        if (backoff.isPaused) throw TranslationPaused(backoff.pausedUntil)
        val url = ENDPOINT.toHttpUrl().newBuilder()
            .addQueryParameter("client", "gtx")
            .addQueryParameter("sl", "auto")
            .addQueryParameter("tl", target.code)
            .addQueryParameter("hl", target.code)
            .apply { DT.forEach { addQueryParameter("dt", it) } }
            .addQueryParameter("ie", "UTF-8")
            .addQueryParameter("oe", "UTF-8")
            .addQueryParameter("otf", "1")
            .addQueryParameter("ssel", "0")
            .addQueryParameter("tsel", "0")
            .addQueryParameter("tk", "bushissocool")
            .addQueryParameter("q", text)
            .build()
        val res = http.get(url, mapOf("User-Agent" to USER_AGENT))
        if (res.status == 429 || (res.status == 403 && UNUSUAL_TRAFFIC.containsMatchIn(res.body))) {
            backoff.block()
            throw TranslationError("Error caught from HTTP request: ${res.status} (translation paused)")
        }
        if (res.status !in 200..299) throw TranslationError("Error caught from HTTP request: ${res.status}")
        backoff.reset()
        return parseTranslation(res.body)
    }

    public companion object {
        private const val ENDPOINT = "https://translate.googleapis.com/translate_a/single"

        /** As in the Kotlin translator library and Node. */
        private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64)"
        private val DT = listOf("at", "bd", "ex", "ld", "md", "qca", "rw", "rm", "ss", "t")

        /** Google's bot-check page ("Sorry… unusual traffic from your computer network"). */
        private val UNUSUAL_TRAFFIC = Regex("unusual traffic|<title>Sorry", RegexOption.IGNORE_CASE)

        /**
         * `[[[translatedSegment, originalSegment, …], …], …]`: the string segments joined. Segments without a string
         * are skipped (Kotlin `mapNotNull`).
         */
        public fun parseTranslation(body: String): String {
            val json = try {
                Json.parseToJsonElement(body)
            } catch (e: Exception) {
                throw TranslationError("Unexpected translation response")
            }
            val segments = (json as? JsonArray)?.firstOrNull() as? JsonArray
                ?: throw TranslationError("Unexpected translation response")
            return segments.joinToString("") { seg ->
                ((seg as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            }
        }
    }
}

/**
 * Splits strings into chunks of at most 1800 characters (joined with a newline, +1 per join). Port of Kotlin
 * `splitIntoChunks`, with its +1 accounting and the balancing pass.
 */
public fun splitIntoChunks(list: List<String>): List<List<String>> {
    val max = 1800
    val total = list.sumOf { it.length } + (list.size - 1)
    if (total <= max) return listOf(list.toList())
    val chunks = mutableListOf<List<String>>()
    var current = mutableListOf<String>()
    var currentLength = 0
    for (item in list) {
        val itemLength = item.length + if (current.isEmpty()) 0 else 1
        if (currentLength + itemLength > max && current.isNotEmpty()) {
            chunks += current
            current = mutableListOf()
            currentLength = 0
        }
        current += item
        currentLength += itemLength
    }
    if (current.isNotEmpty()) chunks += current
    if (chunks.size > 1) {
        val last = chunks.removeAt(chunks.lastIndex)
        val secondLast = chunks.removeAt(chunks.lastIndex)
        if (last.size < secondLast.size / 3) {
            val combined = secondLast + last
            val halfSize = combined.size / 2
            var firstHalfLength = 0
            var splitIndex = 0
            for (i in combined.indices) {
                val itemLength = combined[i].length + if (i > 0) 1 else 0
                if (firstHalfLength + itemLength > max || i >= halfSize) {
                    splitIndex = i
                    break
                }
                firstHalfLength += itemLength
            }
            chunks += combined.subList(0, splitIndex)
            chunks += combined.subList(splitIndex, combined.size)
        } else {
            chunks += secondLast
            chunks += last
        }
    }
    return chunks
}

/**
 * Translates lists of texts, keeping their order (`translateList`): a map original → translation, or null when the
 * list could not be translated (the caller then keeps the originals). Results are cached by (language, list).
 */
public class ListTranslator(
    private val translateText: suspend (String, TranslationLanguage) -> String,
    private val onFailure: (Throwable) -> Unit = {},
    /** Translations kept across restarts (null: memory only). */
    private val store: TranslationStore? = null,
) {
    private val cache = LruCache<Pair<String, List<String>>, Map<String, String>>(1000)

    public suspend fun translate(list: List<String>, language: TranslationLanguage): Map<String, String>? = try {
        translateUnsafe(list, language)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onFailure(e)
        null
    }

    private suspend fun translateUnsafe(list: List<String>, language: TranslationLanguage): Map<String, String>? {
        if (list.isEmpty()) return emptyMap()
        val key = language.code to list
        cache[key]?.let { cached -> if (list.all { it in cached }) return cached }
        store?.getAll(language.code, list)?.let { return it }
        val chunks = splitIntoChunks(list.map { it.replace("\n", " ") })
        if (chunks.sumOf { it.size } != list.size) return null
        val translated = coroutineScope {
            chunks.map { chunk ->
                async {
                    try {
                        translateText(chunk.joinToString("\n"), language).split("\n")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: TranslationPaused) {
                        null // already reported when the pause started
                    } catch (e: Exception) {
                        onFailure(e)
                        null
                    }
                }
            }.awaitAll()
        }
        if (translated.any { it == null }) return null
        val all = translated.flatMap { it.orEmpty() }
        if (all.size != list.size) return null
        val result = list.mapIndexed { i, original -> original to all[i] }.toMap()
        cache[key] = result
        store?.putAll(language.code, result)
        return result
    }
}

/** Turns site text into the user's language (`TitleTranslator`). Text it can't translate is returned unchanged. */
public class TitleTranslator(
    private val settings: () -> SourceSettings?,
    private val translate: suspend (List<String>, TranslationLanguage) -> Map<String, String>?,
) {
    /**
     * Translates the texts in one batch and returns a lookup (original → translated). The lookup returns its input
     * when translation is off, the target is Japanese, or the request failed.
     */
    public suspend fun lookup(texts: List<String>): (String) -> String {
        val target = target()
        val unique = texts.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (target == null || unique.isEmpty()) return { it }
        // Very long texts go as sentence-sized pieces: one request can't carry more than ~1800 characters.
        val pieces = unique.associateWith { splitLongText(it) }
        val map = translate(pieces.values.flatten().distinct(), target) ?: return { it }
        return { text ->
            val parts = pieces[text.trim()]
            if (parts == null) {
                text
            } else {
                val out = parts.map { map[it] }
                if (out.all { it != null }) out.joinToString(" ") else text
            }
        }
    }

    private fun target(): TranslationLanguage? {
        val s = settings()
        if (s?.getBoolean(SettingKeys.TRANSLATE_TITLES) == false) return null
        val language = Languages.forCode(s?.getString(SettingKeys.TRANSLATION_LANGUAGE))
        return if (language.code == "ja") null else language
    }
}

/** Longest piece sent for translation. */
private const val MAX_PIECE_CHARS = 600
private val SENTENCE_END = Regex("(?<=[。！？!?])")

/** Splits a long text after sentence ends (or commas, or at the limit) into pieces of at most [max] characters. */
public fun splitLongText(text: String, max: Int = MAX_PIECE_CHARS): List<String> {
    if (text.length <= max) return listOf(text)
    val sentences = text.split(SENTENCE_END).filter { it.isNotEmpty() }.flatMap { sentence ->
        if (sentence.length <= max) {
            listOf(sentence)
        } else {
            val out = mutableListOf<String>()
            var rest = sentence
            while (rest.isNotEmpty()) {
                if (rest.length <= max) {
                    out += rest
                    break
                }
                val comma = maxOf(rest.lastIndexOf('、', max), rest.lastIndexOf(' ', max))
                val cut = if (comma > max / 2) comma + 1 else max
                out += rest.substring(0, cut)
                rest = rest.substring(cut)
            }
            out
        }
    }
    val pieces = mutableListOf<String>()
    for (sentence in sentences) {
        val last = pieces.removeLastOrNull()
        if (last != null && last.length + sentence.length <= max) {
            pieces += last + sentence
        } else {
            if (last != null) pieces += last
            pieces += sentence
        }
    }
    return pieces.map { it.trim() }.filter { it.isNotEmpty() }
}

/** Lines of a description, so each is translated on its own and line breaks survive. */
public fun descriptionLines(description: String?): List<String> = (description ?: "").split("\n").filter { it.isNotBlank() }

public fun translateDescription(description: String?, translated: (String) -> String): String? =
    description?.split("\n")?.joinToString("\n") { if (it.isNotBlank()) translated(it) else it }

/** Moves a leading bracketed group ("[RJ123] Title", "【x】Title") to the end (Kotlin `moveFirstGroupToEnd`). */
public fun moveFirstGroupToEnd(text: String): String {
    val group = FIRST_GROUP.find(text)?.groupValues?.get(1) ?: return text
    return text.replaceFirst(group, "") + group
}

private val FIRST_GROUP = Regex("^([\\[【][^\\]】]*[\\]】])")
