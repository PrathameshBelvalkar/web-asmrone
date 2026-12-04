package app.echo.data.fake

import app.echo.data.model.MovieListKind
import app.echo.data.model.MovieList
import app.echo.data.model.MovieOrder
import app.echo.data.model.MovieKind
import app.echo.data.model.IdolProfile
import app.echo.data.model.ArtistPage
import app.echo.data.model.AsmrFeedKind
import app.echo.data.model.AsmrHome
import app.echo.data.model.AsmrShelf
import app.echo.data.model.FeedPeriod
import app.echo.data.model.Lyric
import app.echo.data.model.AsmrSearchResults
import app.echo.data.model.HentaiTitle
import app.echo.data.model.NewsCategory
import app.echo.data.model.Shelf
import app.echo.data.model.SuggestedSearch
import app.echo.data.model.Work
import app.echo.data.model.Track
import app.echo.data.repository.AsmrRepository
import app.echo.data.repository.ErrorKind
import app.echo.data.repository.HentaiRepository
import app.echo.data.repository.JavRepository
import app.echo.data.repository.Load
import app.echo.data.repository.MangaRepository
import app.echo.core.model.music.StreamRequest
import app.echo.data.model.HentaiDetails
import app.echo.data.model.HentaiFilter
import app.echo.data.model.HentaiOrder
import app.echo.data.model.IdolFacet
import app.echo.data.model.IdolFilter
import app.echo.data.model.IdolOrder
import app.echo.data.model.MangaRange
import app.echo.data.model.TagGalleries
import app.echo.data.model.Paged
import app.echo.data.model.TagKind
import app.echo.data.model.TagSort
import app.echo.data.model.VideoStream
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/**
 * Emits Loading, waits [FakeConfig.latencyMs], then [value] — or what [FakeConfig.forced] says. A null or empty
 * value is [Load.Empty]; a missing id is [ErrorKind.NOT_FOUND].
 */
internal fun <T> FakeConfig.serve(value: () -> T?): Flow<Load<T>> = flow {
    emit(Load.Loading)
    when (val f = forced.value) {
        ForcedState.Loading -> awaitCancellation()
        ForcedState.Empty -> { delay(latencyMs.value); emit(Load.Empty) }
        is ForcedState.Error -> { delay(latencyMs.value); emit(Load.Error(f.kind)) }
        ForcedState.None -> {
            delay(latencyMs.value)
            val v = value()
            emit(
                when {
                    v == null -> Load.Error(ErrorKind.NOT_FOUND)
                    v is Collection<*> && v.isEmpty() -> Load.Empty
                    v is AsmrSearchResults && v.isEmpty -> Load.Empty
                    v is Paged<*> && v.items.isEmpty() -> Load.Empty
                    else -> Load.Content(v)
                },
            )
        }
    }
}

private fun String.matches(query: String) = contains(query.trim(), ignoreCase = true)

class FakeAsmrRepository(private val config: FakeConfig) : AsmrRepository {
    private val c = FakeCatalog
    override fun home() = config.serve {
        val works = c.works
        AsmrHome(
            featured = works.take(4),
            // One track per work, a different one each (Figma: "01 · Opening, whispered", "03 · Rain and heartbeat").
            trending = works.mapIndexed { i, w -> w.tracks[(i * 2) % w.tracks.size] }.take(6),
            shelves = listOf(
                AsmrShelf(works.reversed(), AsmrFeedKind.TRENDING),
                AsmrShelf(works.drop(2) + works.take(2), AsmrFeedKind.POPULAR),
                AsmrShelf(works.sortedBy { it.id.hashCode() * 31 % 7 }, AsmrFeedKind.RANDOM),
            ),
        )
    }
    override fun work(id: String) = config.serve { c.works.firstOrNull { it.id == id } }
    override fun artist(id: String) = config.serve {
        c.artists.firstOrNull { it.id == id || it.name.equals(id, ignoreCase = true) }?.let { a ->
            val works = c.works.filter { a.name == it.circle || a.name in it.voiceActors }.ifEmpty { c.works.take(3) }
            val names = works.flatMap { it.voiceActors + it.circle }.toSet() - a.name
            ArtistPage(a, popular = works, latest = works.reversed(), appearsWith = c.artists.filter { it.name in names })
        }
    }
    override fun artistWorks(id: String, page: Int) = config.serve { Paged(emptyList<Work>(), page, hasMore = false) }
    override val searchesTracks = true
    override fun search(query: String, page: Int) = config.serve {
        val words = query.trim().split(' ').filter { it.isNotBlank() }
        fun String.hit() = words.any { matches(it) }
        val works = c.works.filter { it.title.hit() || it.circle.hit() || it.tags.any { t -> t.hit() } }
        // Artists whose name matches, or who made a matching work (Figma: "rain" lists Aoi Mizuno, Hana Seto…).
        val makers = works.flatMap { it.voiceActors + it.circle }.toSet()
        AsmrSearchResults(
            works = works,
            artists = c.artists.filter { it.name.hit() || it.name in makers },
            tracks = c.works.flatMap { it.tracks }.filter { it.title.hit() }.distinctBy { it.title },
        )
    }
    override fun trendingSearches() =
        flowOf(listOf("rain sounds", "binaural", "no talking", "heartbeat", "ear cleaning").map { SuggestedSearch(it) })
    override fun suggestions(query: String) = flowOf(
        if (query.isBlank()) emptyList()
        else listOf("rain sounds", "rain and thunder, binaural", "rainy café whispers", "rain + ear cleaning", "ear cleaning binaural",
            "heartbeat", "soft tapping", "whispered story").filter { it.matches(query) || query.trim().split(' ').any { w -> it.matches(w) } }.take(4),
    )
    override val feedHasPeriods = true
    override fun feed(kind: AsmrFeedKind, period: FeedPeriod, page: Int) = config.serve {
        val shift = (kind.ordinal + 1 + period.ordinal) % c.works.size
        val works = (c.works.drop(shift) + c.works.take(shift)).let { it + it.reversed() }.distinctBy { it.id }.let { it + it.map { w -> w.copy(id = w.id + "b") } }
        Paged(works, page = 1, hasMore = false, total = c.TOTAL_WORKS)
    }
    override suspend fun artistId(track: Track): String? = track.artist
    override fun lyrics(track: Track) = flowOf(
        FakeCatalog.lyricLines.mapIndexed { i, (text, original) -> Lyric(i * 12_000L, text, original) },
    )
    override fun similar(workId: String) = config.serve {
        val work = c.works.firstOrNull { it.id == workId } ?: return@serve null
        c.works.filter { it.id != workId && it.tags.any { t -> t in work.tags } }.ifEmpty { c.works.filter { it.id != workId }.take(4) }
    }
    /** The stand-in HLS stream (it has an audio track), with the track's chapter offsets when it has them. */
    override fun stream(track: Track) = config.serve {
        c.works.flatMap { it.tracks }.firstOrNull { it.id == track.id }?.let { t ->
            StreamRequest(FakeCatalog.SAMPLE_VIDEO_URL, type = StreamRequest.Type.HLS, startMs = t.startMs, endMs = t.endMs)
        }
    }
}

class FakeMangaRepository(private val config: FakeConfig) : MangaRepository {
    private val c = FakeCatalog
    override fun browse(tab: Int, language: String?, page: Int) = config.serve {
        (c.galleries.drop(tab * 3) + c.galleries.take(tab * 3)).filter { language == null || it.language == language }.page(page, PAGE)
    }
    override fun gallery(id: String) = config.serve { c.galleries.firstOrNull { it.id == id } }
    override fun search(query: String, language: String?, page: Int) = config.serve {
        c.galleries.filter { g -> (g.title.matches(query) || g.tags.any { it.name.matches(query) }) && (language == null || g.language == language) }.page(page, PAGE)
    }
    override fun byTag(id: String, range: MangaRange, page: Int) = config.serve {
        val indexed = (c.tags + c.mangaArtists).firstOrNull { it.id == id }
        val found = when {
            indexed != null -> c.galleries.filterIndexed { i, _ -> i % 2 == id.length % 2 }
            else -> c.galleries.filter { g -> (g.artists + g.tags).any { it.id == id } }
        }
        TagGalleries(indexed?.name ?: id.substringAfter(':'), indexed?.count ?: found.size, found.page(page, PAGE)).takeIf { found.isNotEmpty() }
    }
    override fun searchTags(kind: TagKind, query: String) = config.serve {
        (if (kind == TagKind.ARTIST) c.mangaArtists else c.tags).filter { it.name.contains(query, ignoreCase = true) }
    }

    override fun tagIndex(kind: TagKind, letter: Char?, sort: TagSort, page: Int) = config.serve {
        val names = if (kind == TagKind.ARTIST) c.mangaArtists else c.tags
        names.filter { letter == null || it.name.indexLetter() == letter.lowercaseChar() }
            .let { if (sort == TagSort.AZ) it.sortedBy { t -> t.name.lowercase() } else it.sortedByDescending { t -> t.count } }
            .page(page, INDEX_PAGE)
    }

    private companion object {
        const val INDEX_PAGE = 30
        const val PAGE = 25
    }
}

/** `a`–`z`, or `#` for a name that starts with anything else (3hentai's index letters). */
private fun String.indexLetter(): Char = firstOrNull()?.lowercaseChar()?.takeIf { it in 'a'..'z' } ?: '#'

/** Page [page] (from 1) of [size]. A page past the end has no items, which [serve] turns into Empty. */
private fun <T> List<T>.page(page: Int, size: Int): Paged<T> {
    val last = maxOf(1, (this.size + size - 1) / size)
    return Paged(drop((page - 1) * size).take(size), page, hasMore = page < last, lastPage = last, total = this.size)
}

class FakeJavRepository(private val config: FakeConfig) : JavRepository {
    private val c = FakeCatalog
    private fun released(kind: MovieKind) = c.movies.filter { !it.upcoming && it.kind == kind }

    override fun news(category: NewsCategory?, page: Int) = config.serve {
        c.news.filter { category == null || it.category == category }.page(page, PAGE)
    }
    override fun newsPost(id: String) = config.serve { c.news.firstOrNull { it.id == id } }

    override fun latest(kind: MovieKind, upcoming: Boolean, page: Int) = config.serve {
        (if (upcoming) c.movies.filter { it.upcoming && it.kind == kind }.sortedBy { it.releaseDate } else released(kind)).page(page, PAGE)
    }

    override fun movies(kind: MovieKind, order: MovieOrder, page: Int) = config.serve {
        released(kind).let {
            when (order) {
                MovieOrder.NEWEST -> it
                MovieOrder.MOST_FAVORITED -> it.sortedByDescending { m -> m.views }
                MovieOrder.TOP_RATED -> it.sortedByDescending { m -> m.rating }
            }
        }.page(page, PAGE)
    }

    override fun movieList(filter: String, page: Int) = config.serve {
        val all = c.movies.filter { !it.upcoming }
        val genre = c.genres.firstOrNull { it.id == filter }
        when {
            genre != null -> MovieList(genre.name, MovieListKind.GENRE, all.filter { m -> m.genreTags.any { it.id == filter } }.page(page, PAGE))
            filter.startsWith(STUDIO) -> all.filter { it.studioId == filter }
                .let { MovieList(it.firstOrNull()?.studio ?: filter.removePrefix(STUDIO), MovieListKind.STUDIO, it.page(page, PAGE)) }
            filter.startsWith(DIRECTOR) -> all.filter { it.directorId == filter }
                .let { MovieList(it.firstOrNull()?.director ?: filter.removePrefix(DIRECTOR), MovieListKind.DIRECTOR, it.page(page, PAGE)) }
            else -> null
        }
    }

    override fun movie(id: String) = config.serve { c.movies.firstOrNull { it.id == id } }

    /** Debut years and cup sizes filter; the fake idols have no data for the other facets, so those don't. */
    override fun idols(filter: IdolFilter, page: Int) = config.serve {
        val cups = filter.facets[IdolFacet.CUP_SIZE].orEmpty()
        c.idols.filter { (filter.debutYears == null || (it.debutYear != null && it.debutYear in filter.debutYears)) && (cups.isEmpty() || it.cup in cups) }
            .let {
                when (filter.order) {
                    IdolOrder.TOP_RATED, IdolOrder.MOST_FAVORITED -> it.sortedByDescending { i -> i.movieCount }
                    IdolOrder.NEWEST_DEBUT, IdolOrder.RECENTLY_ADDED -> it.sortedByDescending { i -> i.debutYear }
                    IdolOrder.NAME -> it.sortedBy { i -> i.name }
                }
            }
            .page(page, IDOL_PAGE)
    }

    override fun idol(id: String, solo: Boolean, page: Int) = config.serve {
        val idol = c.idols.firstOrNull { it.id == id } ?: return@serve null
        val movies = c.movies.filter { m -> idol.name in m.idols && (!solo || m.idols.size == 1) }
        IdolProfile(
            idol, nameJapanese = "水野あおい", born = "2000-04-12", debut = "${idol.debutYear}-05", heightCm = 158,
            measurements = "B88 W58 H86", cup = idol.cup?.uppercase(), blood = "A", birthplace = "Tokyo", hair = listOf("Long", "Black"),
            tags = listOf("Slender", "Fair skin"), bio = "Bio placeholder: a few lines about her, as the source writes it.",
            censoredCount = movies.count { it.censored }, uncensoredCount = movies.count { !it.censored },
            related = c.idols.filter { it.id != id }.take(6), movies = movies.page(page, PAGE),
        )
    }

    override fun genreGroups() = config.serve { c.genreGroups }

    override fun search(query: String, kind: MovieKind, page: Int) = config.serve {
        c.movies.filter { it.kind == kind && (it.code.matches(query) || it.title.matches(query)) }.page(page, PAGE)
    }

    override fun searchIdols(query: String, page: Int) = config.serve { c.idols.filter { it.name.matches(query) }.page(page, IDOL_PAGE) }

    /** The movie's stand-in stream; an upcoming movie has none yet. */
    override fun stream(movieId: String): Flow<Load<VideoStream>> {
        val movie = c.movies.firstOrNull { it.id == movieId } ?: return config.serve { null }
        val url = movie.videoUrl ?: return flowOf(Load.Loading, Load.Error(ErrorKind.NO_VIDEO))
        return config.serve { VideoStream(videoRequest(url)) }
    }

    private companion object {
        const val IDOL_PAGE = 24
        const val PAGE = 20
        const val STUDIO = "studio:"
        const val DIRECTOR = "director:"
    }
}

class FakeHentaiRepository(private val config: FakeConfig) : HentaiRepository {
    private val c = FakeCatalog
    override fun home() = config.serve {
        listOf(
            Shelf("New uploads", c.hentaiTitles.sortedByDescending { it.added }.take(10), key = "new"),
            Shelf("Trending this week", c.hentaiTitles.sortedByDescending { it.trending }.take(10), key = "trending"),
            Shelf("Most viewed", c.hentaiTitles.sortedByDescending { it.views }.take(10), key = "views"),
        )
    }
    override fun titles(page: Int) = config.serve { c.hentaiTitles.drop(page * 12).take(12) }

    /** H.10: "blocked", "busy" and "novideo" show the three title states. */
    override fun title(id: String): Flow<Load<HentaiTitle>> = specialState(id)?.let { flowOf(it) }
        ?: config.serve { c.hentaiTitles.firstOrNull { it.id == id } }

    override fun search(query: String) = config.serve {
        c.hentaiTitles.filter { it.title.matches(query) || it.studio.matches(query) || it.series.orEmpty().matches(query) }
    }

    /** Season shelves, newest first ("Fall 2025" …). */
    override fun seasons() = config.serve {
        c.hentaiTitles.sortedByDescending { it.released }.groupBy { it.season }.map { (season, list) -> Shelf(season, list) }
    }
    override fun catalog() = config.serve { c.hentaiTitles }
    override fun tags() = config.serve { c.hentaiTags }
    override fun studios() = config.serve { c.hentaiStudioTags }

    override fun details(id: String): Flow<Load<HentaiDetails>> = special(id) ?: config.serve {
        c.hentaiTitles.firstOrNull { it.id == id }?.let { t ->
            val duration = t.episodes.firstOrNull()?.durationMs
            HentaiDetails(
                durationMs = duration,
                badges = listOfNotNull(t.quality, duration?.let { "${it / 60_000} min" }, t.subtitles?.let { "Sub $it" }, t.dub?.let { "Dub $it" }),
                altNames = t.altNames,
                synopsis = t.synopsis.split("\n\n").filter { it.isNotBlank() },
            )
        }
    }

    override fun filtered(filter: HentaiFilter, page: Int) = config.serve {
        c.hentaiTitles.filter { filter.matches(it) }.sortedBy(filter).page(page, TITLES_PAGE)
    }

    override fun stream(id: String, episode: Int): Flow<Load<VideoStream>> = special(id) ?: run {
        val title = c.hentaiTitles.firstOrNull { it.id == id } ?: return config.serve { null }
        val url = title.episodes.firstOrNull { it.number == episode }?.videoUrl
            ?: return flowOf(Load.Loading, Load.Error(ErrorKind.NO_VIDEO))
        config.serve { VideoStream(videoRequest(url)) }
    }

    /** Design phase: a live update arrives a few seconds in. */
    override fun newTitles(): Flow<Int> = flow {
        delay(LIVE_UPDATE_DELAY_MS)
        emit(LIVE_UPDATE_COUNT)
    }

    /** The H.10 sample ids, which fail the same way on every call. */
    private fun special(id: String): Flow<Load<Nothing>>? = specialState(id)?.let { flowOf(it) }

    companion object {
        const val BLOCKED = "blocked"
        const val BUSY = "busy"
        const val NO_VIDEO = "novideo"
        private const val TITLES_PAGE = 24
        private const val LIVE_UPDATE_DELAY_MS = 4_000L
        private const val LIVE_UPDATE_COUNT = 3

        private fun specialState(id: String): Load.Error? = when (id) {
            BLOCKED -> Load.Error(ErrorKind.BLOCKED)
            BUSY -> Load.Error(ErrorKind.BUSY)
            NO_VIDEO -> Load.Error(ErrorKind.NO_VIDEO)
            else -> null
        }
    }
}

private fun HentaiFilter.matches(t: HentaiTitle): Boolean {
    val tagsOk = includeTags.isEmpty() || if (matchAll) includeTags.all { it in t.tags } else includeTags.any { it in t.tags }
    return tagsOk && excludeTags.none { it in t.tags } &&
        (studios.isEmpty() || t.studio in studios) &&
        (uncensored == null || t.uncensored == uncensored) &&
        (years == null || t.year in years) &&
        (series == null || t.series == series) &&
        (query.isNullOrBlank() || (listOf(t.title, t.studio, t.series.orEmpty()) + t.altNames).any { it.matches(query) })
}

private fun List<HentaiTitle>.sortedBy(f: HentaiFilter): List<HentaiTitle> {
    val sorted = when (f.order) {
        HentaiOrder.UPLOADED -> sortedBy { it.added }
        HentaiOrder.RELEASED -> sortedBy { it.released }
        HentaiOrder.VIEWS -> sortedBy { it.views }
        HentaiOrder.LIKES -> sortedBy { it.likes }
        HentaiOrder.RATING -> sortedBy { it.rating }
        HentaiOrder.DOWNLOADS -> sortedBy { it.downloads }
        HentaiOrder.TRENDING -> sortedBy { it.trending }
        HentaiOrder.NAME, HentaiOrder.RELEVANCE -> sortedBy { it.title.lowercase() }
    }
    return if (f.descending) sorted.reversed() else sorted
}

/** HLS when the address is a playlist, else a progressive file. */
private fun videoRequest(url: String) =
    StreamRequest(url, type = if (url.substringBefore('?').endsWith(".m3u8")) StreamRequest.Type.HLS else StreamRequest.Type.PROGRESSIVE)
