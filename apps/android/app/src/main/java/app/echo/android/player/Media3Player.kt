package app.echo.android.player

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.echo.android.AppContainer
import app.echo.data.model.PlaybackSettings
import app.echo.data.model.Track
import app.echo.data.repository.SavedQueue
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ExecutionException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The real player: a [Media3PlayerController] connected to [PlaybackService] on the first play. */
fun media3Player(context: Context, container: AppContainer): Media3PlayerController {
    var controller: MediaController? = null
    lateinit var player: Media3PlayerController
    player = Media3PlayerController(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        connect = {
            val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            val listener = object : MediaController.Listener {
                override fun onDisconnected(c: MediaController) {
                    controller = null
                    player.disconnected()
                }
            }
            MediaController.Builder(context, token).setListener(listener).buildAsync().await().also { controller = it }
        },
        item = container.trackStreams::mediaItem,
        store = object : ListenStore {
            override suspend fun settings(): PlaybackSettings = container.settings.settings.first().playback
            override suspend fun position(track: Track) = container.library.listenPosition(track)
            override suspend fun save(track: Track, workTitle: String?, positionMs: Long, durationMs: Long, finished: Boolean) =
                container.library.saveListenProgress(track, workTitle, positionMs, durationMs, finished)
            override suspend fun loadQueue() = container.queueStore.load()
            override suspend fun saveQueue(queue: SavedQueue?) = if (queue == null) container.queueStore.clear() else container.queueStore.save(queue)
            override suspend fun savePlace(index: Int, positionMs: Long) = container.queueStore.savePlace(index, positionMs)
        },
        setPauseAtEnd = { on ->
            controller?.sendCustomCommand(PlaybackService.PAUSE_AT_END, Bundle().apply { putBoolean(PlaybackService.KEY_ON, on) })
        },
    )
    player.restore()
    return player
}

private suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel(false) }
    addListener(
        {
            try {
                cont.resume(get())
            } catch (e: ExecutionException) {
                cont.resumeWithException(e.cause ?: e)
            } catch (e: Exception) {
                cont.resumeWithException(e)
            }
        },
        { it.run() },
    )
}
