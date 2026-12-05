package app.echo.services.hanime

import app.echo.core.model.hanime.HanimeCard
import app.echo.core.model.hanime.HanimeRecord
import app.echo.core.model.hanime.HanimeRef
import app.echo.source.hanime.HanimeConstants
import app.echo.source.hanime.HanimeMappers
import java.time.Instant

private const val DAY_MS = 24 * 60 * 60_000L
private const val NEW_FOR_MS = 7 * DAY_MS

/** `Date.parse(iso)`. */
internal fun parseIso(iso: String): Long = Instant.parse(iso).toEpochMilli()

/** One title with everything worked out once, when the catalog is built. */
public class HanimeEntry internal constructor(
    public val record: HanimeRecord,
    public val seriesKey: String,
    public val seriesName: String,
    public val episode: Int?,
    public val tagSlugs: Set<String>,
    public val releasedMs: Long,
    public val uploadedMs: Long,
    override val name: HanimeSearch.Field,
    override val other: HanimeSearch.Field,
    override val tags: HanimeSearch.Field,
    override val nameNorm: String,
    override val slug: String,
    override val views: Long,
) : HanimeSearch.Searchable

/** Views by title id on a day, for Trending. */
public class ViewsBaseline(public val at: Long, public val views: Map<Int, Long>)

/**
 * The catalog in memory (`services/hanime/catalog.ts`): every title, with maps by slug, tag, studio and series, and
 * search. Pure: it makes no requests and reads no files. The sync builds a new one and swaps it in.
 */
public class HanimeCatalog(
    records: List<HanimeRecord>,
    /** Slugs a content rule removed, so asking for one answers 451, not 404. */
    public val blockedSlugs: Set<String> = emptySet(),
    private val baseline: ViewsBaseline? = null,
) {
    public val entries: List<HanimeEntry>
    private val bySlug = HashMap<String, HanimeEntry>()
    private val series = LinkedHashMap<String, MutableList<HanimeEntry>>()
    private val tagRefs = LinkedHashMap<String, HanimeRef>()
    private val studioRefs = LinkedHashMap<String, HanimeRef>()

    init {
        class Count(val name: String, var count: Int)
        val tagCounts = LinkedHashMap<String, Count>()
        val studioCounts = LinkedHashMap<String, Count>()
        entries = records.map { record ->
            val s = HanimeMappers.seriesOf(record.name)
            val tagSlugs = record.tags.map(HanimeConstants::slugify).toSet()
            for (tag in record.tags) tagCounts.getOrPut(HanimeConstants.slugify(tag)) { Count(tag, 0) }.count++
            studioCounts.getOrPut(record.studio.slug) { Count(record.studio.name, 0) }.count++
            val entry = HanimeEntry(
                record = record,
                seriesKey = s.key,
                seriesName = s.name,
                episode = s.episode,
                tagSlugs = tagSlugs,
                releasedMs = parseIso(record.releasedAt),
                uploadedMs = parseIso(record.uploadedAt),
                name = HanimeSearch.field(record.name),
                other = HanimeSearch.field("${record.searchText} ${record.studio.name}"),
                tags = HanimeSearch.field(record.tags.joinToString(" ")),
                nameNorm = HanimeSearch.normalise(record.name),
                slug = record.slug,
                views = record.views,
            )
            bySlug[record.slug] = entry
            series.getOrPut(s.key) { mutableListOf() }.add(entry)
            entry
        }
        for (list in series.values) list.sortWith(compareBy<HanimeEntry> { it.episode ?: 0 }.thenBy { it.releasedMs })
        for ((slug, t) in tagCounts) tagRefs[slug] = HanimeRef(slug, t.name, t.count)
        for ((slug, s) in studioCounts) studioRefs[slug] = HanimeRef(slug, s.name, s.count)
    }

    /** The same catalog with only the titles [keep] accepts: counts, series, search and Trending follow. */
    public fun only(keep: (HanimeEntry) -> Boolean): HanimeCatalog =
        HanimeCatalog(entries.filter(keep).map { it.record }, blockedSlugs, baseline)

    public val size: Int get() = entries.size

    public operator fun get(slug: String): HanimeEntry? = bySlug[slug.lowercase()]

    public fun isBlocked(slug: String): Boolean = slug.lowercase() in blockedSlugs

    /** Every tag, with how many titles have it. */
    public fun tagList(): List<HanimeRef> = tagRefs.values.toList()

    public fun tag(slug: String): HanimeRef? = tagRefs[slug]

    public fun studioList(): List<HanimeRef> = studioRefs.values.toList()

    public fun studio(slug: String): HanimeRef? = studioRefs[slug]

    /** The titles of a series, by episode. */
    public fun seriesOf(key: String): List<HanimeEntry> = series[key].orEmpty()

    public class Hit(public val entry: HanimeEntry, public val score: Int)

    /** Every title that matches the query, best first, with its score. */
    public fun search(q: String): List<Hit> {
        val tokens = HanimeSearch.queryTokens(q)
        val qNorm = HanimeSearch.normalise(q)
        return entries.mapNotNull { e -> HanimeSearch.score(e, tokens, qNorm).takeIf { it > 0 }?.let { Hit(e, it) } }
            .sortedWith(compareByDescending<Hit> { it.score }.thenByDescending { it.entry.views })
    }

    /** Titles that share the most story tags with this one, outside its own series. */
    public fun similar(entry: HanimeEntry, limit: Int): List<HanimeEntry> {
        val mine = entry.tagSlugs.filter { it !in HanimeConstants.FORMAT_TAGS }
        if (mine.isEmpty()) return emptyList()
        return entries.asSequence()
            .filter { it.seriesKey != entry.seriesKey }
            .map { e -> e to mine.count { it in e.tagSlugs } }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<HanimeEntry, Int>> { it.second }.thenByDescending { it.first.views })
            .take(limit)
            .map { it.first }
            .toList()
    }

    /**
     * Views a day: gained since the baseline when it's at least a day old, otherwise the average since upload. Both
     * are views a day, so the two can be compared.
     */
    public fun trendingScore(entry: HanimeEntry, now: Long): Double {
        val base = baseline
        val before = base?.views?.get(entry.record.id)
        if (base != null && before != null && now - base.at >= DAY_MS) {
            return maxOf(0L, entry.record.views - before).toDouble() / ((now - base.at).toDouble() / DAY_MS)
        }
        return entry.record.views / maxOf(1.0, (now - entry.uploadedMs).toDouble() / DAY_MS)
    }

    public fun card(entry: HanimeEntry, now: Long): HanimeCard {
        val r = entry.record
        return HanimeCard(
            id = r.id,
            slug = r.slug,
            name = r.name,
            poster = r.poster,
            cover = r.cover,
            studio = r.studio,
            releasedAt = r.releasedAt,
            uploadedAt = r.uploadedAt,
            views = r.views,
            likes = r.likes,
            censorship = HanimeMappers.censorshipOf(r.tags),
            episode = if (seriesOf(entry.seriesKey).size > 1) entry.episode else null,
            isNew = now - entry.uploadedMs < NEW_FOR_MS,
        )
    }
}
