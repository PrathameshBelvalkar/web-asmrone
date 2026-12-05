package app.echo.data.remote

import app.echo.core.model.hanime.HanimeCensorship
import app.echo.core.model.hanime.HanimeQuery
import app.echo.core.model.hanime.HanimeSort
import app.echo.core.model.music.StreamRequest
import app.echo.data.model.Episode
import app.echo.data.model.HentaiDetails
import app.echo.data.model.HentaiFilter
import app.echo.data.model.HentaiTag
import app.echo.data.model.HentaiTagCategory
import app.echo.data.model.HentaiTitle
import app.echo.data.model.Paged
import app.echo.data.model.Shelf
import app.echo.data.model.Storyboard
import app.echo.data.model.Tag
import app.echo.data.model.VideoStream
import app.echo.data.repository.HentaiRepository
import app.echo.data.repository.Load
import app.echo.services.hanime.Hanime
import app.echo.services.hanime.HanimeCatalog
import app.echo.services.hanime.HanimeEntry
import app.echo.services.hanime.HanimeService
import app.echo.source.hanime.HanimeConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToInt

/**
 * Hentai: hanime's catalogue (kept on the phone and synced by [Hanime.sync]) and hentaibros' videos, through
 * [HanimeService], which applies the content rules and lists only titles with a video. A title's id is its hanime
 * slug; each episode is a title of its own, grouped into a series by name.
 */
class RemoteHentaiRepository(
    private val hanime: Hanime,
    private val onUnexpected: (Throwable) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) : HentaiRepository {
    private val service get() = hanime.service

    private fun <T> load(block: suspend () -> T?): Flow<Load<T>> = sourceLoad(onUnexpected, block).flowOn(Dispatchers.Default)

    /** The listed catalogue as UI titles, worked out once for each catalogue the service hands out. */
    private class Mapped(val source: HanimeCatalog, val titles: List<HentaiTitle>, val byId: Map<String, HentaiTitle>)

    @Volatile private var mapped: Mapped? = null
    private val mapGate = Mutex()

    private suspend fun mapped(): Mapped {
        val c = service.catalog()
        mapped?.takeIf { it.source === c }?.let { return it }
        return mapGate.withLock {
            mapped?.takeIf { it.source === c }?.let { return@withLock it }
            val now = clock()
            val titles = c.entries.map { c.ui(it, now) }
            Mapped(c, titles, titles.associateBy { it.id }).also { mapped = it }
        }
    }

    private suspend fun byIds(ids: List<String>): List<HentaiTitle> = mapped().byId.let { m -> ids.mapNotNull { m[it] } }

    override fun home(): Flow<Load<List<Shelf<HentaiTitle>>>> = load {
        service.home().map { s -> Shelf(s.title, byIds(s.items.map { it.slug }), s.key) }.filter { it.items.isNotEmpty() }
    }

    override fun titles(page: Int): Flow<Load<List<HentaiTitle>>> = load {
        mapped().titles.drop(page * PAGE).take(PAGE)
    }

    override fun title(id: String): Flow<Load<HentaiTitle>> = load {
        val t = service.title(id)
        mapped().byId[t.slug]?.copy(similarIds = t.similar.map { it.slug })
    }

    override fun search(query: String): Flow<Load<List<HentaiTitle>>> = load {
        val hits = service.list(HanimeQuery(q = query, sort = HanimeSort.RELEVANCE, order = HanimeQuery.Order.DESC, page = 1, size = SEARCH_SIZE))
        byIds(hits.items.map { it.slug })
    }

    /** Every year's season shelves ("Fall 2025"), newest first. */
    override fun seasons(): Flow<Load<List<Shelf<HentaiTitle>>>> = load {
        val years = service.seasons(null).years
        years.flatMap { year ->
            service.seasons(year).seasons.map { s -> "${s.season.name} $year".let { name -> Shelf(name, byIds(s.items.map { it.slug }), name) } }
        }
    }

    override fun catalog(): Flow<Load<List<HentaiTitle>>> = load { mapped().titles }

    override fun tags(): Flow<Load<List<HentaiTag>>> = load {
        service.tags().flatMap { g ->
            val category = CATEGORIES[g.group] ?: HentaiTagCategory.OTHER
            g.tags.map { HentaiTag(it.name, category, it.count ?: 0, it.description, it.image) }
        }
    }

    override fun studios(): Flow<Load<List<Tag>>> = load {
        service.studios(byName = false).map { Tag("studio:${it.slug}", it.name, it.count ?: 0) }
    }

    override fun details(id: String): Flow<Load<HentaiDetails>> = load {
        val d = service.titleDetails(id)
        HentaiDetails(
            durationMs = d.durationSec?.let { it * 1_000L },
            badges = d.badges,
            altNames = d.altNames,
            synopsis = d.synopsis,
            storyboard = d.storyboard?.let { Storyboard(it.url, it.columns, it.rows, it.tiles) },
        )
    }

    override fun filtered(filter: HentaiFilter, page: Int): Flow<Load<Paged<HentaiTitle>>> = load {
        val list = service.list(filter.toQuery(page))
        Paged(byIds(list.items.map { it.slug }), list.page, list.hasMore, list.lastPage, list.total)
    }

    /** The episode's own title: [id] itself, or the episode of its series with that number. */
    override fun stream(id: String, episode: Int): Flow<Load<VideoStream>> = load {
        val t = service.title(id)
        val slug = if ((t.episode ?: 1) == episode) t.slug else t.episodes.firstOrNull { (it.episode ?: 1) == episode }?.slug ?: t.slug
        val s = hanime.streams.stream(slug)
        val type = if (s.file.substringBefore('?').endsWith(".m3u8", ignoreCase = true)) StreamRequest.Type.HLS else StreamRequest.Type.PROGRESSIVE
        VideoStream(StreamRequest(s.file, type = type))
    }

    override fun newTitles(): Flow<Int> = hanime.sync.changes.map { it.added }.filter { it > 0 }

    private fun HentaiFilter.toQuery(page: Int) = HanimeQuery(
        q = query,
        tags = includeTags.map(HanimeConstants::slugify),
        tagMode = if (matchAll) HanimeQuery.TagMode.AND else HanimeQuery.TagMode.OR,
        exclude = excludeTags.map(HanimeConstants::slugify),
        studios = studios.map(HanimeConstants::slugify),
        censorship = uncensored?.let { if (it) HanimeCensorship.UNCENSORED else HanimeCensorship.CENSORED },
        years = years,
        series = series,
        // HentaiOrder and HanimeSort list the same sorts.
        sort = HanimeSort.valueOf(order.name),
        order = if (descending) HanimeQuery.Order.DESC else HanimeQuery.Order.ASC,
        page = page,
        size = PAGE,
    )

    companion object {
        private const val PAGE = 24
        private const val SEARCH_SIZE = 200
        private const val DATE = 10

        /** The service's tag groups → the screens' categories. */
        private val CATEGORIES = mapOf(
            "Format" to HentaiTagCategory.FORMAT,
            "Story" to HentaiTagCategory.STORY,
            "Characters" to HentaiTagCategory.CHARACTERS,
            "Pairing" to HentaiTagCategory.PAIRING,
            "Acts" to HentaiTagCategory.ACTS,
            "Fetish" to HentaiTagCategory.FETISH,
        )

        /** A catalogue entry as the screens show it; badges, duration and the storyboard come later from [details]. */
        internal fun HanimeCatalog.ui(e: HanimeEntry, now: Long): HentaiTitle {
            val r = e.record
            val card = card(e, now)
            val series = seriesOf(e.seriesKey)
            val own = e.episode ?: 1
            val episodes = (if (series.size > 1) series else listOf(e)).map {
                Episode(
                    it.episode ?: 1, it.record.name, 0, released = it.record.releasedAt.take(DATE), titleId = it.slug,
                    imageUrl = it.record.poster.ifEmpty { it.record.cover }.ifEmpty { null },
                )
            }
            val votes = r.likes + r.dislikes
            return HentaiTitle(
                id = r.slug,
                title = r.name,
                studio = r.studio.name,
                year = HanimeService.utcYear(e.releasedMs),
                views = r.views,
                isNew = card.isNew,
                uncensored = card.censorship == HanimeCensorship.UNCENSORED,
                coverUrl = r.cover.ifEmpty { null },
                posterUrl = r.poster.ifEmpty { null },
                episodes = episodes,
                tags = r.tags,
                rating = if (votes == 0L) 0 else (r.likes * 100.0 / votes).roundToInt(),
                likes = r.likes,
                downloads = r.downloads,
                released = r.releasedAt.take(DATE),
                added = r.uploadedAt.take(DATE),
                synopsis = r.description.joinToString("\n\n"),
                altNames = r.altTitles,
                season = HanimeService.seasonOf(e.releasedMs),
                series = if (series.size > 1) e.seriesName else null,
                quality = null,
                subtitles = null,
                dub = null,
                frames = 0,
                trending = trendingScore(e, now).roundToInt(),
                episode = own,
                siteUrl = HanimeConstants.titleUrl(r.slug),
                addedMs = e.uploadedMs,
                releasedMs = e.releasedMs,
                ratingRank = HanimeService.ratingRank(r.likes, r.dislikes),
            )
        }
    }
}
