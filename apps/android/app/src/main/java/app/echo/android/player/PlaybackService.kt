package app.echo.android.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import app.echo.android.MainActivity
import app.echo.android.container
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import timber.log.Timber

/**
 * Plays the ASMR queue in the background, with the system's media notification and lock-screen controls (Media3 builds
 * both from the session). It holds the one audio player; the app drives it through [Media3PlayerController].
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val streams = container.trackStreams
        // S.9 skip length: the lock screen's and headphones' skip. Read when the service starts.
        val skipMs = runBlocking { container.settings.settings.first().playback.skipSeconds * 1000L }
        val player = ExoPlayer.Builder(this, streams.mediaSourceFactory())
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            // Streams need the CPU and the network with the screen off.
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(skipMs)
            .setSeekForwardIncrementMs(skipMs)
            .build()
        // Some works are video files (jasmr.net): only their sound is played, so no video decoder is needed.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Timber.w(error, "Playback failed")
                // The address may have expired: the next try asks the source for a new one.
                player.currentMediaItem?.let { streams.forget(it.mediaId) }
            }
        })
        session = MediaSession.Builder(this, player)
            .setCallback(Callback(player, streams))
            .setBitmapLoader(CoilBitmapLoader(this))
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Swiped away: keep playing if it is playing, otherwise go. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private inner class Callback(private val player: ExoPlayer, private val streams: TrackStreams) : MediaSession.Callback {
        /** The app itself and the system (lock screen, notification, Bluetooth) only. */
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val own = controller.packageName == packageName
            if (!own && !controller.isTrusted) return MediaSession.ConnectionResult.reject()
            val builder = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            if (own) {
                builder.setAvailableSessionCommands(
                    MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(PAUSE_AT_END).build(),
                )
            }
            return builder.build()
        }

        /** Items lose their address on the way through the session: put it back, for tracks this app queued only. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.mapNotNull { streams.mediaItem(it.mediaId) }.toMutableList())

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction != PAUSE_AT_END.customAction) return super.onCustomCommand(session, controller, customCommand, args)
            player.pauseAtEndOfMediaItems = args.getBoolean(KEY_ON)
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    companion object {
        /** 1.11 "End of track": the player stops at the end of the item (it isn't part of the Player interface). */
        val PAUSE_AT_END = SessionCommand("app.echo.PAUSE_AT_END", Bundle.EMPTY)
        const val KEY_ON = "on"
    }
}
