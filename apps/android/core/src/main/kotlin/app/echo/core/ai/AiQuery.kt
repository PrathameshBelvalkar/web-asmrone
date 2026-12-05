package app.echo.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/** What the user wants done. Every intent maps to one fixed, typed lookup in the app; there is no free-form query. */
public enum class AiIntent {
    SEARCH, MAKE_PLAYLIST, RECOMMEND, CONTINUE, LIKED,
    /** Small talk or a general question: the model's [AiQuery.reply] is the answer. */
    CHAT,
    /** Something the app can't do (or the model declined): see [AiQueryBuilder.local]. */
    UNSUPPORTED,
}

public enum class AiSource { ASMR, MANGA, JAV, HENTAI }

public enum class AiSort { POPULAR, NEWEST, RANDOM }

/**
 * The model's answer after [AiQueryBuilder] checked it: only known values, clamped numbers and short, clean strings.
 * Nothing here is passed to a site without going through a builder in the app.
 */
public data class AiQuery(
    val intent: AiIntent,
    val source: AiSource = AiSource.ASMR,
    /** Free words for the site's keyword search: at most [AiQueryBuilder.MAX_WORDS], each short. */
    val keywords: List<String> = emptyList(),
    /** Tags that matched the known list ([AiQueryBuilder.ASMR_TAGS]), in the site's spelling. */
    val tags: List<String> = emptyList(),
    val voiceActor: String? = null,
    val circle: String? = null,
    val artist: String? = null,
    val minMinutes: Int? = null,
    val maxMinutes: Int? = null,
    val sort: AiSort = AiSort.POPULAR,
    val limit: Int = AiQueryBuilder.DEFAULT_LIMIT,
    val playlistName: String? = null,
    /** The model's short reply; shown for [AiIntent.CHAT] and [AiIntent.UNSUPPORTED]. */
    val reply: String? = null,
) {
    /** Compact JSON of this query, sent back as the previous turn so a follow-up ("only binaural") can refine it. */
    public fun toCompactJson(): String = buildJsonObject {
        put("intent", intent.name.lowercase())
        put("source", source.name.lowercase())
        put("keywords", buildJsonArray { keywords.forEach { add(JsonPrimitive(it)) } })
        put("tags", buildJsonArray { tags.forEach { add(JsonPrimitive(it.lowercase())) } })
        voiceActor?.let { put("voiceActor", it) }
        circle?.let { put("circle", it) }
        artist?.let { put("artist", it) }
        minMinutes?.let { put("minMinutes", it) }
        maxMinutes?.let { put("maxMinutes", it) }
        put("sort", sort.name.lowercase())
        put("limit", limit)
        playlistName?.let { put("playlistName", it) }
    }.toString()
}

/**
 * The validation layer between the model and the data: reads the model's JSON leniently and keeps only what is safe
 * and known. Anything it can't read becomes [AiIntent.UNSUPPORTED], never an exception.
 */
public object AiQueryBuilder {
    public const val DEFAULT_LIMIT: Int = 10
    public const val MAX_LIMIT: Int = 30
    public const val MAX_WORDS: Int = 4
    public const val MAX_MINUTES: Int = 600
    private const val MAX_TEXT = 40

    /** asmr.one tags the app can search by (`$tag:Label$`), by the words people use for them. */
    public val ASMR_TAGS: Map<String, String> = mapOf(
        "binaural" to "Binaural",
        "ear cleaning" to "Ear Cleaning", "earcleaning" to "Ear Cleaning", "ear-cleaning" to "Ear Cleaning",
        "ear licking" to "Ear Licking", "licking" to "Ear Licking",
        "whisper" to "Whispering", "whispers" to "Whispering", "whispering" to "Whispering",
        "healing" to "Healing",
        "sleep" to "Sleep Induction", "sleeping" to "Sleep Induction", "sleep induction" to "Sleep Induction",
        "co-sleeping" to "Co-sleeping", "cosleeping" to "Co-sleeping",
        "hypnosis" to "Hypnosis",
        "maid" to "Maid",
    )

    /** Words that say nothing to a search ("playlist", "asmr" …). */
    private val NOISE = setOf(
        "asmr", "playlist", "playlists", "sound", "sounds", "audio", "video", "videos", "manga", "hentai", "jav",
        "anime", "movie", "movies", "some", "me", "my", "a", "an", "the", "of", "with", "for", "and", "make", "find",
        "show", "please", "about", "hour", "hours", "minute", "minutes", "long", "new", "newest", "latest", "recent",
        "doujin", "doujinshi", "av",
    )

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * [raw] is the model's text. [forcedSource] is the AI.1 filter chip, which wins over what the model guessed.
     */
    public fun parse(raw: String, forcedSource: AiSource? = null): AiQuery {
        val obj = readObject(raw) ?: return AiQuery(AiIntent.UNSUPPORTED)
        val intent = enumOf(obj["intent"], AiIntent.entries, INTENT_ALIASES) ?: AiIntent.UNSUPPORTED
        val source = forcedSource ?: enumOf(obj["source"], AiSource.entries, SOURCE_ALIASES) ?: AiSource.ASMR

        val rawTags = strings(obj["tags"])
        val (known, unknown) = if (source == AiSource.ASMR) {
            rawTags.partition { ASMR_TAGS.containsKey(it.lowercase()) }
        } else {
            emptyList<String>() to rawTags
        }
        val tags = known.map { ASMR_TAGS.getValue(it.lowercase()) }.distinct().take(MAX_WORDS)
        val words = (strings(obj["keywords"]) + unknown)
            .flatMap { it.split(' ') }
            .map { stem(clean(it, 30).lowercase()) }
            .filter { it.length > 1 && it !in NOISE && tags.none { t -> t.equals(it, ignoreCase = true) } }
            .distinct()
            .take(MAX_WORDS)

        var min = number(obj["minMinutes"])?.coerceIn(1, MAX_MINUTES)
        var max = number(obj["maxMinutes"])?.coerceIn(1, MAX_MINUTES)
        if (min != null && max != null && min > max) { val t = min; min = max; max = t }

        return AiQuery(
            intent = intent,
            source = source,
            keywords = words,
            tags = tags,
            voiceActor = text(obj["voiceActor"]),
            circle = text(obj["circle"]),
            artist = text(obj["artist"]),
            minMinutes = min,
            maxMinutes = max,
            sort = enumOf(obj["sort"], AiSort.entries, SORT_ALIASES) ?: AiSort.POPULAR,
            limit = (number(obj["limit"]) ?: DEFAULT_LIMIT).coerceIn(1, MAX_LIMIT),
            playlistName = text(obj["playlistName"]),
            reply = obj["reply"]?.let { (it as? JsonPrimitive)?.contentOrNull }?.let { clean(it, 200) }?.ifEmpty { null },
        )
    }

    /**
     * The question read on the device, without the model: used when the model declines or can't fill the form. Free
     * models refuse some adult themes at random ("mother son hentai new" was refused about 1 time in 4), yet the
     * search box would run the same words, so the app does that. Returns null unless the question clearly asks for
     * something: a source named or chosen ([forcedSource]), or a playlist.
     */
    public fun local(question: String, forcedSource: AiSource? = null): AiQuery? {
        val words = clean(question, 300).lowercase().split(' ').map { it.trim('.', ',', '!', '?', '\'', '’', ':') }.filter { it.isNotEmpty() }
        val named = words.firstNotNullOfOrNull { LOCAL_SOURCES[it] }
        val playlist = "playlist" in words
        val source = forcedSource ?: named ?: (if (playlist) AiSource.ASMR else return null)
        val sort = when {
            words.any { it in setOf("new", "newest", "latest", "recent") } -> AiSort.NEWEST
            words.any { it in setOf("random", "shuffle") } -> AiSort.RANDOM
            else -> AiSort.POPULAR
        }
        val terms = words
            .filter { it.length > 1 && it !in NOISE && it !in QUESTION_FILLER && it !in LOCAL_SOURCES && it !in LOCAL_FILLER && it.none(Char::isDigit) }
            .map(::stem)
        val (tags, rest) = if (source == AiSource.ASMR) terms.partition { ASMR_TAGS.containsKey(it) } else emptyList<String>() to terms
        return AiQuery(
            intent = if (playlist && source == AiSource.ASMR) AiIntent.MAKE_PLAYLIST else AiIntent.SEARCH,
            source = source,
            keywords = rest.distinct().take(MAX_WORDS),
            tags = tags.map { ASMR_TAGS.getValue(it) }.distinct().take(MAX_WORDS),
            sort = sort,
        )
    }

    private val LOCAL_SOURCES = mapOf(
        "asmr" to AiSource.ASMR, "audio" to AiSource.ASMR,
        "manga" to AiSource.MANGA, "doujin" to AiSource.MANGA, "doujinshi" to AiSource.MANGA, "comic" to AiSource.MANGA, "comics" to AiSource.MANGA,
        "jav" to AiSource.JAV, "av" to AiSource.JAV, "movie" to AiSource.JAV, "movies" to AiSource.JAV,
        "hentai" to AiSource.HENTAI, "anime" to AiSource.HENTAI,
    )
    private val LOCAL_FILLER = setOf("newest", "latest", "recent", "random", "shuffle", "popular", "top", "is", "are", "in", "on", "to", "any", "all", "i", "show", "list")

    /**
     * The asmr.one keyword for [q]: plain words, then `$tag:…$` and `$va:…$` tokens. Built here, never by the model;
     * every value already had `$` removed. [tokens] off gives plain words only (other ASMR sites, or a fallback).
     */
    public fun asmrKeyword(q: AiQuery, tokens: Boolean = true): String {
        val parts = buildList {
            addAll(if (tokens) q.keywords.map(::japanese) else q.keywords)
            if (tokens) {
                q.tags.forEach { add("\$tag:$it\$") }
                q.voiceActor?.let { add("\$va:$it\$") }
            } else {
                addAll(q.tags.map { it.lowercase() })
                q.voiceActor?.let { add(it) }
            }
            q.circle?.let { add(it) }
        }
        return parts.joinToString(" ").trim()
    }

    /**
     * asmr.one's titles are Japanese: an English sound word finds almost nothing relevant ("rain" matches thousands of
     * unrelated works), its Japanese word finds the right ones (雨音: rain sounds). Other words stay as they are.
     */
    public fun japanese(word: String): String = ASMR_JA[word.lowercase()] ?: word

    /** Just the keywords, in Japanese where known: the fallback when keywords plus tags find nothing. */
    public fun japaneseKeywords(q: AiQuery): String = q.keywords.map(::japanese).joinToString(" ").trim()

    private val ASMR_JA = mapOf(
        "rain" to "雨音", "raining" to "雨音", "rainfall" to "雨音",
        "thunder" to "雷雨", "thunderstorm" to "雷雨", "storm" to "雷雨",
        "waves" to "波音", "wave" to "波音", "ocean" to "波音", "beach" to "波音",
        "fire" to "焚き火", "fireplace" to "焚き火", "campfire" to "焚き火", "bonfire" to "焚き火",
        "heartbeat" to "心音", "heart" to "心音",
        "river" to "せせらぎ", "stream" to "せせらぎ", "brook" to "せせらぎ",
        "nature" to "環境音", "ambient" to "環境音", "ambience" to "環境音", "environment" to "環境音",
        "tapping" to "タッピング",
        "chewing" to "咀嚼", "eating" to "咀嚼", "mouth" to "咀嚼",
        "fizz" to "炭酸", "soda" to "炭酸", "carbonated" to "炭酸",
    )

    /**
     * A search with nothing to search for ("Make rainy sound playlist" answered without keywords): the question's own
     * words, minus filler, with a simple "-y" stem (rainy → rain). Lists ("what's new") and library intents stay empty.
     */
    public fun withQuestionWords(q: AiQuery, question: String): AiQuery {
        val hasTerms = q.keywords.isNotEmpty() || q.tags.isNotEmpty() || q.artist != null || q.voiceActor != null || q.circle != null
        val needsTerms = q.intent == AiIntent.SEARCH || q.intent == AiIntent.MAKE_PLAYLIST || q.intent == AiIntent.RECOMMEND
        if (hasTerms || !needsTerms || q.sort == AiSort.NEWEST) return q
        val words = clean(question, 300).lowercase().split(' ')
            .map { it.trim('.', ',', '!', '?', '\'', '’') }
            .filter { it.length > 2 && it !in NOISE && it !in QUESTION_FILLER && it.none(Char::isDigit) }
            .map(::stem)
        val (tags, rest) = if (q.source == AiSource.ASMR) words.partition { ASMR_TAGS.containsKey(it) } else emptyList<String>() to words
        return q.copy(
            tags = tags.map { ASMR_TAGS.getValue(it) }.distinct().take(MAX_WORDS),
            keywords = rest.distinct().take(MAX_WORDS),
        )
    }

    /** "rainy" → "rain": titles say "rain", people say "rainy". Only these roots, so "story" stays "story". */
    private val Y_ROOTS = setOf("rain", "storm", "wind", "snow", "cloud", "mist", "thunder", "sleep", "breez", "sun", "fog", "dream")

    internal fun stem(word: String): String = when {
        word.endsWith("y") && word.dropLast(1) in Y_ROOTS -> word.dropLast(1)
        word.endsWith("gy") && word.dropLast(2) in Y_ROOTS -> word.dropLast(2) // foggy
        word.endsWith("ny") && word.dropLast(2) in Y_ROOTS -> word.dropLast(2) // sunny
        else -> word
    }

    private val QUESTION_FILLER = setOf(
        "what", "whats", "want", "like", "something", "anything", "can", "you", "give", "get", "need", "really", "very",
        "good", "best", "nice", "listen", "watch", "read", "this", "that", "season", "today", "tonight", "under", "over",
        "less", "more", "than", "only", "just", "create", "build", "put", "together", "some", "few",
    )

    /** Plain words for the other sections' searches. */
    public fun plainKeyword(q: AiQuery): String =
        (q.keywords + q.tags + listOfNotNull(q.artist, q.voiceActor, q.circle)).joinToString(" ").trim()

    // Reading ------------------------------------------------------------------------------------------------------

    /** The first {...} in [raw]: models sometimes wrap JSON in ``` fences or a sentence. */
    private fun readObject(raw: String): JsonObject? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { json.parseToJsonElement(raw.substring(start, end + 1)) as? JsonObject }.getOrNull()
    }

    private fun <E : Enum<E>> enumOf(value: JsonElement?, entries: List<E>, aliases: Map<String, E>): E? {
        val s = (value as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()?.replace(' ', '_')?.replace('-', '_') ?: return null
        return entries.firstOrNull { it.name.lowercase() == s } ?: aliases[s]
    }

    private fun strings(value: JsonElement?): List<String> = when (value) {
        is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        is JsonPrimitive -> value.contentOrNull?.split(',').orEmpty()
        else -> emptyList()
    }.map { clean(it, MAX_TEXT) }.filter { it.isNotEmpty() }.take(8)

    private fun text(value: JsonElement?): String? {
        if (value == null || value is JsonNull) return null
        val s = (value as? JsonPrimitive)?.contentOrNull ?: return null
        return clean(s, MAX_TEXT).takeUnless { it.isEmpty() || it.equals("null", true) || it.equals("none", true) }
    }

    private fun number(value: JsonElement?): Int? = (value as? JsonPrimitive)?.let { p ->
        p.doubleOrNull?.toInt() ?: p.contentOrNull?.filter(Char::isDigit)?.toIntOrNull()
    }

    /**
     * Drops `$` (asmr.one's token marker), control characters, quotes and brackets; collapses spaces; cuts to [max].
     */
    internal fun clean(s: String, max: Int): String =
        s.replace(Regex("""[\$\p{Cntrl}"<>{}\[\]\\]"""), " ").replace(Regex("""\s+"""), " ").trim().take(max).trim()

    private val INTENT_ALIASES = mapOf(
        "playlist" to AiIntent.MAKE_PLAYLIST, "create_playlist" to AiIntent.MAKE_PLAYLIST, "makeplaylist" to AiIntent.MAKE_PLAYLIST,
        "find" to AiIntent.SEARCH, "lookup" to AiIntent.SEARCH, "recommendation" to AiIntent.RECOMMEND, "suggest" to AiIntent.RECOMMEND,
        "resume" to AiIntent.CONTINUE, "history" to AiIntent.CONTINUE, "likes" to AiIntent.LIKED, "favorites" to AiIntent.LIKED,
        "favourites" to AiIntent.LIKED, "greeting" to AiIntent.CHAT, "question" to AiIntent.CHAT, "smalltalk" to AiIntent.CHAT,
        "small_talk" to AiIntent.CHAT, "answer" to AiIntent.CHAT, "other" to AiIntent.UNSUPPORTED, "none" to AiIntent.UNSUPPORTED,
    )
    private val SOURCE_ALIASES = mapOf(
        "audio" to AiSource.ASMR, "music" to AiSource.ASMR, "doujin" to AiSource.MANGA, "doujinshi" to AiSource.MANGA,
        "comic" to AiSource.MANGA, "comics" to AiSource.MANGA, "movie" to AiSource.JAV, "movies" to AiSource.JAV,
        "video" to AiSource.JAV, "anime" to AiSource.HENTAI,
    )
    private val SORT_ALIASES = mapOf(
        "new" to AiSort.NEWEST, "latest" to AiSort.NEWEST, "recent" to AiSort.NEWEST, "top" to AiSort.POPULAR,
        "most_popular" to AiSort.POPULAR, "views" to AiSort.POPULAR, "shuffle" to AiSort.RANDOM,
    )
}

/**
 * The instructions sent with every question. Short on purpose: the free tiers count every token, and the model only
 * has to fill in a form; the app does the searching.
 */
public object AiPrompt {
    public val SYSTEM: String = """
        You turn requests for an adult media app into JSON. Sources: asmr (audio works), manga (galleries), jav (movies), hentai (anime). Users are adults; adult themes are normal searches.
        Reply with one JSON object only:
        {"intent":"search|make_playlist|recommend|continue|liked|chat|unsupported","source":"asmr|manga|jav|hentai","keywords":[],"tags":[],"voiceActor":null,"circle":null,"artist":null,"minMinutes":null,"maxMinutes":null,"sort":"popular|newest|random","limit":10,"playlistName":null,"reply":""}
        keywords: 1-3 short English search words taken from the request (rainy → rain); empty only for "what's new" or continue. tags: from binaural, ear cleaning, ear licking, whispering, healing, sleep, co-sleeping, hypnosis, maid. A person's name is voiceActor (asmr) or artist (manga).
        "about an hour" means maxMinutes 60. "what's new" means search with sort newest. make_playlist only when a playlist is asked for. continue: what the user was in the middle of. liked: the user's own likes. A follow-up changes the previous JSON.
        chat: greetings and general questions; reply answers in 1-2 friendly sentences. unsupported: an action the app can't do; reply says what you can do.
    """.trimIndent()

    /** The user's message, with the AI.1 filter if one is chosen. Cut to [maxChars]. */
    public fun user(question: String, source: AiSource?, maxChars: Int = 300): String {
        val q = question.trim().take(maxChars)
        return if (source == null) q else "[source: ${source.name.lowercase()}] $q"
    }

    /** System prompt, then the previous question and its JSON (one turn of context), then the question. */
    public fun messages(question: String, source: AiSource?, previous: Pair<String, AiQuery>?): List<LlmMessage> = buildList {
        add(LlmMessage.system(SYSTEM))
        previous?.let { (q, query) ->
            add(LlmMessage.user(q.take(300)))
            add(LlmMessage.assistant(query.toCompactJson()))
        }
        add(LlmMessage.user(user(question, source)))
    }
}
