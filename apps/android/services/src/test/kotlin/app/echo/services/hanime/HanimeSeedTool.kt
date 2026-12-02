package app.echo.services.hanime

import app.echo.core.http.EchoHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files

/**
 * Makes the Hentai catalogue the app ships with (`app/src/main/assets/hanime`): one sync against the live sites with
 * the app's own code, then the store's files are copied. Run by hand: `./gradlew :services:hanimeSeed`.
 * It asks hanime for its catalogue and Browse page once, and hentaibros for its five sitemaps, one a second.
 */
fun main(args: Array<String>) {
    val out = File(args.single())
    val work = Files.createTempDirectory("hanime-seed").toFile()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    try {
        runBlocking {
            val hanime = Hanime.create(EchoHttp.shared(), work, scope = scope, onWarning = { m, e -> System.err.println("$m: $e") })
            hanime.sync.sync()
            hanime.available.warm()
            val status = hanime.service.status()
            check(status.titles > 0) { "No titles: $status" }
            println("hanime: ${hanime.sync.catalog.size} titles, ${status.titles} with a hentaibros video")
        }
        out.mkdirs()
        for (name in listOf(HanimeStore.CATALOG, HanimeStore.VIEWS, HanimeStore.TAGS, HanimeStore.POSTS, HanimeStore.STATE)) {
            val file = File(work, name)
            check(file.isFile) { "Missing $name" }
            file.copyTo(File(out, name), overwrite = true)
            println("  $name  ${file.length() / 1024} KB")
        }
    } finally {
        scope.cancel()
        work.deleteRecursively()
    }
}
