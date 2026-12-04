package app.echo.data.remote

import app.echo.core.SourceError
import app.echo.core.model.jav.JavIdolCard
import app.echo.core.model.jav.JavIdolFacet
import app.echo.core.model.jav.JavIdolQuery
import app.echo.core.model.jav.JavIdolSort
import app.echo.core.model.jav.JavKind
import app.echo.core.model.jav.JavList
import app.echo.core.model.jav.JavListBy
import app.echo.core.model.jav.JavMovie
import app.echo.core.model.jav.JavMovieInfo
import app.echo.core.model.jav.JavMovieList
import app.echo.core.model.jav.JavMovieQuery
import app.echo.core.model.jav.JavMovieSort
import app.echo.core.model.jav.JavNewsCategory
import app.echo.core.model.jav.JavNewsItem
import app.echo.core.model.jav.JavRankedEntry
import app.echo.core.model.music.StreamRequest
import app.echo.data.model.GenreGroup
import app.echo.data.model.Idol
import app.echo.data.model.IdolFilter
import app.echo.data.model.IdolOrder
import app.echo.data.model.IdolProfile
import app.echo.data.model.Movie
import app.echo.data.model.MovieKind
import app.echo.data.model.MovieList
import app.echo.data.model.MovieListKind
import app.echo.data.model.MovieOrder
import app.echo.data.model.NewsCategory
import app.echo.data.model.NewsPost
import app.echo.data.model.Paged
import app.echo.data.model.RankedEntry
import app.echo.data.model.Tag
import app.echo.data.model.VideoStream
import app.echo.data.repository.JavRepository
import app.echo.data.repository.Load
import app.echo.services.JavService
import app.echo.services.JavStreamService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import java.util.concurrent.ConcurrentHashMap

/**
 * JAV: javdatabase for the catalogue ([JavService], which applies the content rules) and jav.guru for streams
 * ([JavStreamService]). A movie's id is `<kind>:<slug>` (`censored:savr-1268`); an idol's is her slug; a news post's is
 * its path on the site.
 */
class RemoteJavRepository(
    private val jav: JavService,
    private val streams: JavStreamService,
    private val onUnexpected: (Throwable) -> Unit = {},
) : JavRepository {
    private fun <T> load(block: suspend () -> T?): Flow<Load<T>> = sourceLoad(onUnexpected, block).flowOn(Dispatchers.Default)

    /** News posts as the lists showed them: a post page has no category or picture of its own. */
    private val listed = ConcurrentHashMap<String, NewsPost>()

    override fun news(category: NewsCategory?, page: Int): Flow<Load<Paged<NewsPost>>> = load {
        jav.news(category?.let(CATEGORIES::getValue), page).toPaged { item -> item.toUi().also { listed[it.id] = it } }
    }

    override fun newsPost(id: String): Flow<Load<NewsPost>> = load {
        val post = jav.newsPost(id)
        val seen = listed[id]
        val ranked = post.ranked.map { entry ->
            when (entry) {
                is JavRankedEntry.Movie -> RankedEntry.MovieEntry(entry.rank, entry.movie.toUi())
                is JavRankedEntry.Idol -> RankedEntry.IdolEntry(entry.rank, entry.idol.toUi())
            }
        }
        NewsPost(
            id = post.path,
            headline = post.title.ifEmpty { seen?.headline.orEmpty() },
            category = seen?.category ?: categoryOfPath(post.path),
            published = post.date,
            // The post page has no picture of its own: the list's, else the first in the ranking.
            imageUrl = seen?.imageUrl ?: ranked.firstNotNullOfOrNull {
                when (it) {
                    is RankedEntry.MovieEntry -> it.movie.coverUrl
                    is RankedEntry.IdolEntry -> it.idol.imageUrl
                }
            },
            summary = seen?.summary.orEmpty(),
            intro = post.intro,
            ranked = ranked,
            url = post.url,
        )
    }

    override fun latest(kind: MovieKind, upcoming: Boolean, page: Int): Flow<Load<Paged<Movie>>> = load {
        val list = if (upcoming) jav.upcoming(kind.source, page) else jav.latest(kind.source, page)
        list.toPaged { it.toUi() }
    }

    override fun movies(kind: MovieKind, order: MovieOrder, page: Int): Flow<Load<Paged<Movie>>> = load {
        jav.movies(JavMovieQuery.All(kind.source, order.source, page)).toPaged()
    }

    override fun movieList(filter: String, page: Int): Flow<Load<MovieList>> = load {
        val (by, slug) = listOf(JavListBy.GENRE, JavListBy.STUDIO, JavListBy.DIRECTOR)
            .firstNotNullOfOrNull { by -> filter.removePrefix("${by.id}:").takeIf { it != filter }?.let { by to it } }
            ?: throw SourceError.NotFound()
        val list = jav.movies(JavMovieQuery.By(by, slug, page))
        val kind = when (by) {
            JavListBy.GENRE -> MovieListKind.GENRE
            JavListBy.STUDIO -> MovieListKind.STUDIO
            JavListBy.DIRECTOR -> MovieListKind.DIRECTOR
        }
        MovieList(list.heading ?: nameOfSlug(slug), kind, list.toPaged())
    }

    override fun movie(id: String): Flow<Load<Movie>> = load {
        val (kind, slug) = movieRef(id)
        jav.movie(kind, slug).toUi()
    }

    override fun idols(filter: IdolFilter, page: Int): Flow<Load<Paged<Idol>>> = load {
        val query = JavIdolQuery(
            sort = filter.order.source,
            facets = filter.facets.entries.associate { (facet, values) ->
                val source = JavIdolFacet.valueOf(facet.name)
                // In the source's order, so the address (and its cache entry) doesn't depend on the tapping order.
                source to source.values.filter { it in values }
            }.filterValues { it.isNotEmpty() },
            debutYear = filter.debutYears,
            page = page,
        )
        jav.idols(query).toPaged { it.toUi() }
    }

    override fun idol(id: String, solo: Boolean, page: Int): Flow<Load<IdolProfile>> = load {
        val p = jav.idol(id, page, solo)
        IdolProfile(
            idol = Idol(p.slug, p.name, imageUrl = p.photo, age = p.age, cup = p.cup?.lowercase(), debutYear = p.debut?.take(4)?.toIntOrNull()),
            photoFullUrl = p.photoFull,
            nameJapanese = p.nameJapanese,
            altNames = p.altNames,
            born = p.dob,
            debut = p.debut,
            heightCm = p.heightCm,
            measurements = p.measurements,
            cup = p.cup,
            blood = p.blood,
            birthplace = p.birthplace,
            hair = (p.hairLength + p.hairColor).distinct(),
            tags = p.tags,
            bio = p.bio,
            censoredCount = p.censoredCount,
            uncensoredCount = p.uncensoredCount,
            related = p.related.map { it.toUi() },
            movies = p.movies.toPaged { it.toUi() },
        )
    }

    override fun genreGroups(): Flow<Load<List<GenreGroup>>> = load {
        jav.genres().map { group -> GenreGroup(group.name, group.genres.map { Tag("${JavListBy.GENRE.id}:${it.slug}", it.name, 0) }) }
    }

    override fun search(query: String, kind: MovieKind, page: Int): Flow<Load<Paged<Movie>>> = load {
        val q = query.trim()
        if (q.isEmpty()) null else jav.movies(JavMovieQuery.Search(q.take(MAX_QUERY), kind.source, page)).toPaged()
    }

    override fun searchIdols(query: String, page: Int): Flow<Load<Paged<Idol>>> = load {
        val q = query.trim()
        if (q.isEmpty()) null else jav.searchIdols(q.take(MAX_QUERY), page).toPaged { it.toUi() }
    }

    override fun stream(movieId: String): Flow<Load<VideoStream>> = load {
        val (kind, slug) = movieRef(movieId)
        val stream = streams.stream(kind, slug)
        // The player loads the master directly: no proxy, and no headers needed (JAV.md §11.2).
        VideoStream(StreamRequest(stream.master, type = StreamRequest.Type.HLS), expiresAtMs = stream.expiresAt)
    }

    private fun JavMovieList.toPaged(): Paged<Movie> = Paged(items.map { it.toUi() }, page, hasMore, lastPage)

    private fun <S, T> JavList<S>.toPaged(map: (S) -> T): Paged<T> = Paged(items.map(map), page, hasMore, lastPage)

    companion object {
        /** The site takes a search of at most 200 characters (the Node controller's limit). */
        private const val MAX_QUERY = 200

        private val CATEGORIES = mapOf(
            NewsCategory.TOP_MOVIES to JavNewsCategory.TOP_JAV_MOVIES,
            NewsCategory.NEW_DEBUTS to JavNewsCategory.NEW_JAV_DEBUTS,
            NewsCategory.TOP_IDOLS to JavNewsCategory.TOP_JAV_IDOLS,
            NewsCategory.IDOL_UPDATES to JavNewsCategory.IDOL_UPDATES,
            NewsCategory.SITE_UPDATES to JavNewsCategory.SITE_UPDATES,
        )
        private val CATEGORY_OF_SLUG = CATEGORIES.entries.associate { (ui, source) -> source.id to ui }

        /** The weekly posts' paths say what they are (`2026/11/13/top-jav-movies-2026-week-45-…`). */
        private val PATH_PREFIXES = listOf(
            "top-jav-movies" to NewsCategory.TOP_MOVIES,
            "new-jav-idol-debuts" to NewsCategory.NEW_DEBUTS,
            "top-jav-idols" to NewsCategory.TOP_IDOLS,
        )

        private fun categoryOfPath(path: String): NewsCategory? {
            val slug = path.substringAfterLast('/')
            return PATH_PREFIXES.firstOrNull { slug.startsWith(it.first) }?.second
        }

        /** `censored:savr-1268` → censored, `savr-1268`. */
        fun movieRef(id: String): Pair<JavKind, String> {
            val kind = JavKind.fromId(id.substringBefore(':', "")) ?: throw SourceError.NotFound()
            return kind to id.substringAfter(':')
        }

        fun movieId(kind: JavKind, slug: String): String = "${kind.id}:$slug"

        /** `kawaii-studio` → `Kawaii studio`, for a list whose page has no heading. */
        private fun nameOfSlug(slug: String): String = slug.replace('-', ' ').replaceFirstChar { it.uppercase() }

        private val MovieKind.source: JavKind
            get() = if (this == MovieKind.CENSORED) JavKind.CENSORED else JavKind.UNCENSORED

        private val MovieOrder.source: JavMovieSort
            get() = when (this) {
                MovieOrder.NEWEST -> JavMovieSort.RELEASE
                MovieOrder.MOST_FAVORITED -> JavMovieSort.MOST_FAVORITED
                MovieOrder.TOP_RATED -> JavMovieSort.TOP_RATED
            }

        private val IdolOrder.source: JavIdolSort
            get() = when (this) {
                IdolOrder.NEWEST_DEBUT -> JavIdolSort.DEBUT
                IdolOrder.NAME -> JavIdolSort.NAME
                IdolOrder.TOP_RATED -> JavIdolSort.TOP_RATED
                IdolOrder.MOST_FAVORITED -> JavIdolSort.MOST_FAVORITED
                IdolOrder.RECENTLY_ADDED -> JavIdolSort.NEWEST
            }

        fun JavIdolCard.toUi(): Idol = Idol(slug, name, imageUrl = photo, age = age)

        private fun JavNewsItem.toUi(): NewsPost = NewsPost(
            id = path,
            headline = title,
            category = categories.firstNotNullOfOrNull { CATEGORY_OF_SLUG[it.slug] },
            published = date,
            imageUrl = image,
            summary = summary,
            url = url,
        )

        /** A card: what every list shows. */
        fun JavMovieInfo.toUi(): Movie = Movie(
            id = movieId(kind, slug),
            code = dvdId.orEmpty(),
            title = title,
            studio = studio?.name.orEmpty(),
            releaseDate = releaseDate.orEmpty(),
            coverUrl = cover,
            censored = kind == JavKind.CENSORED,
            upcoming = upcoming,
            slug = slug,
            dvdId = dvdId,
            studioId = studio?.let { "${JavListBy.STUDIO.id}:${it.slug}" },
        )

        /** The whole movie page. */
        fun JavMovie.toUi(): Movie = (this as JavMovieInfo).toUi().copy(
            durationMin = runtimeMin,
            idols = idols.map { it.name },
            genres = genres.map { it.name },
            genreTags = genres.map { Tag("${JavListBy.GENRE.id}:${it.slug}", it.name, 0) },
            cast = idols.map { it.toUi() },
            sampleImages = samples.map { it.thumb },
            sampleFull = samples.map { it.full },
            director = director?.name,
            directorId = director?.let { "${JavListBy.DIRECTOR.id}:${it.slug}" },
            trailerUrl = trailer,
            coverFullUrl = coverFull,
            series = series?.name,
            similar = similar.map { it.toUi() },
        )
    }
}
