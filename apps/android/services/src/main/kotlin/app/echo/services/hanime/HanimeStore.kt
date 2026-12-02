package app.echo.services.hanime

import app.echo.core.model.EchoJson
import app.echo.core.model.hanime.HanimeChange
import app.echo.core.model.hanime.HanimeRecord
import app.echo.core.model.hanime.HanimeTagArt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
public data class HanimeCatalogFile(
    val fetchedAt: String,
    val hash: String,
    val titles: List<HanimeRecord>,
    val blocked: List<String> = emptyList(),
)

/** Views by title id, one map per day (`YYYY-MM-DD`). */
@Serializable
public data class HanimeViewsFile(val days: Map<String, Map<String, Long>> = emptyMap())

@Serializable
public data class HanimeState(
    val lastCheckedAt: String? = null,
    val lastChangedAt: String? = null,
    val lastError: String? = null,
    val lastSitemapAt: String? = null,
    val lastTagArtAt: String? = null,
    /** Set when the catalog moved and the new address was found on the home page. */
    val catalogUrl: String? = null,
)

/** hentaibros.net's post slugs, as its sitemaps last listed them (docs/HANIME.md §12.5). */
@Serializable
public data class HanimePostsFile(val fetchedAt: String, val slugs: List<String>)

/**
 * The Hanime files in one folder (docs/HANIME.md §4.1; `repositories/hanime.repository.ts`): the same files, in the
 * same format, as the Node server's `~/.echo-web/hanime/`. A missing or unreadable file reads as empty. Writes are
 * atomic (a temporary file, then a rename) and one at a time.
 */
public class HanimeStore(
    public val dir: File,
    /** Runs once, off the main thread, before the first read: the app copies its bundled catalog into [dir] here. */
    private val seed: (File) -> Unit = {},
) {
    private val gate = Mutex()
    private val seedGate = Mutex()
    @Volatile private var seeded = false

    private suspend fun seedOnce() {
        if (seeded) return
        seedGate.withLock {
            if (seeded) return
            withContext(Dispatchers.IO) { runCatching { seed(dir) } }
            seeded = true
        }
    }

    public suspend fun readCatalog(): HanimeCatalogFile? = read(CATALOG, HanimeCatalogFile.serializer())

    public suspend fun readChanges(): List<HanimeChange> = read(CHANGES, ListSerializer(HanimeChange.serializer())).orEmpty()

    public suspend fun readViews(): HanimeViewsFile = read(VIEWS, HanimeViewsFile.serializer()) ?: HanimeViewsFile()

    public suspend fun readState(): HanimeState = read(STATE, HanimeState.serializer()) ?: HanimeState()

    public suspend fun readTagArt(): Map<String, HanimeTagArt> = read(TAGS, TAG_ART).orEmpty()

    public suspend fun readPosts(): HanimePostsFile? = read(POSTS, HanimePostsFile.serializer())

    public suspend fun writeCatalog(file: HanimeCatalogFile): Unit = write(CATALOG, HanimeCatalogFile.serializer(), file)

    /** Keeps the newest [MAX_CHANGES], newest first. */
    public suspend fun writeChanges(changes: List<HanimeChange>): Unit =
        write(CHANGES, ListSerializer(HanimeChange.serializer()), changes.take(MAX_CHANGES))

    /** Keeps the newest [VIEW_DAYS] days. */
    public suspend fun writeViews(views: HanimeViewsFile) {
        val days = views.days.keys.sorted().takeLast(VIEW_DAYS)
        write(VIEWS, HanimeViewsFile.serializer(), HanimeViewsFile(days.associateWith { views.days.getValue(it) }))
    }

    public suspend fun writeTagArt(art: Map<String, HanimeTagArt>): Unit = write(TAGS, TAG_ART, art)

    public suspend fun writePosts(file: HanimePostsFile): Unit = write(POSTS, HanimePostsFile.serializer(), file)

    public suspend fun writeState(state: HanimeState): Unit = write(STATE, HanimeState.serializer(), state)

    private suspend fun <T> read(name: String, serializer: KSerializer<T>): T? = withContext(Dispatchers.IO) {
        seedOnce()
        try {
            File(dir, name).takeIf { it.isFile }?.let { EchoJson.decodeFromString(serializer, it.readText()) }
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun <T> write(name: String, serializer: KSerializer<T>, value: T) {
        val text = EchoJson.encodeToString(serializer, value)
        gate.withLock {
            withContext(Dispatchers.IO) {
                dir.mkdirs()
                val tmp = File(dir, "$name.tmp")
                tmp.writeText(text)
                Files.move(tmp.toPath(), File(dir, name).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
        }
    }

    public companion object {
        public const val CATALOG: String = "catalog.json"
        public const val CHANGES: String = "changes.json"
        public const val VIEWS: String = "views.json"
        public const val STATE: String = "state.json"
        public const val TAGS: String = "tags.json"
        public const val POSTS: String = "hentaibros-posts.json"

        /** Every file the store keeps. */
        public val FILES: List<String> = listOf(CATALOG, CHANGES, VIEWS, STATE, TAGS, POSTS)

        public const val MAX_CHANGES: Int = 500
        public const val VIEW_DAYS: Int = 14

        private val TAG_ART = MapSerializer(String.serializer(), HanimeTagArt.serializer())
    }
}
