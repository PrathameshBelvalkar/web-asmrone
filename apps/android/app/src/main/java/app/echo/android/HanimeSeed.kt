package app.echo.android

import android.content.res.AssetManager
import app.echo.services.hanime.HanimeStore
import java.io.File

/**
 * The Hentai catalogue that ships in the APK (`assets/hanime`, made with `./gradlew :services:hanimeSeed`): hanime's
 * catalogue, the tag pictures and hentaibros' post list, in [HanimeStore]'s files. A fresh install copies them in, so
 * the section lists titles at once; the first sync then replaces them with the site's current copy.
 */
object HanimeSeed {
    private const val ASSETS = "hanime"

    /** Copies the bundled files into [dir] when it has no catalogue yet. Files already there are kept. */
    fun install(assets: AssetManager, dir: File) {
        if (File(dir, HanimeStore.CATALOG).isFile) return
        val names = assets.list(ASSETS).orEmpty().filter { it in HanimeStore.FILES }
        if (names.isEmpty()) return
        dir.mkdirs()
        for (name in names) {
            val target = File(dir, name)
            if (target.exists()) continue
            val tmp = File(dir, "$name.seed")
            assets.open("$ASSETS/$name").use { input -> tmp.outputStream().use { input.copyTo(it) } }
            tmp.renameTo(target)
        }
    }
}
