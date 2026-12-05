package app.echo.android.feature.ai

import app.echo.core.ai.AiQueryBuilder
import app.echo.data.model.Track
import app.echo.data.repository.StoredAskChat
import app.echo.data.repository.StoredAskTurn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Chats on the device: each answer is kept as a small JSON snapshot (text, cards, tracks, the query), so an old chat
 * opens as it was without asking the provider or the sites again. A snapshot that can't be read becomes a plain line.
 */
internal object AskChatCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    fun encode(chat: AskChat): StoredAskChat = StoredAskChat(
        id = chat.id,
        title = chat.title,
        sections = chat.sections.map { it.name },
        note = chat.note,
        updatedAt = chat.time,
        turns = chat.turns.mapNotNull { t -> snapshot(t.answer)?.let { StoredAskTurn(t.question, json.encodeToString(Snapshot.serializer(), it)) } },
    )

    /** [nextId] numbers the turns for this session (the screen keys answers by turn id). */
    fun decode(chat: StoredAskChat, nextId: () -> Long): AskChat = AskChat(
        id = chat.id,
        title = chat.title,
        sections = chat.sections.mapNotNull { name -> AskFilter.entries.firstOrNull { it.name == name } },
        note = chat.note,
        time = chat.updatedAt,
        turns = chat.turns.map { AskTurn(nextId(), it.question, answer(it.answer)) },
    )

    private fun snapshot(a: AskAnswer): Snapshot? = when (a) {
        is AskAnswer.Working -> null
        is AskAnswer.Works -> Snapshot(
            kind = WORKS, text = a.text, steps = a.steps.map { it.text }, summary = a.stepsSummary, works = a.works,
            tracks = a.tracks.map(::stored), followUps = a.followUps, name = a.playlistName, query = a.query?.toCompactJson(),
        )
        is AskAnswer.PlaylistDraft -> Snapshot(kind = DRAFT, name = a.name, tracks = a.tracks.map(::stored))
        is AskAnswer.PlaylistCreated -> Snapshot(
            kind = CREATED, name = a.name, playlistId = a.playlistId, tracks = a.tracks.map(::stored), followUps = a.followUps,
        )
        is AskAnswer.Mixed -> Snapshot(
            kind = MIXED, text = a.text, manga = a.manga, total = a.mangaTotal, hentaiText = a.hentaiText, hentai = a.hentai,
            movies = a.movies, steps = a.steps.map { it.text }, summary = a.stepsSummary, query = a.query?.toCompactJson(),
        )
        is AskAnswer.Text -> Snapshot(kind = TEXT, text = a.text, query = a.query?.toCompactJson())
        AskAnswer.Offline -> Snapshot(kind = OFFLINE)
        is AskAnswer.Failed -> Snapshot(kind = FAILED, text = a.message)
    }

    private fun answer(raw: String): AskAnswer {
        val s = runCatching { json.decodeFromString(Snapshot.serializer(), raw) }.getOrNull() ?: return AskAnswer.Text("")
        val query = s.query?.let { AiQueryBuilder.parse(it) }
        val steps = s.steps.map { AskStep(it, done = true) }
        val tracks = s.tracks.map(::track)
        return when (s.kind) {
            WORKS -> AskAnswer.Works(steps, s.summary.orEmpty(), s.text, s.works, tracks, s.followUps, s.name ?: "New playlist", query)
            DRAFT -> AskAnswer.PlaylistDraft(s.name.orEmpty(), tracks)
            CREATED -> AskAnswer.PlaylistCreated(s.name.orEmpty(), s.playlistId, tracks, s.followUps)
            MIXED -> AskAnswer.Mixed(s.text, s.manga, s.total ?: s.manga.size, s.hentaiText, s.hentai, s.movies, steps, s.summary, query)
            OFFLINE -> AskAnswer.Offline
            FAILED -> AskAnswer.Failed(s.text)
            else -> AskAnswer.Text(s.text, query)
        }
    }

    private fun stored(t: AskTrack) = StoredTrack(
        t.title, t.subtitle, t.durationMs, t.cover,
        t.track?.let { StoredTrack.Playable(it.id, it.workId, it.sourceId, it.title, it.artist, it.coverUrl, it.durationMs, it.startMs, it.endMs) },
    )

    private fun track(s: StoredTrack) = AskTrack(
        s.title, s.subtitle, s.durationMs, s.cover,
        s.track?.let { Track(it.id, it.workId, it.sourceId, it.title, it.artist, it.coverUrl, it.durationMs, it.startMs, it.endMs) },
    )

    private const val WORKS = "works"
    private const val DRAFT = "draft"
    private const val CREATED = "created"
    private const val MIXED = "mixed"
    private const val TEXT = "text"
    private const val OFFLINE = "offline"
    private const val FAILED = "failed"

    @Serializable
    private data class Snapshot(
        val kind: String,
        val text: String = "",
        val steps: List<String> = emptyList(),
        val summary: String? = null,
        val works: List<AskWork> = emptyList(),
        val tracks: List<StoredTrack> = emptyList(),
        val followUps: List<String> = emptyList(),
        val name: String? = null,
        val playlistId: Long? = null,
        val manga: List<AskGallery> = emptyList(),
        val total: Int? = null,
        val hentaiText: String? = null,
        val hentai: List<AskEpisode> = emptyList(),
        val movies: List<AskMovie> = emptyList(),
        val query: String? = null,
    )

    @Serializable
    private data class StoredTrack(
        val title: String,
        val subtitle: String,
        val durationMs: Long,
        val cover: String? = null,
        val track: Playable? = null,
    ) {
        @Serializable
        data class Playable(
            val id: String,
            val workId: String,
            val sourceId: String,
            val title: String,
            val artist: String,
            val coverUrl: String? = null,
            val durationMs: Long,
            val startMs: Long? = null,
            val endMs: Long? = null,
        )
    }
}
