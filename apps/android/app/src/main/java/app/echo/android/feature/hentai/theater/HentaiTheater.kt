package app.echo.android.feature.hentai.theater

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import app.echo.android.R
import app.echo.android.feature.shared.theater.TheaterMedia
import app.echo.android.feature.shared.theater.TheaterRoute
import app.echo.android.feature.shared.theater.TheaterViewModel
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.echoViewModel
import app.echo.data.model.HentaiTitle
import app.echo.data.model.Section
import app.echo.data.repository.ErrorKind
import app.echo.data.repository.Load
import kotlinx.coroutines.flow.first

/**
 * Figma H.11 Theater (28:6140): like 3.7, with ✕ and "EPISODE 1 · SUB EN". Streams come from hentaibros only, so
 * there's no host choice; the quality menu lists the stream's qualities. The stream is looked up when the theater
 * opens ([app.echo.data.repository.HentaiRepository.stream]). Resumes the episode where H.9 left it, and
 * saves to the Hentai watch history.
 */
@Composable
fun HentaiTheaterRoute(id: String, episode: Int, shell: ShellActions) {
    val res = LocalContext.current.resources
    val vm = echoViewModel(key = "hentai-theater-$id-$episode") { c ->
        var title: HentaiTitle? = null
        TheaterViewModel(
            load = {
                title = (c.hentai.title(id).first { it !is Load.Loading } as? Load.Content)?.value
                title?.let { t ->
                    val ep = t.episodes.firstOrNull { it.number == episode } ?: t.episodes.firstOrNull()
                    val saved = c.library.history(Section.HENTAI).first()
                        .firstOrNull { it.id == id && it.episode == episode && !it.finished }?.positionMs
                    // No video (or none any more) shows H.11's "no video" state; other failures show Try again.
                    val request = when (val stream = c.hentai.stream(id, episode).first { it !is Load.Loading }) {
                        is Load.Content -> stream.value.request
                        is Load.Error -> if (stream.kind in NO_VIDEO) null else throw StreamUnavailable(stream.kind)
                        else -> null
                    }
                    TheaterMedia(
                        overline = (
                            t.subtitles?.let { res.getString(R.string.hentai_theater_overline, episode, it) }
                                ?: res.getString(R.string.hentai_theater_overline_episode, episode)
                            ).uppercase(),
                        // Where each episode is a title of its own (hanime), the episode's name.
                        title = if (ep?.titleId != null) ep.title else t.title,
                        durationMs = ep?.durationMs ?: 0,
                        startMs = saved ?: 0,
                        videoUrl = request?.url,
                        headers = request?.headers.orEmpty(),
                    )
                }
            },
            save = { position, duration, finished ->
                title?.let { c.library.saveEpisodeProgress(it, episode, position, duration, finished) }
            },
            newPlayer = c::newVideoPlayer,
        )
    }
    TheaterRoute(vm, code = "H.11", onBack = shell::back, closeIcon = true)
}

/** The source can't give the stream right now (offline, busy, blocked): the theater offers Try again. */
private class StreamUnavailable(kind: ErrorKind) : Exception("stream unavailable: $kind")

private val NO_VIDEO = setOf(ErrorKind.NO_VIDEO, ErrorKind.NOT_FOUND)
