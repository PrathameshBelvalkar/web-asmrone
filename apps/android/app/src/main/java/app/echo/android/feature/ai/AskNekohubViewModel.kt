package app.echo.android.feature.ai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.echo.android.AppContainer
import app.echo.data.model.AssistantSettings
import app.echo.data.repository.AskChatRepository
import app.echo.data.repository.MemoryAskChatRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Answers questions. The real one (Groq → query builder → repositories) comes next; [SampleAskEngine] gives the
 * Figma answers so the sheet can be built and tested first.
 */
interface AskEngine {
    /** [AskAnswer.Working] updates while it works, then the answer. */
    fun answer(question: String, filter: AskFilter, history: List<AskTurn>): Flow<AskAnswer>

    /** AI.4 Create playlist: saves it and returns its id (null when nothing could be saved). */
    suspend fun createPlaylist(name: String, tracks: List<AskTrack>): Long?

    /** AI.5 snackbar Undo. */
    suspend fun deletePlaylist(id: Long)
}

/** Everything the sheet shows. */
data class AskUiState(
    val hasKey: Boolean = false,
    val profileName: String = "",
    val filter: AskFilter = AskFilter.ALL,
    val turns: List<AskTurn> = emptyList(),
    val busy: Boolean = false,
    /** AI.1 full screen, before the first question. */
    val expanded: Boolean = false,
    /** AI.7. */
    val showingChats: Boolean = false,
    val chats: List<AskChat> = emptyList(),
    /** The sections the current chat is about, for the header's subtitle. */
    val sections: List<AskFilter> = emptyList(),
    /** AI.7 groups chats by day from this time; 0 is the clock (previews fix it). */
    val now: Long = 0,
)

private data class Session(
    val filter: AskFilter = AskFilter.ALL,
    val turns: List<AskTurn> = emptyList(),
    val busy: Boolean = false,
    val expanded: Boolean = false,
    val showingChats: Boolean = false,
    val chats: List<AskChat> = emptyList(),
    val chatId: Long? = null,
)

/**
 * Ask Nekohub's state, held by the shell so a chat survives closing the sheet. Chats are kept in memory for now
 * (they move to Room with the real engine); with "Keep chats" off, closing the sheet forgets the chat.
 */
class AskNekohubViewModel(
    private val engine: AskEngine,
    assistant: Flow<AssistantSettings>,
    hasKey: Flow<Boolean>,
    profileName: Flow<String>,
    private val isOnline: () -> Boolean,
    private val store: AskChatRepository = MemoryAskChatRepository(),
) : ViewModel() {
    constructor(container: AppContainer) : this(
        engine = container.askEngine,
        assistant = container.settings.settings.map { it.assistant },
        hasKey = combine(container.settings.settings, container.apiKeys.keys) { s, keys -> s.assistant.provider in keys },
        profileName = container.profile.profile.map { it.name },
        isOnline = container::isOnline,
        store = container.askChats,
    )

    private val session = MutableStateFlow(Session())
    private var job: Job? = null
    private var nextId = 1L
    private var keepChats = true

    init {
        viewModelScope.launch { assistant.collect { keepChats = it.keepChats } }
        // AI.7 lists what's on the device; the open chat keeps its live answers.
        viewModelScope.launch {
            store.chats.collect { stored ->
                val chats = stored.map { AskChatCodec.decode(it) { nextId++ } }
                session.update { it.copy(chats = chats) }
            }
        }
    }

    val state: StateFlow<AskUiState> = combine(session, hasKey, profileName) { s, key, name ->
        AskUiState(
            hasKey = key,
            profileName = name,
            filter = s.filter,
            turns = s.turns,
            busy = s.busy,
            expanded = s.expanded,
            showingChats = s.showingChats,
            chats = s.chats.sortedByDescending { it.time },
            sections = sectionsOf(s.turns, s.filter),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AskUiState())

    fun filter(f: AskFilter) = session.update { it.copy(filter = f) }
    fun expand(on: Boolean) = session.update { it.copy(expanded = on) }

    fun ask(question: String) {
        val q = question.trim()
        if (q.isEmpty() || session.value.busy) return
        val id = nextId++
        val history = session.value.turns
        session.update { it.copy(turns = it.turns + AskTurn(id, q, AskAnswer.Working(emptyList())), busy = true) }
        if (!isOnline()) {
            finish(id, AskAnswer.Offline)
            return
        }
        job = viewModelScope.launch {
            runCatching {
                engine.answer(q, session.value.filter, history).collect { answer -> setAnswer(id, answer) }
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                setAnswer(id, AskAnswer.Failed(e.message ?: ""))
            }
            session.update { it.copy(busy = false) }
            remember()
        }
    }

    /** AI.2 Stop: the question stays, without an answer. */
    fun stop() {
        job?.cancel()
        session.update { s -> s.copy(busy = false, turns = s.turns.filterNot { it.answer is AskAnswer.Working }) }
    }

    /** AI.8 Try again / the ↻ under an answer: ask the same question again in place of the answer. */
    fun retry(turnId: Long) {
        val turn = session.value.turns.firstOrNull { it.id == turnId } ?: return
        session.update { s -> s.copy(turns = s.turns.filterNot { it.id == turnId }) }
        ask(turn.question)
    }

    /** AI.3 Save as playlist → AI.4. [question] is what the chat shows as the user's message. */
    fun draftPlaylist(turnId: Long, question: String) {
        if (session.value.busy) return
        val answer = session.value.turns.firstOrNull { it.id == turnId }?.answer as? AskAnswer.Works ?: return
        val id = nextId++
        session.update { it.copy(turns = it.turns + AskTurn(id, question, AskAnswer.PlaylistDraft(answer.playlistName, answer.tracks))) }
        remember()
    }

    fun renameDraft(turnId: Long, name: String) = editDraft(turnId) { copy(name = name.trim().ifEmpty { this.name }) }
    fun removeFromDraft(turnId: Long, index: Int) = editDraft(turnId) { copy(tracks = tracks.filterIndexed { i, _ -> i != index }) }

    /** AI.4 Cancel: the draft goes; nothing was saved. */
    fun cancelDraft(turnId: Long) = session.update { s -> s.copy(turns = s.turns.filterNot { it.id == turnId }) }

    /** AI.4 Create playlist → AI.5. Calls [onCreated] with the new id, for the snackbar's Undo. */
    fun createPlaylist(turnId: Long, onCreated: (Long?) -> Unit) {
        val draft = session.value.turns.firstOrNull { it.id == turnId }?.answer as? AskAnswer.PlaylistDraft ?: return
        if (draft.tracks.isEmpty()) return
        viewModelScope.launch {
            val id = engine.createPlaylist(draft.name, draft.tracks)
            setAnswer(
                turnId,
                AskAnswer.PlaylistCreated(draft.name, id, draft.tracks, followUps = listOf("Set a sleep timer for 1 h", "Make one for focus")),
            )
            remember()
            onCreated(id)
        }
    }

    /** AI.5 Undo: deletes the playlist and goes back to the draft. */
    fun undoPlaylist(turnId: Long) {
        val created = session.value.turns.firstOrNull { it.id == turnId }?.answer as? AskAnswer.PlaylistCreated ?: return
        viewModelScope.launch {
            created.playlistId?.let { engine.deletePlaylist(it) }
            setAnswer(turnId, AskAnswer.PlaylistDraft(created.name, created.tracks))
        }
    }

    /** Header ✎: starts a new chat; the current one goes to AI.7. */
    fun newChat() {
        stop()
        remember()
        session.update { it.copy(turns = emptyList(), chatId = null, showingChats = false, expanded = false) }
    }

    fun showChats(on: Boolean) = session.update { it.copy(showingChats = on) }

    fun openChat(id: Long) {
        stop()
        remember()
        val chat = session.value.chats.firstOrNull { it.id == id } ?: return
        session.update { it.copy(turns = chat.turns, chatId = chat.id, showingChats = false) }
    }

    fun deleteChat(id: Long) {
        session.update { s -> s.copy(chats = s.chats.filterNot { it.id == id }, chatId = s.chatId.takeUnless { it == id }) }
        viewModelScope.launch { store.delete(id) }
    }

    fun deleteAllChats() {
        session.update { it.copy(chats = emptyList(), chatId = null) }
        viewModelScope.launch { store.deleteAll() }
    }

    /** The sheet closed. With "Keep chats" off, the chat is forgotten. */
    fun onSheetClosed() {
        if (!keepChats) {
            stop()
            session.update { s -> s.copy(turns = emptyList(), chatId = null, chats = s.chats.filterNot { it.id == s.chatId }) }
        }
        session.update { it.copy(showingChats = false, expanded = false) }
    }

    private fun editDraft(turnId: Long, change: AskAnswer.PlaylistDraft.() -> AskAnswer.PlaylistDraft) {
        val draft = session.value.turns.firstOrNull { it.id == turnId }?.answer as? AskAnswer.PlaylistDraft ?: return
        setAnswer(turnId, draft.change())
    }

    private fun setAnswer(turnId: Long, answer: AskAnswer) = session.update { s ->
        s.copy(turns = s.turns.map { if (it.id == turnId) it.copy(answer = answer) else it })
    }

    private fun finish(turnId: Long, answer: AskAnswer) {
        setAnswer(turnId, answer)
        session.update { it.copy(busy = false) }
        remember()
    }

    /** Keeps the current chat in the AI.7 list (its title is the first question). */
    private fun remember() {
        val s = session.value
        val turns = s.turns.filterNot { it.answer is AskAnswer.Working }
        if (turns.isEmpty()) return
        val id = s.chatId ?: System.currentTimeMillis()
        val chat = AskChat(
            id = id,
            title = turns.first().question,
            sections = sectionsOf(turns, s.filter),
            note = if (turns.any { it.answer is AskAnswer.PlaylistCreated }) "Playlist created" else null,
            time = System.currentTimeMillis(),
            turns = turns,
        )
        session.update { it.copy(chatId = id, chats = it.chats.filterNot { c -> c.id == id } + chat) }
        if (keepChats) viewModelScope.launch { store.save(AskChatCodec.encode(chat)) }
    }

    private fun sectionsOf(turns: List<AskTurn>, filter: AskFilter): List<AskFilter> {
        val found = turns.flatMap { t ->
            when (t.answer) {
                is AskAnswer.Works, is AskAnswer.PlaylistDraft, is AskAnswer.PlaylistCreated -> listOf(AskFilter.ASMR)
                is AskAnswer.Mixed -> listOfNotNull(
                    AskFilter.MANGA.takeIf { t.answer.manga.isNotEmpty() },
                    AskFilter.JAV.takeIf { t.answer.movies.isNotEmpty() },
                    AskFilter.HENTAI.takeIf { t.answer.hentai.isNotEmpty() },
                )
                else -> emptyList()
            }
        }.distinct()
        return found.ifEmpty { if (filter == AskFilter.ALL) emptyList() else listOf(filter) }
    }
}

/**
 * The Figma answers (AI.2–AI.6), for building the sheet before the real engine: it reads the question for a few
 * words ("save … as", manga / hentai) and answers with placeholder works. Saves nothing.
 */
class SampleAskEngine(private val stepDelayMs: Long = 450) : AskEngine {
    override fun answer(question: String, filter: AskFilter, history: List<AskTurn>): Flow<AskAnswer> = flow {
        val q = question.lowercase()
        // "Save it as Rainy sleep": the tracks of the last answer, to check before saving (AI.4).
        val saveAs = Regex("""\bsave\b.*?\bas\b\s+(.+)""", RegexOption.IGNORE_CASE).find(question)
        val lastTracks = history.asReversed().firstNotNullOfOrNull { (it.answer as? AskAnswer.Works)?.tracks?.takeIf(List<AskTrack>::isNotEmpty) }
        if (saveAs != null && lastTracks != null) {
            emit(AskAnswer.PlaylistDraft(saveAs.groupValues[1].trim().trimEnd('.', '!').ifEmpty { DEFAULT_NAME }, lastTracks))
            return@flow
        }
        val mangaQuestion = filter == AskFilter.MANGA || filter == AskFilter.HENTAI ||
            listOf("manga", "gallery", "galleries", "hentai", "artist").any { it in q }
        val steps = if (mangaQuestion) {
            listOf("Read your history · last manga", "Searched Manga · Artist Name", "Looked for an adaptation in Hentai")
        } else {
            listOf("Read your liked ASMR · 42 works", "Searched asmr.one · rain, sleep, binaural", "Picking tracks to fill about 1 h…")
        }
        for (i in steps.indices) {
            emit(AskAnswer.Working(steps.mapIndexed { j, s -> AskStep(s, done = j < i) }.take(i + 1)))
            delay(stepDelayMs)
        }
        val done = steps.map { AskStep(it.removeSuffix("…"), true) }
        if (mangaQuestion) {
            emit(
                AskAnswer.Mixed(
                    text = "Artist Name has 12 galleries. These are the most popular:",
                    manga = (1..3).map { AskGallery("g$it", "Gallery title $it", 23) },
                    mangaTotal = 12,
                    hentaiText = "Yes, one adaptation:",
                    hentai = listOf(AskEpisode("h1", "Title name", 1)),
                ),
            )
        } else {
            emit(
                AskAnswer.Works(
                    steps = done,
                    stepsSummary = "42 liked works, 1 search",
                    text = "Here are 6 rainy works for sleep. Together they run 1 h 04 min, and 4 of them are binaural.",
                    works = SampleWorks,
                    tracks = SampleTracks,
                    followUps = listOf("Only binaural", "Shorter · 30 min", "No talking"),
                    playlistName = DEFAULT_NAME,
                ),
            )
        }
    }

    override suspend fun createPlaylist(name: String, tracks: List<AskTrack>): Long? = null
    override suspend fun deletePlaylist(id: Long) = Unit

    companion object {
        const val DEFAULT_NAME = "Rainy sleep"
    }
}

internal val SampleWorks = listOf(
    AskWork("w1", "Rainy night library", "Circle Aoi · 18 min"),
    AskWork("w2", "Rain on a tin roof", "Studio Komorebi · 12 min"),
    AskWork("w3", "Whispered bedtime story", "Circle Aoi · 9 min"),
    AskWork("w4", "Thunder far away", "Circle Aoi · 11 min"),
    AskWork("w5", "Umbrella walk", "Studio Komorebi · 7 min"),
    AskWork("w6", "Window seat", "Circle Aoi · 7 min"),
)

internal val SampleTracks = listOf(
    AskTrack("01 · Opening, whispered", "Circle Aoi", 252_000),
    AskTrack("03 · Rain and heartbeat", "Studio Komorebi", 570_000),
    AskTrack("02 · Ear cleaning (left → right)", "Circle Aoi", 665_000),
    AskTrack("04 · Thunder far away", "Circle Aoi", 540_000),
    AskTrack("01 · Tin roof", "Studio Komorebi", 480_000),
    AskTrack("05 · Umbrella walk", "Studio Komorebi", 420_000),
    AskTrack("02 · Window seat", "Circle Aoi", 435_000),
    AskTrack("06 · Goodnight", "Circle Aoi", 478_000),
)
