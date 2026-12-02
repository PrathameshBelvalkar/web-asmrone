package app.echo.services.hanime

import app.echo.core.Clock
import app.echo.core.SourceError
import app.echo.core.model.hanime.HanimeChange
import app.echo.core.model.hanime.HanimeChangeKind
import app.echo.core.model.hanime.HanimeRecord
import app.echo.core.model.hanime.HanimeStatus
import app.echo.core.model.hanime.HanimeSyncResult
import app.echo.core.model.hanime.HanimeTagArt
import app.echo.source.hanime.HanimeClient
import app.echo.source.hanime.HanimeMappers
import app.echo.source.hanime.HanimeParsers
import app.echo.source.hanime.HanimeSchema
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest

private const val DAY_MS = 24 * 60 * 60_000L

/** A download with more bad titles than this share, or fewer titles than this share of the last catalog, is rejected. */
private const val MAX_BAD_SHARE = 0.05
private const val MIN_KEPT_SHARE = 0.5

/**
 * Keeps the catalog in step with hanime (docs/HANIME.md §5; `services/hanime/sync.service.ts`): loads the last copy,
 * downloads the catalog when asked ([sync]; the app asks at start and every 30 minutes while it is open), skips it
 * when nothing changed, records what's new, changed or gone, and tells listeners ([changes]). One sync runs at a time.
 *
 * Not on the phone: a manual refresh, and the daily sitemap check (it only writes a log line).
 */
public class HanimeSync(
    private val client: HanimeClient,
    private val store: HanimeStore,
    private val clock: Clock = Clock.System,
    private val onWarning: (String, Throwable) -> Unit = { _, _ -> },
) {
    @Volatile public var catalog: HanimeCatalog = HanimeCatalog(emptyList())
        private set

    /** The Browse page's description and picture for each tag, by tag name. */
    @Volatile public var tagArt: Map<String, HanimeTagArt> = emptyMap()
        private set

    private var state: HanimeState? = null
    private var hash = ""
    private val gate = Mutex()
    private val loadGate = Mutex()
    private var loaded = false

    @Volatile private var running = false

    private val _changes = MutableSharedFlow<HanimeSyncResult>(extraBufferCapacity = 8)

    /** Each sync that changed something (the Node server's live `catalog` event). */
    public val changes: SharedFlow<HanimeSyncResult> = _changes.asSharedFlow()

    private val _version = MutableStateFlow(0)

    /** Moves on whenever the catalog or the status may have changed: after loading and after each sync. */
    public val version: StateFlow<Int> = _version.asStateFlow()

    /** Loads the saved copy (once). Safe to call many times. */
    public suspend fun load() {
        if (loaded) return
        loadGate.withLock {
            if (loaded) return
            loadSaved()
            loaded = true
            _version.value++
        }
    }

    public suspend fun status(): HanimeStatus {
        load()
        val s = state
        return HanimeStatus(
            titles = catalog.size,
            lastCheckedAt = s?.lastCheckedAt,
            lastChangedAt = s?.lastChangedAt,
            syncing = running,
            paused = client.isPaused,
            error = s?.lastError,
        )
    }

    public suspend fun changesLog(): List<HanimeChange> = store.readChanges()

    /** Downloads the catalog and applies it. Returns what changed, or null when nothing did. */
    public suspend fun sync(): HanimeSyncResult? = gate.withLock {
        load()
        running = true
        var current = state ?: store.readState()
        try {
            val body = download(current).also { current = it.second }.first
            val at = HanimeMappers.isoOfMillis(clock.now())
            current = current.copy(lastCheckedAt = at, lastError = null)
            val newHash = sha256(body)
            if (newHash == hash) {
                // Tag pictures are checked daily even when the catalog is unchanged.
                current = refreshTagArt(current)
                store.writeState(current)
                return@withLock null
            }
            val (result, applied) = apply(body, newHash, at, current)
            current = refreshTagArt(applied)
            store.writeState(current)
            if (result.added + result.updated + result.removed > 0) _changes.tryEmit(result)
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            current = current.copy(lastError = e.message ?: e::class.simpleName)
            runCatching { store.writeState(current) }
            onWarning("hanime: sync failed", e)
            throw e
        } finally {
            state = current
            running = false
            _version.value++
        }
    }

    private suspend fun loadSaved() {
        val file = store.readCatalog()
        val views = store.readViews()
        state = store.readState()
        tagArt = store.readTagArt()
        if (file == null) return
        hash = file.hash
        catalog = withContext(Dispatchers.Default) {
            HanimeCatalog(file.titles, file.blocked.toSet(), baselineOf(views, clock.now()))
        }
    }

    /** The catalog's text. If its address answers 404, looks for the new one on the home page once. */
    private suspend fun download(state: HanimeState): Pair<String, HanimeState> {
        try {
            return (state.catalogUrl?.let { client.catalog(it) } ?: client.catalog()) to state
        } catch (e: SourceError.NotFound) {
            val moved = client.discoverCatalogUrl()
            if (moved == null || moved == state.catalogUrl) throw e
            return client.catalog(moved) to state.copy(catalogUrl = moved)
        }
    }

    private suspend fun apply(body: String, newHash: String, at: String, state: HanimeState): Pair<HanimeSyncResult, HanimeState> {
        val parsed = withContext(Dispatchers.Default) {
            val items = HanimeSchema.catalogItems(body)
            val records = mutableListOf<HanimeRecord>()
            val blocked = mutableListOf<String>()
            var bad = 0
            val seen = HashSet<Int>()
            for (item in items) {
                val raw = HanimeSchema.rawTitle(item)
                if (raw == null) {
                    bad++
                    continue
                }
                if (!seen.add(raw.id)) continue
                if (HanimeMappers.isBlockedTitle(raw)) blocked += raw.slug.lowercase() else records += HanimeMappers.toRecord(raw)
            }
            Parsed(items.size, bad, records, blocked)
        }
        val previous = catalog
        if (parsed.total == 0 || parsed.bad.toDouble() / parsed.total > MAX_BAD_SHARE) {
            throw SourceError.Upstream(502, "hanime’s catalog had ${parsed.bad} of ${parsed.total} titles Echo couldn’t read")
        }
        if (previous.size > 0 && parsed.records.size < previous.size * MIN_KEPT_SHARE) {
            throw SourceError.Upstream(
                502,
                "hanime’s catalog had only ${parsed.records.size} titles (Echo has ${previous.size}); keeping the copy",
            )
        }

        val changes = diff(previous, parsed.records, at)
        val views = store.readViews()
        val day = at.take(10)
        val days = views.days + (day to parsed.records.associate { it.id.toString() to it.views })
        val nextViews = HanimeViewsFile(days)

        catalog = withContext(Dispatchers.Default) {
            HanimeCatalog(parsed.records, parsed.blocked.toSet(), baselineOf(nextViews, clock.now()))
        }
        hash = newHash
        store.writeCatalog(HanimeCatalogFile(at, newHash, parsed.records, parsed.blocked))
        store.writeViews(nextViews)
        var next = state
        if (changes.isNotEmpty()) {
            // The first download isn't news: every title would be "added".
            if (previous.size > 0) store.writeChanges(changes + store.readChanges())
            next = next.copy(lastChangedAt = at)
        }
        fun count(kind: HanimeChangeKind) = if (previous.size == 0) 0 else changes.count { it.kind == kind }
        return HanimeSyncResult(count(HanimeChangeKind.ADDED), count(HanimeChangeKind.UPDATED), count(HanimeChangeKind.REMOVED), at) to next
    }

    private class Parsed(val total: Int, val bad: Int, val records: List<HanimeRecord>, val blocked: List<String>)

    /** Once a day: reads the tags' descriptions and pictures from the Browse page. A failure keeps the last ones. */
    private suspend fun refreshTagArt(state: HanimeState): HanimeState {
        val last = state.lastTagArtAt?.let(::parseIso) ?: 0
        if (clock.now() - last < DAY_MS && tagArt.isNotEmpty()) return state
        val next = state.copy(lastTagArtAt = HanimeMappers.isoOfMillis(clock.now()))
        try {
            val art = HanimeParsers.parseBrowseTags(client.browsePage())
            if (art.isEmpty()) return next
            tagArt = art
            store.writeTagArt(art)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onWarning("hanime: reading the tag pictures failed", e)
        }
        return next
    }

    public companion object {
        /** Fields whose change counts as an update. Counts change on every download and don't. */
        private val TRACKED: List<Pair<String, (HanimeRecord) -> Any?>> = listOf(
            "name" to { it.name },
            "slug" to { it.slug },
            "description" to { it.description },
            "tags" to { it.tags },
            "studio" to { it.studio },
            "poster" to { it.poster },
            "cover" to { it.cover },
            "releasedAt" to { it.releasedAt },
        )

        /** Added, updated and removed titles, matched by id. View and like counts don't count as changes. */
        public fun diff(previous: HanimeCatalog, next: List<HanimeRecord>, at: String): List<HanimeChange> {
            val out = mutableListOf<HanimeChange>()
            val nextIds = HashSet<Int>()
            val before = LinkedHashMap<Int, HanimeRecord>().apply { previous.entries.forEach { put(it.record.id, it.record) } }
            for (r in next) {
                nextIds += r.id
                val old = before[r.id]
                if (old == null) {
                    out += HanimeChange(at, HanimeChangeKind.ADDED, r.id, r.slug, r.name, r.poster)
                    continue
                }
                val fields = TRACKED.filter { (_, get) -> get(old) != get(r) }.map { it.first }
                if (fields.isNotEmpty()) out += HanimeChange(at, HanimeChangeKind.UPDATED, r.id, r.slug, r.name, r.poster, fields)
            }
            for (old in before.values) {
                if (old.id !in nextIds) out += HanimeChange(at, HanimeChangeKind.REMOVED, old.id, old.slug, old.name, old.poster)
            }
            return out
        }

        /** The views from about a week ago (the oldest day kept if there's less), or null with under a day. */
        public fun baselineOf(views: HanimeViewsFile, now: Long): ViewsBaseline? {
            val week = HanimeMappers.isoOfMillis(now - 7 * DAY_MS).take(10)
            val days = views.days.keys.sorted()
            val pick = days.firstOrNull { it >= week } ?: days.lastOrNull() ?: return null
            val at = parseIso("${pick}T00:00:00Z")
            if (now - at < DAY_MS) return null
            val map = views.days[pick].orEmpty()
            return ViewsBaseline(at, map.entries.associate { (id, v) -> id.toInt() to v })
        }

        private fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
