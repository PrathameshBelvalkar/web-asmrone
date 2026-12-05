package app.echo.source.javdatabase

import app.echo.core.Clock
import app.echo.core.SourceError
import app.echo.core.model.EchoJson
import app.echo.core.model.jav.JavGenreGroup
import app.echo.core.model.jav.JavIdol
import app.echo.core.model.jav.JavIdolCard
import app.echo.core.model.jav.JavIdolFacet
import app.echo.core.model.jav.JavIdolQuery
import app.echo.core.model.jav.JavIdolSort
import app.echo.core.model.jav.JavKind
import app.echo.core.model.jav.JavList
import app.echo.core.model.jav.JavListBy
import app.echo.core.model.jav.JavMovie
import app.echo.core.model.jav.JavMovieCard
import app.echo.core.model.jav.JavMovieList
import app.echo.core.model.jav.JavMovieQuery
import app.echo.core.model.jav.JavMovieSort
import app.echo.core.model.jav.JavNewsItem
import app.echo.core.model.jav.JavNewsPost
import app.echo.core.model.jav.JavRankedEntry
import app.echo.core.model.jav.JavRef
import app.echo.core.model.jav.JavSample
import app.echo.core.rules.ContentRules
import app.echo.core.testing.Fixtures
import app.echo.core.testing.Goldens
import app.echo.core.testing.htmlResponse
import app.echo.core.testing.mockSitesClient
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Ported from tests/unit/javdatabase.test.ts, plus the parity goldens of the javdatabase fixtures.
class JavdatabaseTest {
    private fun fixture(name: String) = Fixtures.read("javdatabase", name)
    private val site = JavdatabaseClient.SITE

    // --- list parsers ---

    @Test
    fun `reads the movie list and drops the sponsored cards mixed into it`() {
        val list = JavdatabaseParsers.parseMovieList(fixture("movies-page-1.html"), 1)
        // 18 movies and 12 sponsored cards that link off-site.
        assertEquals(18, list.items.size)
        val first = list.items[0]
        assertEquals(
            JavMovieCard(
                "dori-1607", JavKind.CENSORED, "DORI-1607", first.title, "2026-12-20", false,
                "https://www.javdatabase.com/covers/thumb/h_/h_491dori01607ps.webp", JavRef("first-star", "First Star"),
            ),
            first,
        )
        assertTrue(first.title.startsWith("[Lucky Bag]"))
        // Two cards with blocked titles have their covers blanked in the fixture.
        assertTrue(list.items.mapNotNull { it.cover }.all { it.startsWith("$site/covers/thumb/") })
        assertEquals(26996, list.lastPage)
        assertTrue(list.hasMore)
        assertNull(list.heading)
    }

    @Test
    fun `reads uncensored cards, which have no DVD ID and covers on the studio host`() {
        val list = JavdatabaseParsers.parseMovieList(fixture("uncensored-page-1.html"), 1)
        assertEquals(20, list.items.size)
        val first = list.items[0]
        assertEquals(JavKind.UNCENSORED, first.kind)
        assertNull(first.dvdId)
        assertEquals("Time Fuck Bandits : Sandwich Anal Fuck – Caribbeancom – 2026-11-16", first.title)
        assertEquals("2026-11-16", first.releaseDate)
        assertEquals("https://en.caribbeancom.com/moviepages/111626-001/images/thum_sh.jpg", first.cover)
        assertEquals(JavRef("caribbeancom", "Caribbeancom"), first.studio)
    }

    @Test
    fun `names a genre or studio list from its heading`() {
        val genre = JavdatabaseParsers.parseMovieList(fixture("genre-creampie.html"), 1)
        assertEquals("Creampie", genre.heading)
        assertEquals(8636, genre.lastPage)
        val studio = JavdatabaseParsers.parseMovieList(fixture("studio-kawaii.html"), 1)
        assertEquals("kawaii", studio.heading)
        assertEquals(154, studio.lastPage)
        assertEquals(18, JavdatabaseParsers.parseMovieList(fixture("search-movies.html"), 1).items.size)
    }

    @Test
    fun `reads idol lists, filtered and searched`() {
        val idols = JavdatabaseParsers.parseIdolList(fixture("idols-page-1.html"), 1)
        assertEquals(18, idols.items.size)
        assertEquals(JavIdolCard("nagi-takanashi", "Nagi Takanashi", "$site/idolimages/thumb/nagi-takanashi.webp", 21), idols.items[0])
        assertEquals(2253, idols.lastPage)
        assertEquals(59, JavdatabaseParsers.parseIdolList(fixture("idols-cup-g.html"), 1).lastPage)
        assertEquals(18, JavdatabaseParsers.parseIdolList(fixture("search-idols.html"), 1).items.size)
    }

    // --- detail parsers ---

    @Test
    fun `reads a movie page - info, cast, samples, trailer and similar movies`() {
        val m = JavdatabaseParsers.parseMoviePage(fixture("movie-fns-206.html"), JavKind.CENSORED, "fns-206")
        assertEquals("FNS-206", m.dvdId)
        assertEquals("1fns00206", m.contentId)
        assertEquals("2026-09-03", m.releaseDate)
        assertEquals(124, m.runtimeMin)
        assertEquals(JavRef("faleno", "Faleno"), m.studio)
        assertNull(m.director)
        assertNull(m.series)
        assertEquals("https://www.javdatabase.com/covers/full/1f/1fns00206pl.webp", m.coverFull)
        assertTrue(Regex("^https://cc3001\\.dmm\\.co\\.jp/pv/.+/1fns00206mhb\\.mp4$").matches(m.trailer!!))
        assertEquals(listOf("cosplay", "cowgirl", "doggystyle", "featured-actress", "hi-def", "married-woman"), m.genres.map { it.slug })
        assertEquals(listOf(JavIdolCard("nene-yoshitaka", "Nene Yoshitaka", "$site/idolimages/thumb/nene-yoshitaka.webp", null)), m.idols)
        assertEquals(10, m.samples.size)
        assertEquals(
            JavSample(
                "https://pics.dmm.co.jp/digital/video/1fns00206/1fns00206-1.jpg",
                "https://pics.dmm.co.jp/digital/video/1fns00206/1fns00206jp-1.jpg",
            ),
            m.samples[0],
        )
        assertEquals(6, m.similar.size)
        assertTrue(m.similar.none { it.slug == "fns-206" })
    }

    @Test
    fun `reads an upcoming movie without a trailer`() {
        val m = JavdatabaseParsers.parseMoviePage(fixture("movie-savr-1268.html"), JavKind.CENSORED, "savr-1268")
        assertNull(m.trailer)
        assertEquals("2026-12-19", m.releaseDate)
        assertEquals(17, m.samples.size)
        assertEquals(listOf("aoi-aosaka"), m.idols.map { it.slug })
    }

    @Test
    fun `reads an uncensored movie page, whose info is a table`() {
        val m = JavdatabaseParsers.parseMoviePage(fixture("movie-uncensored.html"), JavKind.UNCENSORED, "x")
        assertNull(m.dvdId)
        assertEquals("Time Fuck Bandits : Sandwich Anal Fuck – Caribbeancom – 2026-11-16", m.title)
        assertEquals("2026-11-16", m.releaseDate)
        assertEquals(67, m.runtimeMin)
        assertEquals("caribbeancom", m.studio?.slug)
        assertEquals("https://en.caribbeancom.com/moviepages/111626-001/images/poster_en.jpg", m.coverFull)
        assertEquals("https://smovie.caribbeancom.com/sample/movies/111626-001/480p.mp4", m.trailer)
        assertEquals(11, m.genres.size)
        assertEquals(listOf("sanae-hosoda"), m.idols.map { it.slug })
        // Every "similar" card on this page is sponsored.
        assertEquals(emptyList(), m.similar)
    }

    @Test
    fun `reads an idol page - profile, movies with paging, and related idols`() {
        val idol = JavdatabaseParsers.parseIdolPage(fixture("idol-hikaru-nagi.html"), "hikaru-nagi", 1)
        assertEquals("Hikaru Nagi", idol.name)
        assertEquals("凪ひかる", idol.nameJapanese)
        assertEquals(listOf("Asuka Aka", "Shiose"), idol.altNames)
        assertEquals(29, idol.age)
        assertEquals("1997-04-06", idol.dob)
        assertEquals("2020-10-03", idol.debut)
        assertEquals(23, idol.debutAge)
        assertNull(idol.birthplace)
        assertEquals("A", idol.blood)
        assertEquals("105-59-88", idol.measurements)
        assertEquals("J", idol.cup)
        assertEquals(162, idol.heightCm)
        assertNull(idol.shoeSize)
        assertEquals(listOf("Long", "Medium"), idol.hairLength)
        assertEquals(listOf("Black", "Brown"), idol.hairColor)
        assertEquals(listOf("Twenties", "Big Tits", "Slim"), idol.tags)
        assertEquals(246, idol.censoredCount)
        assertEquals(0, idol.uncensoredCount)
        assertEquals("$site/idolimages/full/hikaru-nagi.webp", idol.photoFull)
        assertEquals("$site/idolimages/thumb/hikaru-nagi.webp", idol.photo)
        assertTrue(idol.bio!!.startsWith("Hikaru Nagi is a 29 year old JAV Idol."))
        assertEquals(18, idol.movies.items.size)
        assertEquals(14, idol.movies.lastPage)
        assertTrue(idol.related.isNotEmpty())
        assertTrue(idol.related.none { it.slug == "hikaru-nagi" })
    }

    @Test
    fun `reads an idol page filtered to her Featured Actress movies, with its paging`() {
        val idol = JavdatabaseParsers.parseIdolPage(fixture("idol-yua-mikami-featured.html"), "yua-mikami", 2)
        assertEquals("Yua Mikami", idol.name)
        assertEquals(18, idol.movies.items.size)
        assertEquals("SSIS-448", idol.movies.items[0].dvdId)
        assertEquals(2, idol.movies.page)
        assertEquals(7, idol.movies.lastPage)
        assertTrue(idol.movies.hasMore)
    }

    @Test
    fun `spots titles with a cast of several, and keeps her own best-of`() {
        listOf(
            "The Hottest Beauties: Handjob AV - 49 Women, 8 Hours, BEST",
            "S1 Omnibus 2026",
            "Harem Soapland With Three Idols",
            "Co-starring Aoi And Yua",
            "Lesbian Kiss Special",
        ).forEach { assertTrue(JavdatabaseConstants.MULTI_CAST_TITLE.containsMatchIn(it), it) }
        listOf(
            "Top Of AV Star. Yua Mikami's Debut, PREMIUM BEST. Latest 12 Titles",
            "Cohabitation LOVE STORY Yua Mikami",
            "Yua Mikami's last best AV work 12 hours",
        ).forEach { assertFalse(JavdatabaseConstants.MULTI_CAST_TITLE.containsMatchIn(it), it) }
    }

    @Test
    fun `reads the genre groups`() {
        val groups = JavdatabaseParsers.parseGenresPage(fixture("genres.html"))
        assertEquals(
            listOf(
                "Top Genres", "Theme", "Female Body Type", "Female Character/Costume", "Male Body Type", "Male Character",
                "Sex Acts", "Fetish", "Scenario", "Movie Features",
            ),
            groups.map { it.name },
        )
        assertEquals(JavRef("amateur", "Amateur"), groups[0].genres[0])
    }

    // --- news parsers ---

    @Test
    fun `reads the blog and a blog category`() {
        val blog = JavdatabaseParsers.parseNewsList(fixture("blog-page-1.html"), 1)
        assertEquals(10, blog.items.size)
        val first = blog.items[0]
        assertEquals("2026/11/13/top-jav-movies-2026-week-45-5th-11th-november-2026", first.path)
        assertEquals("$site/2026/11/13/top-jav-movies-2026-week-45-5th-11th-november-2026/", first.url)
        assertEquals("Top JAV Movies – 2026 – Week 45 (5th – 11th November 2026)", first.title)
        assertEquals("2026-11-13", first.date)
        assertEquals(listOf(JavRef("top-jav-movies", "Top JAV Movies")), first.categories)
        assertTrue(Regex("^The kawaii studio’s 20th Anniversary.*…$").matches(first.summary), first.summary)
        assertEquals("$site/wp-content/uploads/2026/11/CAWB-056-450x236.jpg", first.image)
        assertEquals(26, blog.lastPage)
        val debuts = JavdatabaseParsers.parseNewsList(fixture("category-new-jav-debuts.html"), 1)
        assertEquals(6, debuts.lastPage)
        assertTrue(debuts.hasMore)
    }

    @Test
    fun `reads the ranked lists of the weekly posts`() {
        val top = JavdatabaseParsers.parseNewsPost(fixture("post-top-movies.html"), "2026/11/13/top")
        assertEquals("Top JAV Movies – 2026 – Week 45 (5th – 11th November 2026)", top.title)
        assertTrue(top.intro.startsWith("The kawaii studio’s 20th Anniversary Special movie, CAWB-056"))
        assertEquals(25, top.ranked.size)
        val first = top.ranked[0] as JavRankedEntry.Movie
        assertEquals(1, first.rank)
        assertEquals("cawb-056", first.movie.slug)
        assertEquals("CAWB-056", first.movie.dvdId)
        assertEquals("kawaii", first.movie.studio?.slug)
        assertTrue("/covers/thumb/" in first.movie.cover!!)
        val debuts = JavdatabaseParsers.parseNewsPost(fixture("post-new-debuts.html"), "2026/11/13/new")
        assertEquals(8, debuts.ranked.size)
        assertEquals(
            JavRankedEntry.Idol(1, JavIdolCard("nagi-takanashi", "Nagi Takanashi", "$site/idolimages/thumb/nagi-takanashi.webp", 21)),
            debuts.ranked[0],
        )
    }

    @Test
    fun `reads post addresses`() {
        assertEquals("2026/11/13/some-post", JavdatabaseParsers.newsPathOf("$site/2026/11/13/some-post/"))
        assertNull(JavdatabaseParsers.newsPathOf("$site/blog/"))
        assertNull(JavdatabaseParsers.newsPathOf("https://evil.example/2026/11/13/x/"))
    }

    @Test
    fun `parsers match the TypeScript goldens`() {
        fun <T> check(fixture: String, parser: String, serializer: KSerializer<T>, value: T) =
            Goldens.assertMatches("javdatabase", fixture, parser, EchoJson.encodeToJsonElement(serializer, value))
        listOf("movies-page-1.html", "uncensored-page-1.html", "genre-creampie.html", "studio-kawaii.html", "search-movies.html").forEach {
            check(it, "parseMovieList", JavMovieList.serializer(), JavdatabaseParsers.parseMovieList(fixture(it), 1))
        }
        val idols = JavList.serializer(JavIdolCard.serializer())
        listOf("idols-page-1.html", "idols-cup-g.html", "search-idols.html").forEach {
            check(it, "parseIdolList", idols, JavdatabaseParsers.parseIdolList(fixture(it), 1))
        }
        // The arguments are the ones tests/helpers/goldens.ts passes.
        listOf(
            Triple("movie-fns-206.html", JavKind.CENSORED, "fns-206"),
            Triple("movie-savr-1268.html", JavKind.CENSORED, "savr-1268"),
            Triple("movie-uncensored.html", JavKind.UNCENSORED, "x"),
        ).forEach { (file, kind, slug) ->
            check(file, "parseMoviePage", JavMovie.serializer(), JavdatabaseParsers.parseMoviePage(fixture(file), kind, slug))
        }
        check("idol-hikaru-nagi.html", "parseIdolPage", JavIdol.serializer(), JavdatabaseParsers.parseIdolPage(fixture("idol-hikaru-nagi.html"), "hikaru-nagi", 1))
        check(
            "idol-yua-mikami-featured.html", "parseIdolPage", JavIdol.serializer(),
            JavdatabaseParsers.parseIdolPage(fixture("idol-yua-mikami-featured.html"), "yua-mikami", 2),
        )
        check("genres.html", "parseGenresPage", ListSerializer(JavGenreGroup.serializer()), JavdatabaseParsers.parseGenresPage(fixture("genres.html")))
        val news = JavList.serializer(JavNewsItem.serializer())
        listOf("blog-page-1.html", "category-new-jav-debuts.html").forEach {
            check(it, "parseNewsList", news, JavdatabaseParsers.parseNewsList(fixture(it), 1))
        }
        listOf(
            "post-top-movies.html" to "2026/11/13/top",
            "post-new-debuts.html" to "2026/11/13/new",
        ).forEach { (file, path) ->
            check(file, "parseNewsPost", JavNewsPost.serializer(), JavdatabaseParsers.parseNewsPost(fixture(file), path))
        }
    }

    // --- addresses ---

    private fun ok(path: String) = JavdatabaseClient.isAllowedAddress(site.toHttpUrl().resolve(path)!!)

    @Test
    fun `requests only catalogue pages`() {
        listOf(
            "/movies/", "/movies/page/2/?_sort_=top_rated", "/uncensored/some-title-2026-11-16/", "/genres/",
            "/genres/creampie/page/3/", "/studios/kawaii/", "/idols/hikaru-nagi/?ipage=2",
            "/idols/yua-mikami/?_genre=featured-actress&ipage=2",
            "/idols/page/2/?_cup_size=d%2Ce&_age_group=twenties&_sort_=most_favorited",
            "/idols/?_debut_year=2024.00%2C2026.00", "/?s=aoi&post_type=idols",
            "/page/2/?s=aoi&post_type=movies%2Cuncensored", "/blog/?paged=3", "/category/new-jav-debuts/page/2/",
            "/2026/11/13/top-jav-movies-2026-week-45/",
        ).forEach { assertTrue(ok(it), it) }
    }

    @Test
    fun `refuses everything else, including the loli idol filter`() {
        listOf(
            "/", "/wp-json/wp/v2/posts", "/wp-admin/admin-ajax.php", "/login/", "/favorites/", "/idols/?_body_type=loli",
            "/idols/?_body_type=slim%2Cloli", "/movies/?_cup_size=d", "/idols/yua-mikami/?_genre=creampie",
            "/idols/?_genre=featured-actress", "/movies/?_sort_=random",
        ).forEach { assertFalse(ok(it), it) }
        // OkHttp folds `..` away when it resolves, so the raw form is checked as Node sees it.
        assertFalse(JavdatabaseClient.isAllowedAddress("https://www.javdatabase.com/genres/%2E%2E/login/".toHttpUrl()))
        assertFalse(JavdatabaseClient.isAllowedAddress("https://evil.example/movies/".toHttpUrl()))
    }

    @Test
    fun `builds list addresses`() {
        assertEquals("/movies/", JavdatabaseSource.movieListAddress(JavMovieQuery.All(JavKind.CENSORED, JavMovieSort.RELEASE, 1)))
        assertEquals(
            "/uncensored/page/3/?_sort_=top_rated",
            JavdatabaseSource.movieListAddress(JavMovieQuery.All(JavKind.UNCENSORED, JavMovieSort.TOP_RATED, 3)),
        )
        assertEquals("/genres/creampie/page/2/", JavdatabaseSource.movieListAddress(JavMovieQuery.By(JavListBy.GENRE, "creampie", 2)))
        assertEquals(
            "/page/2/?s=aoi&post_type=movies%2Cuncensored",
            JavdatabaseSource.movieListAddress(JavMovieQuery.Search("aoi", null, 2)),
        )
        assertEquals(
            "/idols/page/2/?_cup_size=d%2Ce&_debut_year=2024.00%2C2026.00&_sort_=most_favorited",
            JavdatabaseSource.idolListAddress(JavIdolQuery(JavIdolSort.MOST_FAVORITED, mapOf(JavIdolFacet.CUP_SIZE to listOf("d", "e")), 2024..2026, 2)),
        )
        assertEquals("/idols/", JavdatabaseSource.idolListAddress(JavIdolQuery(JavIdolSort.DEBUT, emptyMap(), null, 1)))
        assertEquals("/idols/yua-mikami/", JavdatabaseSource.idolAddress("yua-mikami", 1, false))
        assertEquals("/idols/yua-mikami/?ipage=2", JavdatabaseSource.idolAddress("yua-mikami", 2, false))
        assertEquals("/idols/yua-mikami/?_genre=featured-actress", JavdatabaseSource.idolAddress("yua-mikami", 1, true))
        assertEquals("/idols/yua-mikami/?_genre=featured-actress&ipage=3", JavdatabaseSource.idolAddress("yua-mikami", 3, true))
        assertEquals("/?s=aoi&post_type=uncensored", JavdatabaseSource.movieListAddress(JavMovieQuery.Search("aoi", JavKind.UNCENSORED, 1)))
        listOf(
            JavdatabaseSource.movieListAddress(JavMovieQuery.Search("aoi", null, 2)),
            JavdatabaseSource.idolListAddress(
                JavIdolQuery(JavIdolSort.NAME, mapOf(JavIdolFacet.BODY_TYPE to listOf("slim"), JavIdolFacet.HAIR_COLOR to listOf("black")), null, 1),
            ),
        ).forEach { assertTrue(ok(it), it) }
        assertFailsWith<SourceError.BadRequest> { JavdatabaseSource.movieListAddress(JavMovieQuery.By(JavListBy.GENRE, "a/b", 1)) }
    }

    // --- JAV title rules ---

    @Test
    fun `blocks school roles and children, and leaves adult titles alone`() {
        val r = ContentRules.BLOCKED_JAV_TITLE
        listOf("Schoolgirl After Class", "Wearing a School Uniform", "Sailor Uniform Special", "A JK Story", "女子校生の放課後")
            .forEach { assertTrue(r.containsMatchIn(it), it) }
        listOf("Office Lady Overtime", "Female Teacher at the Hot Spring").forEach { assertFalse(r.containsMatchIn(it), it) }
    }

    // --- client ---

    private val server = MockWebServer()
    private var now = 0L
    private val requests = mutableListOf<RecordedRequest>()

    @BeforeEach fun start() = server.start()
    @AfterEach fun stop() = server.close()

    private fun TestScope.client(gapMs: Long = 0) =
        JavdatabaseClient(mockSitesClient(server), JavdatabaseTimes(gapMs, 60_000, 60_000, 60_000), Clock { now + testScheduler.currentTime })

    private fun answer(route: (String) -> MockResponse?) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")
                return route(path) ?: MockResponse(code = 599, body = "unexpected $path")
            }
        }
    }

    @Test
    fun `backs off after a bot check and never retries through it`() = runTest {
        answer { MockResponse(code = 403, body = "<title>Just a moment...</title>") }
        val client = client()
        assertFailsWith<SourceError.Busy> { client.page("/movies/") }
        val paused = assertFailsWith<SourceError.Busy> { client.page("/movies/") }
        assertTrue("limiting" in paused.message!!)
        assertEquals(1, requests.size) // paused: no request is made
        now += 16 * 60_000
        answer { htmlResponse("<html></html>") }
        assertEquals("<html></html>", client.page("/movies/"))
        assertEquals("<html></html>", client.page("/movies/")) // cached
        assertEquals(2, requests.size)
        assertEquals("EchoASMR/1.0", requests[1].headers["User-Agent"])
    }

    @Test
    fun `doesn't treat Cloudflare's background script on a normal page as a block`() = runTest {
        val page = fixture("movie-savr-1268.html")
            .replace("</body>", "<script src=\"/cdn-cgi/challenge-platform/scripts/jsd/main.js\"></script></body>")
        answer { if (it == "/movies/savr-1268/") htmlResponse(page) else null }
        assertTrue("challenge-platform" in client().page("/movies/savr-1268/"))
    }

    @Test
    fun `backs off on a challenge answered with status 200`() = runTest {
        answer { MockResponse(code = 200, headers = headersOf("cf-mitigated", "challenge"), body = "<html></html>") }
        assertFailsWith<SourceError.Busy> { client().page("/genres/") }
    }

    @Test
    fun `refuses addresses outside the allow-list before any request`() = runTest {
        val e = assertFailsWith<SourceError.BadRequest> { client().page("/wp-json/") }
        assertTrue("not part of the catalogue" in e.message!!)
        assertEquals(0, requests.size)
    }

    @Test
    fun `keeps pages a second apart and a detail page longer than a list`() = runTest {
        val paths = mutableListOf<String>()
        answer { paths += it; htmlResponse("<html></html>") }
        val client = JavdatabaseClient(mockSitesClient(server), JavdatabaseTimes(1_000, 10_000, 60_000, 60_000), Clock { testScheduler.currentTime })
        client.page("/movies/")
        client.page("/movies/fns-206/")
        assertEquals(1_000, testScheduler.currentTime)
        kotlinx.coroutines.delay(20_000)
        client.page("/movies/") // stale: asked again
        client.page("/movies/fns-206/") // still fresh
        assertEquals(listOf("/movies/", "/movies/fns-206/", "/movies/"), paths)
    }

    // --- source ---

    @Test
    fun `serves only the movies where the idol is alone, and says when an idol is missing`() = runTest {
        val page = fixture("idol-yua-mikami-featured.html")
            .replace("Cohabitation LOVE STORY Yua Mikami", "Cohabitation LOVE STORY With 3 Women")
        answer {
            when (it) {
                "/idols/yua-mikami/?_genre=featured-actress&ipage=2" -> htmlResponse(page)
                "/idols/nobody/" -> htmlResponse("<html><main></main></html>")
                else -> null
            }
        }
        val source = JavdatabaseSource(mockSitesClient(server), JavdatabaseTimes(0, 60_000, 60_000, 60_000), Clock { testScheduler.currentTime })
        val idol = source.idol("yua-mikami", 2, solo = true)
        assertEquals(17, idol.movies.items.size)
        assertEquals("SSIS-419", idol.movies.items[0].dvdId)
        assertFailsWith<SourceError.NotFound> { source.idol("nobody", 1) }
        assertFailsWith<SourceError.NotFound> { source.movie(JavKind.CENSORED, "../x") }
        assertNotNull(idol.photoFull)
    }
}
