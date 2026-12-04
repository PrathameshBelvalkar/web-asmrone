package app.echo.source.javdatabase

import app.echo.core.Clock
import app.echo.core.Limits
import app.echo.core.SourceError
import app.echo.core.http.EchoHttp
import app.echo.core.model.jav.JavGenreGroup
import app.echo.core.model.jav.JavIdol
import app.echo.core.model.jav.JavIdolCard
import app.echo.core.model.jav.JavIdolFacet
import app.echo.core.model.jav.JavIdolQuery
import app.echo.core.model.jav.JavKind
import app.echo.core.model.jav.JavList
import app.echo.core.model.jav.JavMovie
import app.echo.core.model.jav.JavMovieList
import app.echo.core.model.jav.JavMovieQuery
import app.echo.core.model.jav.JavNewsCategory
import app.echo.core.model.jav.JavNewsItem
import app.echo.core.model.jav.JavNewsPost
import app.echo.core.model.jav.JavSource
import app.echo.source.javdatabase.JavdatabaseConstants.MULTI_CAST_TITLE
import app.echo.source.javdatabase.JavdatabaseConstants.SOLO_GENRE
import app.echo.source.javdatabase.JavdatabaseConstants.path
import app.echo.source.javdatabase.JavdatabaseConstants.siteValue
import okhttp3.OkHttpClient
import java.net.URLEncoder

/**
 * javdatabase.com as a JAV source (`javdatabase.extension.ts`): builds the site's addresses and parses what comes back.
 * Slugs are checked here, as the Node controller checks them, before they go into an address.
 */
public class JavdatabaseSource(
    http: OkHttpClient,
    times: JavdatabaseTimes = DEFAULT_TIMES,
    clock: Clock = Clock.System,
) : JavSource {
    private val client = JavdatabaseClient(
        EchoHttp.source(http, Limits.JAVDATABASE_CONNECT_TIMEOUT_MS, Limits.JAVDATABASE_RESPONSE_TIMEOUT_MS),
        times,
        clock,
    )

    override suspend fun movies(query: JavMovieQuery): JavMovieList =
        JavdatabaseParsers.parseMovieList(client.page(movieListAddress(query)), query.page)

    override suspend fun movie(kind: JavKind, slug: String): JavMovie {
        if (!SLUG.matches(slug)) throw SourceError.NotFound()
        return JavdatabaseParsers.parseMoviePage(client.page("/${kind.path}/$slug/"), kind, slug)
    }

    override suspend fun idols(query: JavIdolQuery): JavList<JavIdolCard> =
        JavdatabaseParsers.parseIdolList(client.page(idolListAddress(query)), query.page)

    override suspend fun searchIdols(q: String, page: Int): JavList<JavIdolCard> =
        JavdatabaseParsers.parseIdolList(client.page(searchAddress(q, "idols", page)), page)

    override suspend fun idol(slug: String, page: Int, solo: Boolean): JavIdol {
        if (!SLUG.matches(slug)) throw SourceError.NotFound()
        val idol = JavdatabaseParsers.parseIdolPage(client.page(idolAddress(slug, page, solo)), slug, page)
        if (!solo) {
            if (idol.photoFull == null && idol.movies.items.isEmpty()) throw SourceError.NotFound()
            return idol
        }
        // Filtered, an empty page only means she has no solo movies.
        return idol.copy(movies = idol.movies.copy(items = idol.movies.items.filterNot { MULTI_CAST_TITLE.containsMatchIn(it.title) }))
    }

    override suspend fun genres(): List<JavGenreGroup> =
        JavdatabaseParsers.parseGenresPage(client.page("/genres/")).ifEmpty {
            throw SourceError.Upstream(502, "Could not read the genres from javdatabase.com.")
        }

    override suspend fun news(category: JavNewsCategory?, page: Int): JavList<JavNewsItem> {
        val address = if (category == null) {
            "/blog/" + if (page > 1) "?paged=$page" else ""
        } else {
            "/category/${category.id}/" + pagePart(page)
        }
        return JavdatabaseParsers.parseNewsList(client.page(address), page)
    }

    override suspend fun newsPost(path: String): JavNewsPost {
        if (!NEWS_PATH.matches(path)) throw SourceError.NotFound()
        return JavdatabaseParsers.parseNewsPost(client.page("/$path/"), path)
    }

    public companion object {
        public val DEFAULT_TIMES: JavdatabaseTimes = JavdatabaseTimes(
            Limits.JAVDATABASE_REQUEST_GAP_MS, Limits.JAVDATABASE_LISTING_TTL_MS,
            Limits.JAVDATABASE_DETAIL_TTL_MS, Limits.JAVDATABASE_STATIC_TTL_MS,
        )

        /** The controller's slug rule: letters, digits, `-`, `_`, `.`, `%`. */
        public val SLUG: Regex = Regex("^[a-z0-9][a-z0-9%._-]{0,199}$", RegexOption.IGNORE_CASE)

        /** `2026/11/13/some-post`, as the controller takes it. */
        private val NEWS_PATH = Regex("^[0-9]{4}/[0-9]{2}/[0-9]{2}/[a-z0-9][a-z0-9%._-]{0,199}$", RegexOption.IGNORE_CASE)

        /** `page/N/` for page 2 on; nothing for page 1. */
        private fun pagePart(page: Int): String = if (page > 1) "page/$page/" else ""

        /** `URLSearchParams`: space as `+`. */
        private fun form(value: String): String = URLEncoder.encode(value, "UTF-8")

        private fun searchAddress(q: String, postType: String, page: Int): String =
            "/${pagePart(page)}?s=${form(q)}&post_type=${form(postType)}"

        /** The site address for a movie list query. */
        public fun movieListAddress(query: JavMovieQuery): String = when (query) {
            is JavMovieQuery.Search -> searchAddress(query.q, query.kind?.path ?: "movies,uncensored", query.page)
            is JavMovieQuery.All -> {
                val path = "/${query.kind.path}/${pagePart(query.page)}"
                query.sort.siteValue?.let { "$path?_sort_=$it" } ?: path
            }
            is JavMovieQuery.By -> {
                if (!SLUG.matches(query.slug)) throw SourceError.BadRequest("slug is not valid")
                "/${query.by.path}/${query.slug}/${pagePart(query.page)}"
            }
        }

        /** An idol's page; with [solo], filtered to her Featured Actress movies. */
        public fun idolAddress(slug: String, page: Int, solo: Boolean): String {
            val parts = buildList {
                if (solo) add("_genre=$SOLO_GENRE")
                if (page > 1) add("ipage=$page")
            }
            return "/idols/$slug/" + if (parts.isEmpty()) "" else "?" + parts.joinToString("&")
        }

        /**
         * The site address for an idol list query. Facets go in the order the controller reads them; values outside
         * each facet's list make the client refuse the address.
         */
        public fun idolListAddress(query: JavIdolQuery): String {
            val parts = mutableListOf<String>()
            for (facet in JavIdolFacet.entries) {
                val values = query.facets[facet].orEmpty()
                if (values.isNotEmpty()) parts += "_${facet.id}=${values.joinToString("%2C")}"
            }
            query.debutYear?.let { parts += "_debut_year=${it.first}.00%2C${it.last}.00" }
            query.sort.siteValue?.let { parts += "_sort_=$it" }
            val path = "/idols/${pagePart(query.page)}"
            return if (parts.isEmpty()) path else "$path?${parts.joinToString("&")}"
        }
    }
}
