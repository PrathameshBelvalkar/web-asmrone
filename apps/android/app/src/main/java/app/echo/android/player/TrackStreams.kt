package app.echo.android.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import app.echo.core.SourceId
import app.echo.core.model.music.StreamRequest
import app.echo.data.model.Track
import app.echo.data.repository.AsmrRepository
import app.echo.data.repository.Load
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap

/**
 * The tracks in the queue, and their streams. An item in the player carries only `echo-track://…` and its track id:
 * the real address (and its headers) is asked from the source when the player first opens the item, on its loading
 * thread. The player opens the next item a little early, so the next stream is ready ahead (PLAN.md §10.3) and the
 * rest of the queue costs no requests.
 */
@OptIn(UnstableApi::class)
class TrackStreams(private val asmr: () -> AsmrRepository) {
    private val tracks = ConcurrentHashMap<String, Track>()
    private val streams = ConcurrentHashMap<String, StreamRequest>()

    /** The item the player queues for [track]; a chapter is clipped to its part of the file. */
    fun mediaItem(track: Track): MediaItem {
        tracks[track.id] = track
        val start = track.startMs ?: 0
        val end = track.endMs?.takeIf { it > start }
        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(Uri.Builder().scheme(SCHEME).authority("track").appendPath(track.id).build())
            .setMimeType(if (isHls(track)) MimeTypes.APPLICATION_M3U8 else null)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(start)
                    .setEndPositionMs(end ?: C.TIME_END_OF_SOURCE)
                    .build(),
            )
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setArtworkUri(track.coverUrl?.let(Uri::parse))
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .build(),
            )
            .build()
    }

    /** The full item for an id that came through the media session (which drops addresses); null for any other id. */
    fun mediaItem(trackId: String): MediaItem? = tracks[trackId]?.let(::mediaItem)

    /** Ask the source again next time: the address it gave stopped working. */
    fun forget(trackId: String) {
        streams.remove(trackId)
    }

    /** Where [trackId] plays from. Blocks (the player's loading thread); a failure is an [IOException], as for any load. */
    fun resolve(trackId: String): StreamRequest {
        streams[trackId]?.let { return it }
        val track = tracks[trackId] ?: throw IOException("Unknown track $trackId")
        val load = try {
            runBlocking { asmr().stream(track).first { it !is Load.Loading } }
        } catch (e: InterruptedException) {
            throw InterruptedIOException("Interrupted while resolving $trackId")
        }
        return when (load) {
            is Load.Content -> load.value.also { streams[trackId] = it }
            is Load.Error -> throw IOException("No stream for $trackId: ${load.kind}")
            else -> throw IOException("No stream for $trackId")
        }
    }

    /** Opens each item with its own stream's headers, also for the segments of an HLS playlist. */
    fun mediaSourceFactory(): MediaSource.Factory = object : MediaSource.Factory {
        // DefaultMediaSourceFactory picks HLS by the item's type and clips chapters.
        override fun createMediaSource(mediaItem: MediaItem): MediaSource =
            DefaultMediaSourceFactory(dataSourceFactory(mediaItem.mediaId)).createMediaSource(mediaItem)

        override fun getSupportedTypes() = intArrayOf(C.CONTENT_TYPE_HLS, C.CONTENT_TYPE_OTHER)
        override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider) = this
        override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy) = this
    }

    private fun dataSourceFactory(trackId: String): DataSource.Factory {
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(false)
        return ResolvingDataSource.Factory(http) { spec: DataSpec ->
            val stream = resolve(trackId)
            val target = if (spec.uri.scheme == SCHEME) spec.withUri(Uri.parse(stream.url)) else spec
            if (stream.headers.isEmpty()) target else target.withAdditionalHeaders(stream.headers)
        }
    }

    private companion object {
        const val SCHEME = "echo-track"

        /** japaneseasmr.com streams are HLS; the other sites' are plain audio files. */
        fun isHls(track: Track) = track.sourceId == SourceId.JASMR.id
    }
}
