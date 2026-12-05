package app.echo.android.feature.ai

import app.echo.android.feature.settings.musicSource
import app.echo.core.ai.AiIntent
import app.echo.core.ai.AiPrompt
import app.echo.core.ai.AiQuery
import app.echo.core.ai.AiQueryBuilder
import app.echo.core.ai.AiSort
import app.echo.core.ai.AiSource
import app.echo.core.ai.LlmAnswer
import app.echo.core.ai.LlmClient
import app.echo.core.ai.LlmError
import app.echo.core.ai.LlmMessage
import app.echo.core.ai.LlmProvider
import app.echo.data.model.AsmrFeedKind
import app.echo.data.model.AssistantProvider
import app.echo.data.model.ContinueItem
import app.echo.data.model.FeedPeriod
import app.echo.data.model.HentaiFilter
import app.echo.data.model.HentaiOrder
import app.echo.data.model.HentaiTitle
import app.echo.data.model.MovieKind
import app.echo.data.model.Section
import app.echo.data.model.Settings
import app.echo.data.model.Sources
import app.echo.data.model.Track
import app.echo.data.model.Work
import app.echo.data.repository.AsmrRepository
import app.echo.data.repository.ErrorKind
import app.echo.data.repository.HentaiRepository
import app.echo.data.repository.JavRepository
import app.echo.data.repository.LibraryRepository
import app.echo.data.repository.Load
import app.echo.data.repository.MangaRepository
import app.echo.data.repository.PlaylistRepository
import app.echo.data.repository.SettingsRepository
import app.echo.data.secure.ApiKeyStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

/** The sections' repositories, read when needed (the catalogue can switch between fake and real). */
class AskCatalog(
    val asmr: () -> AsmrRepository,
    val manga: () -> MangaRepository,
    val jav: () -> JavRepository,
    val hentai: () -> HentaiRepository,
)

/** A site answered with an error. */
private class CatalogError(val kind: ErrorKind) : Exception(kind.name)

/**
 * Ask Nekohub's real engine:
 *
 * 1. one small JSON-mode call to the user's provider turns the question into intent + filters ([AiPrompt]),
 * 2. [AiQueryBuilder] checks and clamps that JSON into an [AiQuery],
 * 3. a fixed lookup per intent reads the existing repositories (the sites and Room) for just what is needed.
 *
 * The model never sees catalogue data, so each question costs a few hundred tokens. Nothing is written until the
 * user confirms a playlist ([createPlaylist]).
 */
class LlmAskEngine(
    private val settings: SettingsRepository,
    private val apiKeys: ApiKeyStore,
    private val client: (AssistantProvider) -> LlmClient,
    private val catalog: AskCatalog,
    private val library: LibraryRepository,
    private val playlists: PlaylistRepository,
) : AskEngine {

    override fun answer(question: String, filter: AskFilter, history: List<AskTurn>): Flow<AskAnswer> = flow {
        val s = settings.settings.first()
        val provider = s.assistant.provider
        val key = apiKeys.keys.first()[provider]
        if (key == null) {
            emit(AskAnswer.Failed("Add a ${provider.displayName} API key in Settings › Ask Nekohub first."))
            return@flow
        }
        val steps = Steps(this)
        steps.start("Reading your question…")

        val previous = history.asReversed().firstNotNullOfOrNull { t -> t.answer.query?.let { t.question to it } }
        val forced = filter.source
        var llm: LlmAnswer? = null
        var model: String? = null
        var query: AiQuery = try {
            val (answer, used) = complete(provider, key, s, AiPrompt.messages(question, forced, previous))
            llm = answer
            model = used
            AiQueryBuilder.withQuestionWords(AiQueryBuilder.parse(answer.content, forced), question)
        } catch (e: LlmError) {
            // Quota used up, a model that's gone, a reply that wasn't JSON: a clear question is still read on the device.
            val local = if (e is LlmError.InvalidKey || e is LlmError.Offline) null else AiQueryBuilder.local(question, forced)
            if (local == null) {
                emit(errorAnswer(e, provider))
                return@flow
            }
            local
        }
        var onDevice = llm == null
        if (query.intent == AiIntent.UNSUPPORTED) {
            // Free models decline some adult themes at random; the words still make a normal search.
            AiQueryBuilder.local(question, forced)?.let { query = it; onDevice = true }
        }
        steps.done((if (onDevice) "Read on this device · " else "Understood · ") + describe(query))
        val cost = llm?.let { "${it.totalTokens} tokens · $model" } ?: "Read on this device"

        try {
            emit(lookup(query, s, steps, cost))
        } catch (e: CatalogError) {
            emit(if (e.kind == ErrorKind.OFFLINE) AskAnswer.Offline else AskAnswer.Failed("${sourceName(query, s)} didn't answer. Try again in a moment."))
        }
    }

    /** One completion; a model that's gone is swapped for the provider's default once, and the setting follows. */
    private suspend fun complete(
        provider: AssistantProvider,
        key: String,
        s: Settings,
        messages: List<LlmMessage>,
    ): Pair<LlmAnswer, String> {
        val c = client(provider)
        val model = s.assistant.model
        return try {
            c.chatJson(key, model, messages) to model
        } catch (e: LlmError.ModelGone) {
            if (model == provider.defaultModel) throw e
            settings.updateAssistant { withModel(provider.defaultModel) }
            c.chatJson(key, provider.defaultModel, messages) to provider.defaultModel
        }
    }

    private suspend fun lookup(q: AiQuery, s: Settings, steps: Steps, cost: String): AskAnswer {
        if (q.intent == AiIntent.CHAT || q.intent == AiIntent.UNSUPPORTED) {
            return AskAnswer.Text(q.reply ?: "I can find ASMR, manga, JAV and hentai, and make playlists. What would you like?", q)
        }
        val useLibrary = s.assistant.useLibrary
        if ((q.intent == AiIntent.CONTINUE || q.intent == AiIntent.LIKED) && !useLibrary) {
            return AskAnswer.Text("Reading your library is off. Turn on “Use my library” in Settings › Ask Nekohub.", q)
        }
        return when (q.source) {
            AiSource.ASMR -> asmr(q, s, steps, cost)
            AiSource.MANGA -> manga(q, useLibrary, steps, cost)
            AiSource.JAV -> jav(q, useLibrary, steps, cost)
            AiSource.HENTAI -> hentai(q, useLibrary, steps, cost)
        }
    }

    // ASMR -----------------------------------------------------------------------------------------------------------

    private suspend fun asmr(q: AiQuery, s: Settings, steps: Steps, cost: String): AskAnswer {
        val site = s.musicSource()
        val works: List<Work> = when (q.intent) {
            AiIntent.CONTINUE -> {
                val items = library.continueIn(Section.ASMR).first()
                steps.done("Read your listening history · ${items.size}")
                return continueAnswer(items, q, steps, cost, "Pick up where you left off:")
            }
            AiIntent.LIKED -> {
                val liked = playlists.likedWorks.first()
                steps.done("Read your liked ASMR · ${liked.size} works")
                liked.filter { matches(it, q) }.ifEmpty { if (q.keywords.isEmpty() && q.tags.isEmpty()) liked else emptyList() }
            }
            else -> {
                val tokens = site == Sources.asmrOne
                val attempts = listOf(
                    AiQueryBuilder.asmrKeyword(q, tokens),
                    if (tokens) AiQueryBuilder.japaneseKeywords(q) else "",
                    AiQueryBuilder.asmrKeyword(q, tokens = false),
                    q.keywords.joinToString(" "),
                    q.keywords.firstOrNull().orEmpty(),
                ).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                var found = emptyList<Work>()
                var searched = ""
                for (k in attempts) {
                    searched = k
                    found = catalog.asmr().search(k, 1).result()?.works.orEmpty()
                    if (found.isNotEmpty()) break
                }
                if (attempts.isEmpty()) {
                    val kind = when (q.sort) { AiSort.NEWEST -> AsmrFeedKind.NEW; AiSort.RANDOM -> AsmrFeedKind.RANDOM; else -> AsmrFeedKind.POPULAR }
                    found = catalog.asmr().feed(kind, FeedPeriod.ALL, 1).result()?.items.orEmpty()
                    steps.done("Read ${site.name} · ${kind.name.lowercase()}")
                } else {
                    steps.done("Searched ${site.name} · ${searched.replace(Regex("""\$(tag|va):"""), "").replace("$", "")}")
                }
                found
            }
        }
        val ordered = if (q.sort == AiSort.RANDOM) works.shuffled() else works.sortedBy { relevance(it, q) }

        if (q.intent == AiIntent.MAKE_PLAYLIST) return playlistAnswer(q, ordered, steps, cost)

        val picked = ordered.filter { fits(it, q) }.ifEmpty { ordered }.take(q.limit)
        if (picked.isEmpty()) return AskAnswer.Text("I couldn't find ASMR for “${describe(q)}”. Try other words.", q)
        val total = picked.sumOf { it.totalDurationMs }
        val text = buildString {
            append(worksFor(picked.size, q))
            if (total > 0 && picked.size > 1) append(" Together they run ${formatDuration(total)}.")
        }
        return AskAnswer.Works(
            steps = steps.list(),
            stepsSummary = cost,
            text = text,
            works = picked.map(::askWork),
            followUps = asmrFollowUps(q),
            playlistName = playlistName(q),
            query = q,
        )
    }

    /** Works until their time adds up to the target (an hour by default), then their tracks. */
    private suspend fun playlistAnswer(q: AiQuery, works: List<Work>, steps: Steps, cost: String): AskAnswer {
        val targetMs = (q.maxMinutes ?: q.minMinutes ?: DEFAULT_PLAYLIST_MIN) * 60_000L
        steps.start("Picking tracks to fill about ${formatDuration(targetMs)}…")
        val chosen = mutableListOf<Work>()
        val tracks = mutableListOf<AskTrack>()
        var shortest: Pair<Work, Track>? = null
        fun ask(w: Work, t: Track) = AskTrack(t.title, w.circle.ifBlank { t.artist }, t.durationMs, t.coverUrl ?: w.coverUrl, t)
        // The candidates' track lists, all at once rather than one site request after another.
        val details = coroutineScope {
            works.take(MAX_WORKS_FOR_PLAYLIST).map { w ->
                async {
                    if (w.tracks.isNotEmpty()) w
                    else try { catalog.asmr().work(w.id).result() } catch (e: CatalogError) { null }
                }
            }.awaitAll()
        }
        for (full in details) {
            if (full == null) continue
            if (tracks.sumOf { it.durationMs } >= targetMs) break
            val playable = full.tracks.filter { it.durationMs > 0 }
            playable.minByOrNull { it.durationMs }?.let { t -> if (shortest == null || t.durationMs < shortest!!.second.durationMs) shortest = full to t }
            var fromWork = 0L
            for (t in playable) {
                val sofar = tracks.sumOf { it.durationMs }
                if (sofar >= targetMs) break
                // A 3-hour track doesn't fit a 30-minute playlist: skip it, the next one may.
                if (sofar + t.durationMs > targetMs + PLAYLIST_SLACK_MS) continue
                // A mix, not one long work: each work gives at most about half the time (when others can fill it).
                if (fromWork > 0 && fromWork + t.durationMs > targetMs / 2 && works.size > 1) break
                fromWork += t.durationMs
                tracks += ask(full, t)
            }
            if (fromWork > 0) chosen += full
        }
        if (tracks.isEmpty()) shortest?.let { (w, t) -> tracks += ask(w, t); chosen += w }
        steps.done("Picked ${tracks.size} tracks from ${chosen.size} works")
        if (tracks.isEmpty()) return AskAnswer.Text("I couldn't find tracks for “${describe(q)}”. Try other words.", q)
        val total = tracks.sumOf { it.durationMs }
        return AskAnswer.Works(
            steps = steps.list(),
            stepsSummary = cost,
            text = "${worksFor(chosen.size, q)} ${tracks.size} ${if (tracks.size == 1) "track" else "tracks"}, ${formatDuration(total)} in all. Save it as a playlist?",
            works = chosen.map(::askWork),
            tracks = tracks,
            followUps = asmrFollowUps(q),
            playlistName = playlistName(q),
            query = q,
        )
    }

    private fun continueAnswer(items: List<ContinueItem>, q: AiQuery, steps: Steps, cost: String, text: String): AskAnswer {
        val open = items.filterNot { it.finished }.ifEmpty { items }.take(q.limit)
        if (open.isEmpty()) return AskAnswer.Text("There's nothing to pick up yet.", q)
        return AskAnswer.Works(
            steps = steps.list(),
            stepsSummary = cost,
            text = text,
            works = open.map { AskWork(it.id, it.title, it.subtitle.orEmpty(), it.coverUrl) },
            query = q,
        )
    }

    /**
     * 0: the words are in the title, tags or description; 1: no clue; 2: only in a name (asmr.one's search also
     * matches voice actors and circles: "雨音" finds the voice actor 雨音いお). A stable sort keeps the site's order within.
     */
    private fun relevance(w: Work, q: AiQuery): Int {
        val terms = (q.keywords + q.keywords.map(AiQueryBuilder::japanese)).distinct()
        if (terms.isEmpty()) return 1
        fun String.has(t: String) =
            if (t.any { it.code > 0x2E80 }) contains(t) else Regex("""\b${Regex.escape(t)}""", RegexOption.IGNORE_CASE).containsMatchIn(this)
        val about = (listOf(w.title, w.description.orEmpty()) + w.tags).joinToString(" ")
        val names = (w.voiceActors + w.circle).joinToString(" ")
        return when {
            terms.any { about.has(it) } -> 0
            terms.any { names.has(it) } -> 2
            else -> 1
        }
    }

    private fun worksFor(n: Int, q: AiQuery) = "Here ${if (n == 1) "is 1 work" else "are $n works"} for “${describe(q)}”."

    private fun matches(w: Work, q: AiQuery): Boolean {
        val hay = (listOf(w.title, w.circle) + w.voiceActors + w.tags).joinToString(" ").lowercase()
        return (q.keywords + q.tags.map { it.lowercase() }).any { it.lowercase() in hay }
    }

    private fun fits(w: Work, q: AiQuery): Boolean {
        val min = w.totalDurationMs / 60_000
        if (w.totalDurationMs <= 0) return true
        val lo = q.minMinutes
        val hi = q.maxMinutes
        return (lo == null || min >= lo) && (hi == null || min <= hi)
    }

    private fun askWork(w: Work): AskWork {
        val time = w.totalDurationMs.takeIf { it > 0 }?.let { " · ${formatDuration(it)}" }.orEmpty()
        return AskWork(w.id, w.title, w.circle + time, w.coverUrl)
    }

    private fun asmrFollowUps(q: AiQuery): List<String> = buildList {
        if ("Binaural" !in q.tags) add("Only binaural")
        if ((q.maxMinutes ?: 999) > 30) add("Shorter · 30 min")
        if (q.intent != AiIntent.MAKE_PLAYLIST) add("Make it a playlist") else add("About 2 hours")
    }

    /** The model's name without filler ("30 minute heartbeat playlist" → "Heartbeat"), else "Rain mix". */
    private fun playlistName(q: AiQuery): String {
        val given = q.playlistName
            ?.replace(Regex("""(?i)\b(playlist|mix|\d+\s*-?\s*(minutes?|mins?|hours?|hrs?|h))\b"""), " ")
            ?.replace(Regex("""\s+"""), " ")?.trim()
            ?.replaceFirstChar { it.uppercase() }
        return given?.takeIf { it.length > 1 }
            ?: (q.keywords + q.tags).firstOrNull()?.let { w -> w.replaceFirstChar { it.uppercase() } + " mix" }
            ?: "New playlist"
    }

    // Manga, JAV, Hentai ---------------------------------------------------------------------------------------------

    private suspend fun manga(q: AiQuery, useLibrary: Boolean, steps: Steps, cost: String): AskAnswer {
        if (q.intent == AiIntent.CONTINUE) {
            val items = library.continueIn(Section.MANGA).first()
            steps.done("Read your reading history · ${items.size}")
            return mangaFromHistory(items, q, steps, cost, "Pick up where you left off:")
        }
        if (q.intent == AiIntent.LIKED) {
            val saved = library.bookmarks.first()
            steps.done("Read your bookmarks · ${saved.size}")
            if (saved.isEmpty()) return AskAnswer.Text("You haven't bookmarked any manga yet.", q)
            return AskAnswer.Mixed(
                text = "Your bookmarks:",
                manga = saved.take(q.limit).map { AskGallery(it.id, it.title, it.pageCount, it.coverUrl) },
                mangaTotal = saved.size, steps = steps.list(), stepsSummary = cost, query = q,
            )
        }
        var words = AiQueryBuilder.plainKeyword(q)
        if (words.isEmpty() && q.intent == AiIntent.RECOMMEND && useLibrary) {
            // "More like the last one I read": that gallery's artist.
            val last = library.history(Section.MANGA).first().firstOrNull()
            val artist = last?.let { catalog.manga().gallery(it.id).result()?.artist }
            if (artist != null) {
                words = artist
                steps.done("Read your history · ${last.title}")
            }
        }
        val page = if (words.isEmpty()) {
            catalog.manga().browse(if (q.sort == AiSort.NEWEST) 0 else 1, null, 1).result()
        } else {
            catalog.manga().search(words, null, 1).result()
        }
        steps.done(if (words.isEmpty()) "Read Manga · ${if (q.sort == AiSort.NEWEST) "new" else "popular"}" else "Searched Manga · $words")
        val items = page?.items.orEmpty()
        if (items.isEmpty()) return AskAnswer.Text("I couldn't find manga for “${words.ifEmpty { describe(q) }}”.", q)
        val total = page?.total ?: items.size
        return AskAnswer.Mixed(
            text = if (words.isEmpty()) "These are on Manga now:" else "Found ${if (page?.hasMore == true && page.total == null) "plenty of" else total} galleries for “$words”. The first ones:",
            manga = items.take(q.limit.coerceAtMost(6)).map { AskGallery(it.id, it.title, it.pageCount, it.coverUrl) },
            mangaTotal = total,
            steps = steps.list(), stepsSummary = cost, query = q,
        )
    }

    private fun mangaFromHistory(items: List<ContinueItem>, q: AiQuery, steps: Steps, cost: String, text: String): AskAnswer {
        val open = items.filterNot { it.finished }.ifEmpty { items }.take(q.limit)
        if (open.isEmpty()) return AskAnswer.Text("There's nothing to pick up yet.", q)
        return AskAnswer.Mixed(
            text = text,
            manga = open.map { AskGallery(it.id, it.title, it.pageCount, it.coverUrl) },
            steps = steps.list(), stepsSummary = cost, query = q,
        )
    }

    private suspend fun jav(q: AiQuery, useLibrary: Boolean, steps: Steps, cost: String): AskAnswer {
        if (q.intent == AiIntent.CONTINUE || q.intent == AiIntent.LIKED) {
            val items = library.continueIn(Section.JAV).first()
            steps.done("Read your watch history · ${items.size}")
            if (items.isEmpty()) return AskAnswer.Text("There's nothing to pick up yet.", q)
            return AskAnswer.Mixed(
                text = "Pick up where you left off:",
                movies = items.take(q.limit).map { AskMovie(it.id, it.code.orEmpty(), it.title, it.coverUrl) },
                steps = steps.list(), stepsSummary = cost, query = q,
            )
        }
        val all = AiQueryBuilder.plainKeyword(q).split(' ').filter { it.isNotBlank() }
        val kind = if (all.any { it.equals("uncensored", true) }) MovieKind.UNCENSORED else MovieKind.CENSORED
        val words = all.filterNot { it.equals("uncensored", true) || it.equals("censored", true) }.joinToString(" ")
        val page = if (words.isEmpty()) {
            catalog.jav().latest(kind, upcoming = false, page = 1).result()
        } else {
            catalog.jav().search(words, kind, 1).result()
        }
        val label = if (kind == MovieKind.UNCENSORED) "JAV uncensored" else "JAV"
        steps.done(if (words.isEmpty()) "Read $label · latest" else "Searched $label · $words")
        val items = page?.items.orEmpty()
        if (items.isEmpty()) return AskAnswer.Text("I couldn't find movies for “${words.ifEmpty { describe(q) }}”.", q)
        return AskAnswer.Mixed(
            text = if (words.isEmpty()) "The latest releases:" else "Movies for “$words”:",
            movies = items.take(q.limit).map { AskMovie(it.id, it.code, it.title, it.coverUrl) },
            steps = steps.list(), stepsSummary = cost, query = q,
        )
    }

    private suspend fun hentai(q: AiQuery, useLibrary: Boolean, steps: Steps, cost: String): AskAnswer {
        val titles: List<HentaiTitle> = when {
            q.intent == AiIntent.LIKED -> library.likedTitles.first().also { steps.done("Read your liked titles · ${it.size}") }
            q.intent == AiIntent.CONTINUE -> {
                val items = library.continueIn(Section.HENTAI).first()
                steps.done("Read your watch history · ${items.size}")
                if (items.isEmpty()) return AskAnswer.Text("There's nothing to pick up yet.", q)
                return AskAnswer.Mixed(
                    text = "Pick up where you left off:",
                    hentai = items.take(q.limit).map { AskEpisode(it.id, it.title, 1, it.coverUrl) },
                    steps = steps.list(), stepsSummary = cost, query = q,
                )
            }
            else -> {
                val words = AiQueryBuilder.plainKeyword(q)
                if (words.isEmpty()) {
                    val shelves = catalog.hentai().seasons().result().orEmpty()
                    steps.done("Read Hentai · this season")
                    shelves.firstOrNull()?.items.orEmpty().sortedByDescending { it.views }
                } else {
                    hentaiSearch(q, steps)
                }
            }
        }
        if (titles.isEmpty()) return AskAnswer.Text("I couldn't find titles for “${describe(q)}”.", q)
        val picked = titles.take(q.limit.coerceAtMost(8))
        return AskAnswer.Mixed(
            text = when {
                q.intent == AiIntent.LIKED -> "Your liked titles:"
                AiQueryBuilder.plainKeyword(q).isEmpty() -> "This season's most watched:"
                else -> "Titles for “${describe(q)}”:"
            },
            hentai = picked.map { AskEpisode(it.id, it.title, 1, it.posterUrl ?: it.coverUrl) },
            steps = steps.list(), stepsSummary = cost, query = q,
        )
    }

    /**
     * The site's search reads titles only ("mother son" finds nothing), so words that name one of its genre tags go
     * to the tag filter (newest first when asked); the rest stay a title search, then each word on its own.
     */
    /** The site's tag names, read once per app run (a full extra request otherwise). */
    @Volatile private var hentaiTags: List<String>? = null

    private suspend fun hentaiSearch(q: AiQuery, steps: Steps): List<HentaiTitle> {
        val tags = hentaiTags ?: try {
            catalog.hentai().tags().result().orEmpty().map { it.name }.takeIf { it.isNotEmpty() }?.also { hentaiTags = it }
        } catch (e: CatalogError) { null }.orEmpty()
        fun tagFor(word: String): String? {
            val w = word.lowercase()
            val candidates = listOfNotNull(w, w.removeSuffix("s"), "${w}s", HENTAI_WORDS[w])
            return tags.firstOrNull { t -> candidates.any { it.equals(t, ignoreCase = true) } }
        }
        val words = q.keywords + q.tags
        val tagged = words.mapNotNull(::tagFor).distinct()
        val rest = words.filter { tagFor(it) == null }
        val order = if (q.sort == AiSort.NEWEST) HentaiOrder.UPLOADED else HentaiOrder.VIEWS
        if (tagged.isNotEmpty()) {
            val withWords = catalog.hentai().filtered(HentaiFilter(query = rest.joinToString(" ").ifEmpty { null }, includeTags = tagged.toSet(), order = order), 1)
                .result()?.items.orEmpty()
            val found = withWords.ifEmpty {
                if (rest.isEmpty()) emptyList()
                else catalog.hentai().filtered(HentaiFilter(includeTags = tagged.toSet(), order = order), 1).result()?.items.orEmpty()
            }
            steps.done("Searched Hentai · tag ${tagged.joinToString(", ")}" + if (rest.isNotEmpty() && withWords.isNotEmpty()) " · ${rest.joinToString(" ")}" else "")
            if (found.isNotEmpty()) return found
        }
        val phrase = AiQueryBuilder.plainKeyword(q)
        var found = catalog.hentai().search(phrase).result().orEmpty()
        if (found.isEmpty() && words.size > 1) {
            found = words.flatMap { catalog.hentai().search(it).result().orEmpty() }.distinctBy { it.id }
        }
        steps.done("Searched Hentai · $phrase")
        return if (q.sort == AiSort.NEWEST) found.sortedByDescending { it.year } else found
    }

    // Playlists ------------------------------------------------------------------------------------------------------

    override suspend fun createPlaylist(name: String, tracks: List<AskTrack>): Long? {
        val playable = tracks.mapNotNull { it.track }
        if (playable.isEmpty()) return null
        val id = playlists.create(name)
        playable.forEach { playlists.add(id, it) }
        return id
    }

    override suspend fun deletePlaylist(id: Long) = playlists.delete(id)

    // Helpers --------------------------------------------------------------------------------------------------------

    /** The first answer of a repository call that isn't Loading. */
    private suspend fun <T> Flow<Load<T>>.result(): T? = when (val l = first { it !is Load.Loading }) {
        is Load.Content -> l.value
        Load.Empty -> null
        is Load.Error -> throw CatalogError(l.kind)
        Load.Loading -> null
    }

    private fun errorAnswer(e: LlmError, provider: AssistantProvider): AskAnswer = when (e) {
        is LlmError.Offline -> AskAnswer.Offline
        is LlmError.InvalidKey -> AskAnswer.Failed("${provider.displayName} refused your API key. Check it in Settings › Ask Nekohub.")
        is LlmError.RateLimited -> AskAnswer.Failed(
            "${provider.displayName}'s free limit is used up for now." + (e.retryAfterSec?.let { " Try again in ${it}s." } ?: " Try again in a minute."),
        )
        is LlmError.ModelGone -> AskAnswer.Failed("The model ${e.model} isn't available any more. Pick another in Settings › Ask Nekohub.")
        is LlmError.Failed -> AskAnswer.Failed("${provider.displayName} couldn't answer (${e.status}). Try again.")
    }

    private fun sourceName(q: AiQuery, s: Settings): String = when (q.source) {
        AiSource.ASMR -> s.musicSource().name
        AiSource.MANGA -> "Manga"
        AiSource.JAV -> "JAV"
        AiSource.HENTAI -> "Hentai"
    }

    /** "rain · Binaural · about 1 h", for the steps and the answer's text. */
    private fun describe(q: AiQuery): String {
        val parts = q.keywords + q.tags + listOfNotNull(q.artist, q.voiceActor, q.circle)
        val time = q.maxMinutes?.let { "up to ${formatDuration(it * 60_000L)}" } ?: q.minMinutes?.let { "over ${formatDuration(it * 60_000L)}" }
        return (parts + listOfNotNull(time)).joinToString(" · ").ifEmpty {
            when (q.intent) {
                AiIntent.CONTINUE -> "continue"
                AiIntent.LIKED -> "your likes"
                else -> if (q.sort == AiSort.NEWEST) "what's new" else "popular"
            }
        }
    }

    /** The AI.2 card's lines, emitted as they change. */
    private class Steps(private val out: FlowCollector<AskAnswer>) {
        private val lines = mutableListOf<AskStep>()
        suspend fun start(text: String) {
            lines.removeAll { !it.done }
            lines += AskStep(text, done = false)
            out.emit(AskAnswer.Working(lines.toList()))
        }
        suspend fun done(text: String) {
            lines.removeAll { !it.done }
            lines += AskStep(text, done = true)
            out.emit(AskAnswer.Working(lines.toList()))
        }
        fun list(): List<AskStep> = lines.filter { it.done }
    }

    private companion object {
        const val DEFAULT_PLAYLIST_MIN = 60
        /** Everyday words for the site's tag names. */
        val HENTAI_WORDS = mapOf(
            "mother" to "milf", "mom" to "milf", "mommy" to "milf", "mature" to "milf", "tits" to "big boobs",
            "boobs" to "big boobs", "breasts" to "big boobs", "tentacles" to "tentacle", "school" to "school girl",
            "schoolgirl" to "school girl", "maid" to "maid", "nurse" to "nurse", "elf" to "elf", "succubus" to "succubus",
        )
        const val MAX_WORKS_FOR_PLAYLIST = 8
        const val PLAYLIST_SLACK_MS = 10 * 60_000L
    }
}

val AssistantProvider.llm: LlmProvider
    get() = when (this) {
        AssistantProvider.GROQ -> LlmProvider.GROQ
        AssistantProvider.GEMINI -> LlmProvider.GEMINI
    }

val AssistantProvider.displayName: String
    get() = when (this) {
        AssistantProvider.GROQ -> "Groq"
        AssistantProvider.GEMINI -> "Gemini"
    }

/** The filter chip as the source the model must use; null for All. */
val AskFilter.source: AiSource?
    get() = when (this) {
        AskFilter.ALL -> null
        AskFilter.ASMR -> AiSource.ASMR
        AskFilter.MANGA -> AiSource.MANGA
        AskFilter.JAV -> AiSource.JAV
        AskFilter.HENTAI -> AiSource.HENTAI
    }

/** Checks a key by listing the provider's models (costs no tokens). Offline throws, so S.17 can say so. */
class LlmKeyVerifier(private val client: (AssistantProvider) -> LlmClient) : AssistantKeyVerifier {
    override suspend fun verify(provider: AssistantProvider, key: String): Boolean = try {
        client(provider).verify(key)
    } catch (e: CancellationException) {
        throw e
    } catch (e: LlmError.Offline) {
        throw e
    } catch (e: LlmError) {
        false
    }
}
