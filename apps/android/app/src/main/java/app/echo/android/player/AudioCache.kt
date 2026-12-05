package app.echo.android.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Audio on its way to the player: through the shared OkHttp pool (one connection for a file's parts instead of one
 * each) and a disk cache, so what was played or prepared doesn't download again. The oldest goes first.
 */
@OptIn(UnstableApi::class)
class AudioCache(context: Context, http: OkHttpClient) {
    val dir = File(context.cacheDir, "audio")
    private val cache by lazy { SimpleCache(dir, LeastRecentlyUsedCacheEvictor(MAX_BYTES), StandaloneDatabaseProvider(context)) }
    private val client = http.newBuilder()
        .cache(null)
        .followSslRedirects(false)
        .connectTimeout(CONNECT_S, TimeUnit.SECONDS)
        .readTimeout(READ_S, TimeUnit.SECONDS)
        .build()

    val factory: DataSource.Factory = DataSource.Factory {
        CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(OkHttpDataSource.Factory { request -> client.newCall(request) })
            // A broken cache must not stop the sound.
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()
    }

    /** S.6 Clear / S.7: through the cache, which has its folder open. */
    fun clear() = cache.keys.toList().forEach(cache::removeResource)

    private companion object {
        const val MAX_BYTES = 300L * 1024 * 1024
        const val CONNECT_S = 15L
        const val READ_S = 20L
    }
}
