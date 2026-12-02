package app.echo.services.hanime

import app.echo.core.Clock
import app.echo.core.Limits
import app.echo.core.SourceError
import app.echo.core.cache.LruCache
import app.echo.core.model.hanime.HanimeCard
import app.echo.core.model.hanime.HanimeChange
import app.echo.core.model.hanime.HanimeDetails
import app.echo.core.model.hanime.HanimeList
import app.echo.core.model.hanime.HanimeQuery
import app.echo.core.model.hanime.HanimeRef
import app.echo.core.model.hanime.HanimeSeason
import app.echo.core.model.hanime.HanimeSeasonName
import app.echo.core.model.hanime.HanimeSeasons
import app.echo.core.model.hanime.HanimeSeries
import app.echo.core.model.hanime.HanimeShelf
import app.echo.core.model.hanime.HanimeSort
import app.echo.core.model.hanime.HanimeStatus
import app.echo.core.model.hanime.HanimeSuggestion
import app.echo.core.model.hanime.HanimeTagGroup
import app.echo.core.model.hanime.HanimeTagRef
import app.echo.core.model.hanime.HanimeTitle
import app.echo.core.rules.ContentRules
import app.echo.core.text.Collation
import app.echo.core.text.compareNatural
import app.echo.source.hanime.HanimeClient
import app.echo.source.hanime.HanimeConstants
import app.echo.source.hanime.HanimeMappers
import app.echo.source.hanime.HanimeParsers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneOffset
import kotlin.random.Random

/**
 * Hanime (`services/hanime.service.ts`): every list, filter, sort and search, answered from the catalog in memory.
 * Only titles with a video on hentaibros.net are listed ([HanimeAvailability]). A title's Preview, length and other
 * names come from its page on the site, read when the title is opened.
 */
public class HanimeService(
    private val sync: HanimeSync,
    private val client: HanimeClient,
    private val available: HanimeAvailability,
    scope: CoroutineScope,
    private val clock: Clock = Clock.System,
    private val detailsTtlMs: Long = Limits.HANIME_DETAILS_TTL_MS,
) {
    private class Timed<T>(val at: Long, val value: T)

    private val details = LruCache<String, Timed<HanimeDetails>>(DETAILS_CACHE)
    private val pending = InFlight<String, HanimeDetails>(scope)

    /** The listed catalog. Before the first download there is nothing to list: BUSY, with the last error if any. */
    public suspend fun catalog(): HanimeCatalog {
        sync.load()
        if (sync.catalog.size == 0) throw SourceError.Busy(sync.status().error ?: EMPTY)
        return available.catalog()
    }

    /** A listed title. One the catalog has but without a video is [SourceError.NoVideo]. */
    private suspend fun entry(slug: String): Pair<HanimeCatalog, HanimeEntry> {
        val c = catalog()
        if (c.isBlocked(slug)) throw SourceError.Blocked(UNAVAILABLE)
        c[slug]?.let { return c to it }
        if (sync.catalog[slug] != null) throw SourceError.NoVideo(NO_VIDEO)
        throw SourceError.NotFound()
    }

    /** The sync's status, counting the titles that are listed. */
    public suspend fun status(): HanimeStatus {
        val status = sync.status()
        return if (status.titles == 0) status else status.copy(titles = catalog().size)
    }

    public suspend fun home(): List<HanimeShelf> = cpu {
        val c = catalog()
        val now = clock.now()
        fun shelf(key: String, title: String, browse: Map<String, String>, entries: List<HanimeEntry>) =
            HanimeShelf(key, title, browse, entries.take(SHELF_SIZE).map { c.card(it, now) })
        fun sorted(sort: HanimeSort, from: List<HanimeEntry> = c.entries) = sortEntries(c, from, sort, HanimeQuery.Order.DESC, now)
        val popularTags = c.tagList().filter { it.name !in HanimeConstants.FORMAT_TAGS }.sortedByDescending { it.count ?: 0 }.take(POPULAR_TAGS)
        listOf(
            shelf("new", "New uploads", mapOf("sort" to "uploaded"), sorted(HanimeSort.UPLOADED)),
            shelf("trending", "Trending", mapOf("sort" to "trending"), sorted(HanimeSort.TRENDING)),
            shelf("views", "Most viewed", mapOf("sort" to "views"), sorted(HanimeSort.VIEWS)),
            shelf("rating", "Top rated", mapOf("sort" to "rating"), sorted(HanimeSort.RATING)),
        ) + popularTags.map { t ->
            shelf(
                "tag:${t.slug}", capitalise(t.name), mapOf("tags" to t.slug, "sort" to "trending"),
                sorted(HanimeSort.TRENDING, c.entries.filter { t.slug in it.tagSlugs }),
            )
        }
    }

    public suspend fun list(query: HanimeQuery): HanimeList<HanimeCard> = cpu {
        val c = catalog()
        val now = clock.now()
        for (slug in query.tags + query.exclude) {
            if (ContentRules.BLOCKED_WORD.containsMatchIn(slug)) throw SourceError.Blocked(UNAVAILABLE)
            if (c.tag(slug) == null) throw SourceError.BadRequest("There is no tag \"$slug\"")
        }
        for (slug in query.studios) {
            if (c.studio(slug) == null) throw SourceError.BadRequest("There is no studio \"$slug\"")
        }
        val q = query.q?.trim().orEmpty()
        if (q.isNotEmpty() && ContentRules.BLOCKED_WORD.containsMatchIn(q)) return@cpu page(emptyList(), query.page, query.size)

        var entries: List<HanimeEntry>
        var searched = false
        if (q.isNotEmpty()) {
            entries = c.search(q).map { it.entry }
            searched = true
        } else {
            entries = c.entries
        }
        entries = entries.filter { matches(it, query) }
        val sort = if (query.sort == HanimeSort.RELEVANCE && !searched) HanimeSort.UPLOADED else query.sort
        if (sort != HanimeSort.RELEVANCE) {
            entries = sortEntries(c, entries, sort, query.order, now)
        } else if (query.order == HanimeQuery.Order.ASC) {
            entries = entries.reversed()
        }
        page(entries.map { c.card(it, now) }, query.page, query.size)
    }

    public suspend fun title(slug: String): HanimeTitle = cpu {
        val (c, entry) = entry(slug)
        val now = clock.now()
        val r = entry.record
        val card = c.card(entry, now)
        val series = c.seriesOf(entry.seriesKey)
        val votes = r.likes + r.dislikes
        HanimeTitle(
            id = card.id, slug = card.slug, name = card.name, poster = card.poster, cover = card.cover, studio = card.studio,
            releasedAt = card.releasedAt, uploadedAt = card.uploadedAt, views = card.views, likes = card.likes,
            censorship = card.censorship, episode = card.episode, isNew = card.isNew,
            altTitles = r.altTitles,
            description = r.description,
            tags = r.tags.map { HanimeRef(HanimeConstants.slugify(it), it) },
            dislikes = r.dislikes,
            downloads = r.downloads,
            rating = if (votes == 0L) null else r.likes.toDouble() / votes,
            series = if (series.size > 1) HanimeSeries(entry.seriesKey, entry.seriesName) else null,
            episodes = if (series.size > 1) series.map { c.card(it, now) } else emptyList(),
            similar = c.similar(entry, SIMILAR).map { c.card(it, now) },
            siteUrl = HanimeConstants.titleUrl(r.slug),
        )
    }

    /** The tags in their groups, most used first, with the site's description and picture for each. */
    public suspend fun tags(): List<HanimeTagGroup> = cpu {
        val c = catalog()
        val art = sync.tagArt
        val refs = LinkedHashMap<String, HanimeTagRef>()
        for (t in c.tagList()) {
            val a = art[t.name]
            refs[t.name] = HanimeTagRef(t.slug, t.name, t.count, a?.description, a?.image)
        }
        val used = HashSet<String>()
        val groups = HanimeConstants.TAG_GROUPS.map { g ->
            HanimeTagGroup(g.group, byCount(g.tags.mapNotNull { name -> refs[name]?.also { used += name } }))
        }.toMutableList()
        val other = refs.values.filter { it.name !in used }
        if (other.isNotEmpty()) groups += HanimeTagGroup(HanimeConstants.OTHER_TAG_GROUP, byCount(other))
        groups.filter { it.tags.isNotEmpty() }
    }

    /**
     * What only the title's page has: the Preview storyboard, the length, the badges and the other names. Kept for
     * [detailsTtlMs]; requests for the same title at once share one page read.
     */
    public suspend fun titleDetails(slug: String): HanimeDetails {
        val (_, entry) = entry(slug)
        details[entry.slug]?.takeIf { clock.now() - it.at < detailsTtlMs }?.let { return it.value }
        return pending.get(entry.slug) {
            val value = HanimeParsers.parseTitlePage(client.titlePage(entry.slug))
            details[entry.slug] = Timed(clock.now(), value)
            value
        }
    }

    /** One year's releases by season (Winter is January to March), and every year there are titles for. */
    public suspend fun seasons(year: Int?): HanimeSeasons = cpu {
        val c = catalog()
        val now = clock.now()
        val years = c.entries.map { utcYear(it.releasedMs) }.distinct().sortedDescending()
        val pick = if (year != null && year in years) year else years.firstOrNull() ?: utcYear(now)
        val inYear = c.entries.filter { utcYear(it.releasedMs) == pick }
        val seasons = SEASONS.map { (season, months) ->
            HanimeSeason(
                season,
                inYear.filter { utcMonth(it.releasedMs) in months }
                    .sortedWith(compareByDescending<HanimeEntry> { it.releasedMs }.thenByDescending { it.record.views })
                    .map { c.card(it, now) },
            )
        }.filter { it.items.isNotEmpty() }
        HanimeSeasons(years, pick, seasons)
    }

    /** Any one title. */
    public suspend fun random(): HanimeCard {
        val c = catalog()
        if (c.size == 0) throw SourceError.NotFound()
        return c.card(c.entries[Random.nextInt(c.size)], clock.now())
    }

    public suspend fun studios(byName: Boolean): List<HanimeRef> {
        val list = catalog().studioList()
        return if (byName) list.sortedWith { a, b -> Collation.compare(a.name, b.name) } else byCount(list)
    }

    /** Up to [limit] titles, then up to 2 series, 3 tags and 2 studios that match what's been typed. */
    public suspend fun suggest(q: String, limit: Int): List<HanimeSuggestion> = cpu {
        val c = catalog()
        val text = q.trim()
        if (text.isEmpty() || ContentRules.BLOCKED_WORD.containsMatchIn(text)) return@cpu emptyList()
        val now = clock.now()
        val hits = c.search(text)
        val out = mutableListOf<HanimeSuggestion>()
        hits.take(limit).forEach { out += HanimeSuggestion.Title(c.card(it.entry, now)) }
        val seen = HashSet<String>()
        for (h in hits) {
            if (seen.size >= 2) break
            val series = c.seriesOf(h.entry.seriesKey)
            if (series.size < 2 || h.entry.seriesKey in seen) continue
            seen += h.entry.seriesKey
            out += HanimeSuggestion.Series(h.entry.seriesKey, h.entry.seriesName, series.size, series.firstOrNull()?.record?.cover.orEmpty())
        }
        val needle = text.lowercase()
        fun named(refs: List<HanimeRef>) = byCount(refs.filter { needle in it.name.lowercase() })
        named(c.tagList()).take(3).forEach { out += HanimeSuggestion.Tag(it) }
        named(c.studioList()).take(2).forEach { out += HanimeSuggestion.Studio(it) }
        out
    }

    /** The newest changes, newest first, optionally only those after [since]. */
    public suspend fun changes(since: String?, limit: Int): List<HanimeChange> {
        val after = since?.let(::parseIso)
        return sync.changesLog().filter { after == null || parseIso(it.at) > after }.take(limit)
    }

    private fun matches(e: HanimeEntry, q: HanimeQuery): Boolean {
        if (q.tags.isNotEmpty()) {
            val ok = if (q.tagMode == HanimeQuery.TagMode.AND) q.tags.all { it in e.tagSlugs } else q.tags.any { it in e.tagSlugs }
            if (!ok) return false
        }
        if (q.exclude.any { it in e.tagSlugs }) return false
        if (q.studios.isNotEmpty() && e.record.studio.slug !in q.studios) return false
        if (q.censorship != null && HanimeMappers.censorshipOf(e.record.tags) != q.censorship) return false
        val years = q.years
        if (years != null && utcYear(e.releasedMs) !in years) return false
        if (q.series != null && e.seriesKey != q.series) return false
        return true
    }

    public companion object {
        public const val SHELF_SIZE: Int = 12
        private const val SIMILAR = 12
        private const val POPULAR_TAGS = 4
        private const val DETAILS_CACHE = 500

        /** Titles with fewer votes than this rank below the rest by rating. */
        private const val MIN_VOTES = 100
        private const val UNAVAILABLE = "This title isn’t available in Echo."
        private const val EMPTY = "Echo is still getting hanime’s catalog. Try again in a moment."
        public const val NO_VIDEO: String = "hentaibros.net has no video for this title."

        /** Seasons by release month (Jan–Mar is Winter, months from 0), newest first. */
        private val SEASONS: List<Pair<HanimeSeasonName, Set<Int>>> = listOf(
            HanimeSeasonName.Fall to setOf(9, 10, 11),
            HanimeSeasonName.Summer to setOf(6, 7, 8),
            HanimeSeasonName.Spring to setOf(3, 4, 5),
            HanimeSeasonName.Winter to setOf(0, 1, 2),
        )

        /** The season a release date falls in: "Fall 2025". */
        public fun seasonOf(releasedMs: Long): String {
            val month = utcMonth(releasedMs)
            val name = SEASONS.first { month in it.second }.first
            return "$name ${utcYear(releasedMs)}"
        }

        public fun utcYear(ms: Long): Int = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).year
        internal fun utcMonth(ms: Long): Int = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).monthValue - 1

        /** Likes ÷ votes, with titles under [MIN_VOTES] votes below every title that has enough. */
        public fun ratingRank(likes: Long, dislikes: Long): Double {
            val votes = likes + dislikes
            if (votes == 0L) return -2.0
            val share = likes.toDouble() / votes
            return if (votes < MIN_VOTES) share - 1 else share
        }

        internal fun sortEntries(c: HanimeCatalog, entries: List<HanimeEntry>, sort: HanimeSort, order: HanimeQuery.Order, now: Long): List<HanimeEntry> {
            if (sort == HanimeSort.NAME) {
                val sorted = entries.sortedWith { a, b -> compareNatural(a.record.name, b.record.name) }
                return if (order == HanimeQuery.Order.DESC) sorted.reversed() else sorted
            }
            val key: (HanimeEntry) -> Double = when (sort) {
                HanimeSort.RELEASED -> { e -> e.releasedMs.toDouble() }
                HanimeSort.VIEWS -> { e -> e.record.views.toDouble() }
                HanimeSort.LIKES -> { e -> e.record.likes.toDouble() }
                HanimeSort.RATING -> { e -> ratingRank(e.record.likes, e.record.dislikes) }
                HanimeSort.DOWNLOADS -> { e -> e.record.downloads.toDouble() }
                HanimeSort.TRENDING -> { e -> c.trendingScore(e, now) }
                else -> { e -> e.uploadedMs.toDouble() }
            }
            val keys = entries.associateWith(key)
            val sign = if (order == HanimeQuery.Order.ASC) 1 else -1
            return entries.sortedWith { a, b ->
                val d = sign * keys.getValue(a).compareTo(keys.getValue(b))
                if (d != 0) d else b.record.views.compareTo(a.record.views)
            }
        }

        private fun page(items: List<HanimeCard>, pageNo: Int, size: Int): HanimeList<HanimeCard> {
            val lastPage = maxOf(1, (items.size + size - 1) / size)
            val from = ((pageNo - 1) * size).coerceIn(0, items.size)
            return HanimeList(items.subList(from, minOf(items.size, pageNo * size).coerceAtLeast(from)), pageNo, lastPage, items.size, pageNo < lastPage)
        }

        private fun <T : app.echo.core.model.hanime.HanimeRefInfo> byCount(refs: List<T>): List<T> =
            refs.sortedWith { a, b ->
                val d = (b.count ?: 0).compareTo(a.count ?: 0)
                if (d != 0) d else Collation.compare(a.name, b.name)
            }

        private val WORD_START = Regex("(?<![A-Za-z0-9_])[A-Za-z0-9_]")

        private fun capitalise(s: String): String = s.replace(WORD_START) { it.value.uppercase() }

        /** Catalog work is CPU work: off the caller's thread. */
        private suspend fun <T> cpu(block: suspend () -> T): T = withContext(Dispatchers.Default) { block() }
    }
}
