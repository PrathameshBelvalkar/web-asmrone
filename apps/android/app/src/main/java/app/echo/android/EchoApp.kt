package app.echo.android

import android.app.Application
import android.content.Context
import androidx.lifecycle.ProcessLifecycleOwner
import app.echo.core.text.Collation
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import timber.log.Timber

class EchoApp : Application(), SingletonImageLoader.Factory {
    /** Hand-made DI, like the server's container.ts. */
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
        // Locale order as Node's localeCompare (ICU), for the sources' sorting (app.echo.core.text.Collation).
        val collator = android.icu.text.Collator.getInstance(android.icu.util.ULocale.ENGLISH)
        Collation.use { a, b -> collator.compare(a, b) }
        container = AppContainer(this)
        if (BuildConfig.DEBUG) container.seedFakeData()
        container.startHentaiSync(ProcessLifecycleOwner.get().lifecycle)
    }

    /** Coil loads covers and pages through the shared OkHttp pool, with each image host's headers. */
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.imageHttp })) }
        .build()
}

/** The app's container, from any context. */
val Context.container: AppContainer get() = (applicationContext as EchoApp).container
