package app.echo.android.feature.ai

import app.echo.core.ai.AiQuery
import app.echo.data.model.Track
import kotlinx.serialization.Serializable

/** AI.1's filter chips: which sources a question is about. */
enum class AskFilter { ALL, ASMR, MANGA, JAV, HENTAI }

/** One line of the "what I did" card (AI.2): a check when [done], a spinner while working. */
data class AskStep(val text: String, val done: Boolean)

/** An ASMR work card in an answer (AI.3). */
@Serializable
data class AskWork(val id: String, val title: String, val subtitle: String, val cover: String? = null)

/** A track of a playlist draft (AI.4). [track] is what gets saved and played; null only in previews. */
data class AskTrack(
    val title: String,
    val subtitle: String,
    val durationMs: Long,
    val cover: String? = null,
    val track: Track? = null,
)

/** A manga gallery card (AI.6). */
@Serializable
data class AskGallery(val id: String, val title: String, val pages: Int, val cover: String? = null)

/** A hentai episode card (AI.6). */
@Serializable
data class AskEpisode(val titleId: String, val title: String, val episode: Int, val cover: String? = null)

/** A JAV movie card. */
@Serializable
data class AskMovie(val id: String, val code: String, val title: String, val cover: String? = null)

/** What Nekohub answered, one per question. */
sealed interface AskAnswer {
    /** AI.2: still working; [steps] fill in as it goes. */
    data class Working(val steps: List<AskStep>) : AskAnswer

    /** AI.3: works found. [canSave] offers "Save as playlist" and "Play all" (tracks were picked). */
    data class Works(
        val steps: List<AskStep>,
        val stepsSummary: String,
        val text: String,
        val works: List<AskWork>,
        val tracks: List<AskTrack> = emptyList(),
        val followUps: List<String> = emptyList(),
        /** What AI.4 suggests as the playlist's name. */
        val playlistName: String = "New playlist",
        val query: AiQuery? = null,
    ) : AskAnswer {
        val canSave: Boolean get() = tracks.isNotEmpty()
    }

    /** AI.4: a playlist to check before it is saved. Nothing is written until Create playlist. */
    data class PlaylistDraft(val name: String, val tracks: List<AskTrack>) : AskAnswer

    /** AI.5: saved. [playlistId] opens it in the Library. */
    data class PlaylistCreated(
        val name: String,
        val playlistId: Long?,
        val tracks: List<AskTrack>,
        val followUps: List<String> = emptyList(),
    ) : AskAnswer

    /** AI.6: manga galleries, hentai titles (the first one large), JAV movies — whichever the question was about. */
    data class Mixed(
        val text: String,
        val manga: List<AskGallery> = emptyList(),
        val mangaTotal: Int = manga.size,
        val hentaiText: String? = null,
        val hentai: List<AskEpisode> = emptyList(),
        val movies: List<AskMovie> = emptyList(),
        val steps: List<AskStep> = emptyList(),
        val stepsSummary: String? = null,
        val query: AiQuery? = null,
    ) : AskAnswer

    /** A plain answer: nothing to show but a line (questions the app can't answer, empty libraries). */
    data class Text(val text: String, val query: AiQuery? = null) : AskAnswer

    /** AI.8. */
    data object Offline : AskAnswer

    /** The provider refused or failed (quota, bad key); [message] says what to do. */
    data class Failed(val message: String) : AskAnswer
}

data class AskTurn(val id: Long, val question: String, val answer: AskAnswer)

/** The query an answer came from, for follow-ups. */
val AskAnswer.query: AiQuery?
    get() = when (this) {
        is AskAnswer.Works -> query
        is AskAnswer.Mixed -> query
        is AskAnswer.Text -> query
        else -> null
    }

/** A past chat in AI.7. [time] is epoch millis of its last question. */
data class AskChat(
    val id: Long,
    val title: String,
    val sections: List<AskFilter>,
    val note: String? = null,
    val time: Long,
    val turns: List<AskTurn> = emptyList(),
)

/** Total running time of [tracks], "1 h 04 min" / "18 min". */
fun formatDuration(ms: Long): String {
    val totalMin = ((ms + 30_000) / 60_000).toInt()
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) "$h h ${m.toString().padStart(2, '0')} min" else "$m min"
}

/** A track length, "4:12". */
fun formatClock(ms: Long): String {
    val s = (ms / 1000).toInt()
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}
