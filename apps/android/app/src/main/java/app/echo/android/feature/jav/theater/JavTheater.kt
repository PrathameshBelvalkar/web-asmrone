package app.echo.android.feature.jav.theater

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import app.echo.android.R
import app.echo.android.feature.shared.theater.TheaterMedia
import app.echo.android.feature.shared.theater.TheaterRoute
import app.echo.android.feature.shared.theater.TheaterViewModel
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.echoViewModel
import app.echo.data.model.Movie
import app.echo.data.model.Section
import app.echo.data.repository.ErrorKind
import app.echo.data.repository.Load
import kotlinx.coroutines.flow.first

/**
 * Figma 3.7 Theater (28:4026): plays the movie's full stream (jav.guru's STREAM SB master playlist, loaded by the
 * player directly) from where 3.12 left off (or the start), and saves the position to the JAV watch history. The
 * stream is looked up when the theater opens ([app.echo.data.repository.JavRepository.stream]). With [trailer], it
 * plays the studio's trailer instead, and saves nothing.
 */
@Composable
fun JavTheaterRoute(id: String, fromStart: Boolean, trailer: Boolean, shell: ShellActions) {
    val res = LocalContext.current.resources
    val vm = echoViewModel(key = "theater-$id-$fromStart-$trailer") { c ->
        var movie: Movie? = null
        TheaterViewModel(
            load = {
                movie = (c.jav.movie(id).first { it !is Load.Loading } as? Load.Content)?.value
                movie?.let { m ->
                    val overline = m.code.ifBlank { m.studio }
                    val durationMs = (m.durationMin ?: 0) * 60_000L
                    if (trailer) {
                        TheaterMedia(res.getString(R.string.jav_trailer_overline, overline).uppercase(), m.title, 0, videoUrl = m.trailerUrl)
                    } else {
                        val saved = c.library.history(Section.JAV).first().firstOrNull { it.id == id && !it.finished }?.positionMs
                        // No video shows 3.7's "no video" state; other failures (offline, busy) show Try again.
                        val url = when (val stream = c.jav.stream(id).first { it !is Load.Loading }) {
                            is Load.Content -> stream.value.request.url
                            is Load.Error -> if (stream.kind in NO_VIDEO) null else throw StreamUnavailable(stream.kind)
                            else -> null
                        }
                        TheaterMedia(overline, m.title, durationMs, if (fromStart) 0 else saved ?: 0, videoUrl = url)
                    }
                }
            },
            save = { position, duration, finished -> if (!trailer) movie?.let { c.library.saveWatchProgress(it, position, duration, finished) } },
            newPlayer = c::newVideoPlayer,
        )
    }
    TheaterRoute(vm, code = "3.7", onBack = shell::back)
}

/** The source can't give the stream right now (offline, busy, blocked): the theater offers Try again. */
private class StreamUnavailable(kind: ErrorKind) : Exception("stream unavailable: $kind")

private val NO_VIDEO = setOf(ErrorKind.NO_VIDEO, ErrorKind.NOT_FOUND)
