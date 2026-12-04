package app.echo.services

import app.echo.core.Clock
import app.echo.core.SourceError
import app.echo.core.model.jav.JavIdolFacet
import app.echo.core.model.jav.JavIdolQuery
import app.echo.core.model.jav.JavIdolSort
import app.echo.core.model.jav.JavKind
import app.echo.core.model.jav.JavListBy
import app.echo.core.model.jav.JavMovieQuery
import app.echo.core.model.jav.JavMovieSort
import app.echo.core.model.jav.JavNewsCategory
import app.echo.core.model.jav.JavRankedEntry
import app.echo.core.testing.Fixtures
import app.echo.core.testing.htmlResponse
import app.echo.core.testing.mockSitesClient
import app.echo.source.javdatabase.JavdatabaseSource
import app.echo.source.javdatabase.JavdatabaseTimes
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Ported from tests/integration/jav.test.ts (the service part; the phone has no HTTP layer or image proxy).
class JavServiceTest {
    private val server = MockWebServer()
    private val asked = mutableListOf<String>()
    private var route: (String) -> MockResponse? = { null }
    private lateinit var service: JavService

    @BeforeEach fun start() {
        server.start()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")
                asked += path
                return route(path) ?: MockResponse(code = 599, body = "unexpected $path")
            }
        }
        service = JavService(JavdatabaseSource(mockSitesClient(server), JavdatabaseTimes(0, 60_000, 60_000, 60_000)), clock = Clock { NOW })
    }

    @AfterEach fun stop() = server.close()

    private fun fixture(name: String) = Fixtures.read("javdatabase", name)
    private fun pages(vararg map: Pair<String, String>) {
        val m = map.toMap()
        route = { m[it]?.let(::htmlResponse) }
    }

    private data class Card(val slug: String, val date: String, val title: String? = null)

    /** A movie list page with one card per entry, a sponsored card, and paging up to [last]. */
    private fun moviesPage(cards: List<Card>, page: Int = 1, last: Int = 1): String {
        val items = cards.joinToString("") { (slug, date, title) ->
            """<div class="col-4"><div class="card h-100 borderlesscard"><div class="card-body">
            <p class="display-6 pcard"><a href="$SITE/movies/$slug/" class="cut-text">${slug.uppercase()}</a></p>
            <div class="movie-cover-thumb"><a href="$SITE/movies/$slug/"><img src="$SITE/covers/thumb/xx/${slug}ps.webp"></a></div>
            <div class="mt-auto"><a href="$SITE/movies/$slug/" class="cut-text">${title ?: "Movie $slug"}</a> $date</div>
            <span class="btn"><a href="$SITE/studios/s1/" rel="tag">Studio One</a></span></div></div></div>"""
        }
        val ad = """<div class="card"><p class="display-6 pcard"><a href="https://ads.example/x" rel="sponsored">Ad</a></p><div class="movie-cover-thumb"><img src="https://ads.example/x.jpg"></div></div>"""
        val paging = if (page < last) {
            """<ul class="pagination"><li><a href="$SITE/movies/page/${page + 1}/">${page + 1}</a></li><li><a href="$SITE/movies/page/$last/">»</a></li></ul>"""
        } else {
            ""
        }
        return "<html><body><main>$paging<div class=\"row\">$ad$items</div></main></body></html>"
    }

    /** A movie page with the given genres and title. */
    private fun moviePage(slug: String, title: String, genres: List<String>, trailer: String = ""): String {
        val links = genres.joinToString(" ") { "<span><a href=\"$SITE/genres/$it/\" rel=\"tag\">$it</a></span>" }
        return """<html><body><main><h1>${slug.uppercase()} - $title</h1>
            <div id="poster-container"><img src="$SITE/covers/full/xx/${slug}pl.webp"></div>
            <video id="jav-player"><source src="$trailer" type="video/mp4"/></video>
            <p class="mb-1"><b>Title: </b>$title</p>
            <p class="mb-1"><b>DVD ID: </b>${slug.uppercase()}</p>
            <p class="mb-1"><b>Release Date: </b>2026-10-01</p>
            <p class="mb-1"><b>Genre(s): </b>$links</p>
            <div class="image-gallery-section"><a data-image-src="https://pics.dmm.co.jp/digital/video/$slug/${slug}jp-1.jpg"><img src="https://pics.dmm.co.jp/digital/video/$slug/$slug-1.jpg"></a></div>
            </main></body></html>"""
    }

    @Test
    fun `lists movies without the sponsored cards, and marks upcoming ones`() = runTest {
        pages("/movies/" to fixture("movies-page-1.html"), "/uncensored/page/2/?_sort_=top_rated" to fixture("uncensored-page-1.html"))
        val list = service.movies(JavMovieQuery.All(JavKind.CENSORED, JavMovieSort.RELEASE, 1))
        // 18 movies on the page; two have blocked titles (blanked in the fixture).
        assertEquals(16, list.items.size)
        assertEquals("dori-1607", list.items[0].slug)
        assertEquals("2026-12-20", list.items[0].releaseDate)
        assertTrue(list.items[0].upcoming)
        assertEquals(null, list.heading)
        assertEquals(26996, list.lastPage)
        assertTrue(list.hasMore)

        val unc = service.movies(JavMovieQuery.All(JavKind.UNCENSORED, JavMovieSort.TOP_RATED, 2))
        assertEquals(JavKind.UNCENSORED, unc.items[0].kind)
        assertEquals(null, unc.items[0].dvdId)
        assertFalse(unc.items[0].upcoming)
    }

    @Test
    fun `finds where released movies start, and pages Latest forwards and Upcoming backwards from there`() = runTest {
        // Pages 1–8 hold only announced movies, page 9 both, page 10 on only released ones.
        fun cardsOf(n: Int): List<Card> = when {
            n < 9 -> listOf(Card("f${n}a", "2027-01-%02d".format(30 - n)), Card("f${n}b", "2027-01-%02d".format(29 - n)))
            n == 9 -> listOf(Card("f9a", "2026-11-20"), Card("f9b", "2026-11-17"), Card("r9a", "2026-11-16"), Card("r9b", "2026-11-10"))
            else -> listOf(Card("r${n}a", "2026-10-01"), Card("r${n}b", "2026-09-30"))
        }
        route = { path ->
            if (path.startsWith("/movies/")) {
                val n = Regex("page/(\\d+)/").find(path)?.groupValues?.get(1)?.toInt() ?: 1
                htmlResponse(moviesPage(cardsOf(n), n, 100))
            } else {
                null
            }
        }
        val latest = service.latest(JavKind.CENSORED, 1)
        assertEquals(listOf("r9a", "r9b"), latest.items.map { it.slug })
        assertEquals(1, latest.page)
        assertEquals(92, latest.lastPage)
        assertTrue(latest.hasMore)
        // Doubling 1, 2, 4, 8, 16, then halving the gap: 12, 10, 9.
        assertEquals(listOf("/movies/") + listOf(2, 4, 8, 16, 12, 10, 9).map { "/movies/page/$it/" }, asked)

        assertEquals(listOf("r10a", "r10b"), service.latest(JavKind.CENSORED, 2).items.map { it.slug })

        val upcoming = service.upcoming(JavKind.CENSORED, 1)
        assertEquals(listOf("f9b", "f9a"), upcoming.items.map { it.slug })
        assertTrue(upcoming.items.all { it.upcoming })
        assertEquals(9, upcoming.lastPage)
        assertTrue(upcoming.hasMore)
        assertEquals(listOf("f8b", "f8a"), service.upcoming(JavKind.CENSORED, 2).items.map { it.slug })
        val end = service.upcoming(JavKind.CENSORED, 10)
        assertEquals(emptyList(), end.items)
        assertFalse(end.hasMore)
        // The start page is remembered: no new scan.
        assertEquals(1, asked.count { it == "/movies/page/16/" })
    }

    @Test
    fun `callers asking at once share one boundary scan`() = runTest {
        route = { if (it.startsWith("/movies/")) htmlResponse(moviesPage(listOf(Card("r1", "2026-10-01")))) else null }
        listOf(async { service.latest(JavKind.CENSORED, 1) }, async { service.latest(JavKind.CENSORED, 1) }).awaitAll()
        assertEquals(listOf("/movies/"), asked)
    }

    @Test
    fun `serves a movie with its trailer`() = runTest {
        val trailer = "https://cc3001.dmm.co.jp/pv/abc/savr01268mhb.mp4"
        pages("/movies/abc-1/" to moviePage("abc-1", "Office Lady Overtime", listOf("drama"), trailer))
        val m = service.movie(JavKind.CENSORED, "abc-1")
        assertEquals("ABC-1", m.dvdId)
        assertEquals(trailer, m.trailer)
        assertFalse(m.upcoming)
        assertEquals("drama", m.genres.single().slug)
        assertEquals("https://pics.dmm.co.jp/digital/video/abc-1/abc-1jp-1.jpg", m.samples[0].full)
    }

    @Test
    fun `serves a real movie page`() = runTest {
        pages("/movies/savr-1268/" to fixture("movie-savr-1268.html"))
        val m = service.movie(JavKind.CENSORED, "savr-1268")
        assertEquals("SAVR-1268", m.dvdId)
        assertTrue(m.upcoming)
        assertEquals(null, m.trailer)
        assertEquals(82, m.runtimeMin)
        assertEquals(17, m.samples.size)
        assertEquals("aoi-aosaka", m.idols[0].slug)
    }

    @Test
    fun `refuses a movie with a blocked genre or title (451), then drops it from lists too`() = runTest {
        pages(
            "/movies/abc-2/" to moviePage("abc-2", "After Class", listOf("drama", "schoolgirl")),
            // A real page whose title names a school uniform.
            "/movies/fns-206/" to fixture("movie-fns-206.html"),
            "/genres/drama/" to moviesPage(
                listOf(
                    Card("abc-1", "2026-10-01"), Card("abc-2", "2026-10-01"), Card("abc-3", "2026-10-01", "Sailor Uniform Club"),
                    Card("abc-4", "2026-10-01", "Middle School Reunion"), Card("abc-5", "2026-10-01", "Hot Spring Trip"),
                ),
            ),
        )
        assertFailsWith<SourceError.Blocked> { service.movie(JavKind.CENSORED, "abc-2") }
        assertFailsWith<SourceError.Blocked> { service.movie(JavKind.CENSORED, "fns-206") }
        // Remembered: refused again without asking the site.
        val before = asked.size
        assertFailsWith<SourceError.Blocked> { service.movie(JavKind.CENSORED, "abc-2") }
        assertEquals(before, asked.size)
        val list = service.movies(JavMovieQuery.By(JavListBy.GENRE, "drama", 1))
        assertEquals(listOf("abc-1", "abc-5"), list.items.map { it.slug })
    }

    @Test
    fun `returns nothing for blocked genres and searches, without asking the site`() = runTest {
        for (genre in listOf("schoolgirl", "sailor-uniform", "shotacon")) {
            assertFailsWith<SourceError.Blocked> { service.movies(JavMovieQuery.By(JavListBy.GENRE, genre, 1)) }
        }
        for (q in listOf("schoolgirl", "School Uniform", "loli", "school")) {
            assertEquals(emptyList(), service.movies(JavMovieQuery.Search(q, null, 1)).items)
        }
        assertEquals(emptyList(), service.searchIdols("loli", 1).items)
        assertEquals(emptyList(), asked)
        // A facet value outside the site's list is refused before any request (Node: 400).
        assertFailsWith<SourceError.BadRequest> {
            service.idols(JavIdolQuery(JavIdolSort.DEBUT, mapOf(JavIdolFacet.BODY_TYPE to listOf("slim", "loli")), null, 1))
        }
        assertEquals(emptyList(), asked)
    }

    @Test
    fun `leaves blocked genres out of the genre groups`() = runTest {
        pages("/genres/" to fixture("genres.html"))
        val slugs = service.genres().flatMap { g -> g.genres.map { it.slug } }
        assertTrue("creampie" in slugs)
        for (blocked in listOf("schoolgirl", "school", "school-uniform", "school-swimsuits", "sailor-uniform", "shotacon")) {
            assertFalse(blocked in slugs, blocked)
        }
    }

    @Test
    fun `filters and sorts idols, and opens an idol page by page`() = runTest {
        pages(
            "/idols/page/2/?_age_group=twenties&_cup_size=g&_sort_=most_favorited" to fixture("idols-cup-g.html"),
            "/idols/hikaru-nagi/?ipage=2" to fixture("idol-hikaru-nagi.html"),
        )
        val list = service.idols(
            JavIdolQuery(JavIdolSort.MOST_FAVORITED, mapOf(JavIdolFacet.CUP_SIZE to listOf("g"), JavIdolFacet.AGE_GROUP to listOf("twenties")), null, 2),
        )
        assertEquals("eimi-fukada", list.items[0].slug)
        assertEquals("Eimi Fukada", list.items[0].name)
        val idol = service.idol("hikaru-nagi", 2)
        assertEquals("Hikaru Nagi", idol.name)
        assertEquals("J", idol.cup)
        assertEquals(246, idol.censoredCount)
        assertTrue(idol.movies.items.isNotEmpty())
    }

    @Test
    fun `serves the news and a weekly post`() = runTest {
        val path = "2026/11/13/new-jav-idol-debuts-2026-week-45-5th-11th-november-2026"
        pages(
            "/blog/?paged=2" to fixture("blog-page-1.html"),
            "/category/new-jav-debuts/" to fixture("category-new-jav-debuts.html"),
            "/$path/" to fixture("post-new-debuts.html"),
        )
        assertEquals(10, service.news(null, 2).items.size)
        assertTrue(service.news(JavNewsCategory.NEW_JAV_DEBUTS, 1).items.isNotEmpty())
        val post = service.newsPost(path)
        assertEquals(8, post.ranked.size)
        assertEquals("nagi-takanashi", (post.ranked[0] as JavRankedEntry.Idol).idol.slug)
        assertFailsWith<SourceError.NotFound> { service.newsPost("2026/1/13/x") }
    }

    @Test
    fun `searches one kind of movie when asked`() = runTest {
        pages("/?s=aoi&post_type=uncensored" to fixture("search-movies.html"))
        assertTrue(service.movies(JavMovieQuery.Search("aoi", JavKind.UNCENSORED, 1)).items.isNotEmpty())
    }

    @Test
    fun `knows today's date in Japan`() {
        assertEquals("2026-11-16", service.today())
        // 23:30 UTC is already the next day in Japan.
        val late = JavService(JavdatabaseSource(mockSitesClient(server)), clock = Clock { Instant.parse("2026-11-16T23:30:00Z").toEpochMilli() })
        assertEquals("2026-11-17", late.today())
    }

    private companion object {
        const val SITE = "https://www.javdatabase.com"

        /** 2026-11-16 at noon in Japan. */
        val NOW: Long = Instant.parse("2026-11-16T03:00:00Z").toEpochMilli()
    }
}
