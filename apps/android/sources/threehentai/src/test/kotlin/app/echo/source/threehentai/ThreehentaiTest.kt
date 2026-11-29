package app.echo.source.threehentai

import app.echo.core.Clock
import app.echo.core.SourceError
import app.echo.core.model.EchoJson
import app.echo.core.model.manga.MangaGallery
import app.echo.core.model.manga.MangaIndex
import app.echo.core.model.manga.MangaIndexQuery
import app.echo.core.model.manga.MangaList
import app.echo.core.model.manga.MangaListQuery
import app.echo.core.model.manga.MangaSort
import app.echo.core.model.manga.MangaTag
import app.echo.core.model.manga.MangaTagKind
import app.echo.core.testing.Fixtures
import app.echo.core.testing.Goldens
import app.echo.core.testing.htmlResponse
import app.echo.core.testing.mockSitesClient
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.KSerializer
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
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

// Ported from tests/unit/threehentai.test.ts, plus the parity goldens of the threehentai fixtures.
class ThreehentaiTest {
    private fun fixture(name: String) = Fixtures.read("threehentai", name)
    private val site = ThreehentaiClient.SITE

    // --- parsers ---

    @Test
    fun `reads the newest list on Browse, not the popular strip above it`() {
        val list = ThreehentaiParsers.parseListing(fixture("browse-page-1.html"), 1)
        assertEquals(24, list.items.size) // 5 popular cards, then 24 newest
        val first = list.items[0]
        assertEquals("699592", first.id)
        assertEquals("jpn", first.language)
        assertTrue(Regex("^https://3-hentai\\.xyz/\\d+/thumb\\.(webp|jpg)$").matches(first.cover))
        assertEquals(1.392, first.aspect!!, 0.005)
        assertEquals(listOf(9, 2, 17, 10197, 48626, 242, 544, 1642, 76017), first.tagIds)
        assertTrue(list.items.all { c -> c.coverFallbacks.all { it.startsWith("https://3-hentai.xyz/") } })
        assertEquals(26912, list.lastPage)
        assertTrue(list.hasMore)
        assertNull(list.tag)
    }

    @Test
    fun `reads tag and search lists, including the cards a content rule will drop`() {
        val tag = ThreehentaiParsers.parseListing(fixture("tag-yuri.html"), 1)
        assertEquals(25, tag.items.size)
        assertEquals(MangaTag(MangaTagKind.TAG, "yuri", "yuri", 36_000, null), tag.tag)
        assertTrue(tag.items.any { 4 in it.tagIds })
        val search = ThreehentaiParsers.parseListing(fixture("search-english.html"), 1)
        assertEquals(25, search.items.size)
        assertTrue(search.hasMore)
    }

    @Test
    fun `reads a whole gallery from the reader page JSON`() {
        val g = assertNotNull(ThreehentaiParsers.parseReaderPage(fixture("reader-699591-1.html")))
        assertEquals("699591", g.id)
        assertEquals(53, g.pages.size)
        assertEquals("https://3-hentai.xyz/4327126/1.webp", g.pages[0].url)
        assertEquals("https://3-hentai.xyz/4327126/1t.webp", g.pages[0].thumb)
        assertNotNull(g.pages[0].width)
        assertEquals("https://3-hentai.xyz/4327126/cover.webp", g.cover)
        assertEquals(
            listOf("cover.jpg", "thumb.webp", "thumb.jpg", "1t.webp", "1.webp").map { "https://3-hentai.xyz/4327126/$it" },
            g.coverFallbacks,
        )
        assertTrue(g.tags.any { it.kind == MangaTagKind.ARTIST && it.slug == "orita" && it.name == "orita" })
        assertTrue(g.tags.any { it.kind == MangaTagKind.CATEGORY && it.slug == "doujinshi" })
        assertTrue(g.tags.all { it.id != null })
        assertTrue(Regex("^\\d{4}-\\d{2}-\\d{2}T.*").matches(g.uploadedAt!!))
    }

    @Test
    fun `falls back to the info page when the reader JSON is missing`() {
        assertNull(ThreehentaiParsers.parseReaderPage("<html><script>var x = 1;</script></html>"))
        assertNull(ThreehentaiParsers.parseReaderPage("""<script>new N.reader({ gallery: {"id": 1, "media_id": "x", "title": {}, "images": {"pages": []}} })</script>"""))
        assertNull(ThreehentaiParsers.parseReaderPage("""<script>new N.reader({ gallery: {"id": 1, "broken": } })</script>"""))
        val g = assertNotNull(ThreehentaiParsers.parseGalleryPage(fixture("gallery-699591.html"), "699591"))
        assertEquals(53, g.pages.size)
        assertEquals("https://3-hentai.xyz/4327126/2.webp", g.pages[1].url)
        assertEquals(listOf("https://3-hentai.xyz/4327126/1t.webp", "https://3-hentai.xyz/4327126/1.webp"), g.coverFallbacks)
        assertTrue(
            g.tags.map { it.kind }.containsAll(
                listOf(MangaTagKind.TAG, MangaTagKind.ARTIST, MangaTagKind.PARODY, MangaTagKind.GROUP, MangaTagKind.LANGUAGE, MangaTagKind.CATEGORY),
            ),
        )
        assertTrue(Regex("^\\d{4}-.*").matches(g.uploadedAt!!))
    }

    @Test
    fun `braces and quotes inside titles don't end the gallery early`() {
        val html = """<script>var r = new N.reader({ media_url: 'x', gallery: {"id": 5, "media_id": "9", "title": {"english": "A } \" { B"},
            "images": {"pages": [{"t": "q"}], "cover": null}, "tags": []}, start_page: 1 });</script>"""
        val g = assertNotNull(ThreehentaiParsers.parseReaderPage(html))
        assertEquals("A } \" { B", g.title)
        assertEquals("https://3-hentai.xyz/9/1.jpg", g.pages[0].url) // an unknown type letter is jpg
        assertNull(g.uploadedAt)
    }

    @Test
    fun `reads an A-Z index page`() {
        val index = ThreehentaiParsers.parseIndexPage(fixture("tags-index.html"), 1)
        // 300 links, some listed twice (a popular block repeats them); each name appears once.
        assertEquals(290, index.items.size)
        assertEquals(290, index.items.map { it.slug }.toSet().size)
        assertEquals(MangaTag(MangaTagKind.TAG, "0-shift", "0 shift", 1, null), index.items[0])
        assertEquals(26, index.lastPage)
    }

    @Test
    fun `reads counts and tag links`() {
        assertEquals(21_000, ThreehentaiParsers.parseQty("21K"))
        assertEquals(1_200_000, ThreehentaiParsers.parseQty("1.2M"))
        assertEquals(7, ThreehentaiParsers.parseQty("7"))
        assertNull(ThreehentaiParsers.parseQty("x"))
        assertEquals(MangaTagKind.TAG to "big-breasts", ThreehentaiParsers.tagLinkOf("/tag/big-breasts/"))
        assertEquals(MangaTagKind.ARTIST to "orita", ThreehentaiParsers.tagLinkOf("/artist/orita/"))
        assertNull(ThreehentaiParsers.tagLinkOf("/d/1/"))
        assertNull(ThreehentaiParsers.tagLinkOf("https://evil.example/tag/x/"))
    }

    @Test
    fun `parsers match the TypeScript goldens`() {
        fun <T> check(fixture: String, parser: String, serializer: KSerializer<T>, value: T) =
            Goldens.assertMatches("threehentai", fixture, parser, EchoJson.encodeToJsonElement(serializer, value))
        listOf("browse-page-1.html", "tag-yuri.html", "search-english.html").forEach {
            check(it, "parseListing", MangaList.serializer(), ThreehentaiParsers.parseListing(fixture(it), 1))
        }
        check("reader-699591-1.html", "parseReaderPage", MangaGallery.serializer(), ThreehentaiParsers.parseReaderPage(fixture("reader-699591-1.html"))!!)
        check("gallery-699591.html", "parseGalleryPage", MangaGallery.serializer(), ThreehentaiParsers.parseGalleryPage(fixture("gallery-699591.html"), "699591")!!)
        check("tags-index.html", "parseIndexPage", MangaIndex.serializer(), ThreehentaiParsers.parseIndexPage(fixture("tags-index.html"), 1))
    }

    // --- addresses ---

    @Test
    fun `requests only catalogue pages`() {
        fun ok(path: String) = ThreehentaiClient.isAllowedAddress(site.toHttpUrl().resolve(path)!!)
        listOf(
            "/kai", "/kai?page=2&sort=popular", "/search/?q=tag%3Ayuri&page=3", "/d/699591/", "/d/699591/1/",
            "/tag/big-breasts/?sort=popular-7d", "/tags/?letter=%23&sort=popular",
        ).forEach { assertTrue(ok(it), it) }
        listOf("/api/autocomplete", "/login/", "/kai?q=x", "/kai?sort=random", "/tag/../login/", "/kai?page=").forEach { assertFalse(ok(it), it) }
        assertFalse(ThreehentaiClient.isAllowedAddress("https://evil.example/kai".toHttpUrl()))
        assertFalse(ThreehentaiClient.isAllowedAddress("http://3hentai.to/kai".toHttpUrl()))
    }

    @Test
    fun `builds list addresses`() {
        assertEquals("/kai", ThreehentaiSource.listAddress(MangaListQuery.Browse(MangaSort.NEW, 1)))
        assertEquals("/kai?sort=popular&page=2", ThreehentaiSource.listAddress(MangaListQuery.Browse(MangaSort.POPULAR, 2)))
        assertEquals("/search/?q=tag%3Ayuri", ThreehentaiSource.listAddress(MangaListQuery.Search("tag:yuri", 1)))
        assertEquals("/search/?q=big+b%26c", ThreehentaiSource.listAddress(MangaListQuery.Search("big b&c", 1)))
        assertEquals(
            "/artist/orita/?sort=popular-24h&page=3",
            ThreehentaiSource.listAddress(MangaListQuery.ByTag(MangaTagKind.ARTIST, "orita", MangaSort.DAY, 3)),
        )
        assertFailsWith<SourceError.BadRequest> { ThreehentaiSource.listAddress(MangaListQuery.ByTag(MangaTagKind.TAG, "a/b", MangaSort.NEW, 1)) }
    }

    // --- client and source ---

    private val server = MockWebServer()
    private var now = 0L
    private val requests = mutableListOf<RecordedRequest>()

    @BeforeEach fun start() = server.start()
    @AfterEach fun stop() = server.close()

    /** Waits use virtual time; [now] adds to it. */
    private fun TestScope.source(gapMs: Long = 0) =
        ThreehentaiSource(mockSitesClient(server), ThreehentaiTimes(gapMs, 60_000, 60_000, 60_000), Clock { now + testScheduler.currentTime })

    private fun answer(route: (String) -> MockResponse?) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")
                return route(path) ?: MockResponse(code = 599, body = "unexpected $path")
            }
        }
    }

    private val browse = MangaListQuery.Browse(MangaSort.NEW, 1)

    @Test
    fun `backs off after a bot check and never retries through it`() = runTest {
        answer { MockResponse(code = 503, body = "<title>Just a moment...</title>") }
        val source = source()
        assertFailsWith<SourceError.Busy> { source.list(browse) }
        assertFailsWith<SourceError.Busy> { source.list(browse) }
        assertEquals(1, requests.size) // paused: no request is made
        now += 16 * 60_000
        answer { htmlResponse(fixture("browse-page-1.html")) }
        assertEquals(24, source.list(browse).items.size)
        assertEquals(24, source.list(browse).items.size) // cached
        assertEquals(2, requests.size)
        assertEquals("EchoASMR/1.0", requests[1].headers["User-Agent"])
    }

    @Test
    fun `opens a gallery from its reader page, else from its info page, and says when it is missing`() = runTest {
        answer {
            when (it) {
                "/d/699591/1/" -> htmlResponse("<html>no data</html>")
                "/d/699591/" -> htmlResponse(fixture("gallery-699591.html"))
                "/d/5/1/" -> MockResponse(code = 404)
                "/d/6/1/", "/d/6/" -> htmlResponse("<html></html>")
                else -> null
            }
        }
        assertEquals(53, source().gallery("699591").pages.size)
        assertFailsWith<SourceError.NotFound> { source().gallery("5") }
        assertFailsWith<SourceError.Upstream> { source().gallery("6") }
        assertFailsWith<SourceError.NotFound> { source().gallery("abc") }
    }

    @Test
    fun `asks for an index page by letter and order, a second apart`() = runTest {
        val paths = mutableListOf<String>()
        answer { paths += it; htmlResponse(fixture("tags-index.html")) }
        val source = source(gapMs = 1_000)
        source.index(MangaIndexQuery(MangaTagKind.TAG, "#", MangaIndexQuery.Sort.POPULAR, 2))
        source.index(MangaIndexQuery(MangaTagKind.ARTIST, null, MangaIndexQuery.Sort.AZ, 1))
        assertEquals(listOf("/tags/?letter=%23&sort=popular&page=2", "/artists/"), paths)
        assertEquals(1_000, testScheduler.currentTime)
    }

    @Test
    fun `a saved cover has other addresses to try, down to the first page's thumbnail`() {
        val more = ThreehentaiMappers.savedCoverFallbacks("https://3-hentai.xyz/3690823/cover.webp")
        assertEquals("https://3-hentai.xyz/3690823/cover.jpg", more.first())
        assertTrue("https://3-hentai.xyz/3690823/1t.jpg" in more && "https://3-hentai.xyz/3690823/cover.webp" !in more)
        assertEquals(emptyList(), ThreehentaiMappers.savedCoverFallbacks("https://example.com/1/cover.webp"))
    }
}
