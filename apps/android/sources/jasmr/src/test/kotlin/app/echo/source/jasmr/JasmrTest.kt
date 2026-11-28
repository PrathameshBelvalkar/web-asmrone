package app.echo.source.jasmr

import app.echo.core.Clock
import app.echo.core.SourceError
import app.echo.core.model.EchoJson
import app.echo.core.model.music.Album
import app.echo.core.model.music.Playable
import app.echo.core.model.music.Shelf
import app.echo.core.model.music.SourceSettings
import app.echo.core.model.music.SourceType
import app.echo.core.model.music.StreamMedia
import app.echo.core.model.music.StreamSource
import app.echo.core.testing.Fixtures
import app.echo.core.testing.Goldens
import app.echo.core.testing.IcuCollation
import app.echo.core.testing.htmlResponse
import app.echo.core.testing.mockSitesClient
import app.echo.core.translation.GtxTranslator
import app.echo.core.translation.ListTranslator
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.JsonNull
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Ported from tests/unit/jasmr-parsers.test.ts, tests/unit/jasmr-client.test.ts and the source-level cases of
// tests/integration/jasmr.test.ts (the proxy cases have no phone counterpart: the player loads streams directly).
class JasmrTest {
    init {
        IcuCollation.install()
    }

    private fun fixture(name: String) = Fixtures.read("jasmr", name)

    // --- listing parser ---

    private val listing by lazy { JasmrParsers.parseListing(fixture("listing-page-2.html"), 2) }

    @Test
    fun `reads one card per post, with work id, title and cover`() {
        assertEquals(3, listing.cards.size)
        val first = listing.cards[0]
        assertEquals("151979", first.workId)
        assertTrue("二択回答式" in first.title)
        assertEquals("https://pic.weeabo0.xyz/RJ01746828_img_main.jpg", first.cover)
    }

    @Test
    fun `reads circle, RJ code, cast and date from the label line`() {
        val first = listing.cards[0]
        assertEquals("うさねまい", first.circle)
        assertEquals("RJ01746828", first.rjCode)
        assertEquals(listOf("Noah Hakogawa"), first.cv)
        assertEquals("2026-11-05", first.date)
    }

    @Test
    fun `reads categories with the slug that the circle page uses`() {
        val categories = listing.cards[0].categories
        assertEquals(listOf("NSFW", "Requested", "うさねまい"), categories.map { it.name })
        assertEquals("%e3%81%86%e3%81%95%e3%81%ad%e3%81%be%e3%81%84", categories[2].slug)
    }

    @Test
    fun `gives the next page number when a later page is linked, and null on the last page`() {
        assertEquals(3, listing.nextPage)
        assertNull(JasmrParsers.parseListing(fixture("listing-page-2.html"), 2476).nextPage)
    }

    // --- work parser ---

    private val post by lazy { JasmrParsers.parsePost(fixture("post-151994.html"), "151994") }

    @Test
    fun `reads title, circle, RJ code and cast`() {
        assertTrue("リリィプリンセス" in post.title)
        assertTrue("Japanese ASMR" !in post.title)
        assertEquals("ゆりしすたーず", post.circle)
        assertEquals("RJ01755181", post.rjCode)
        assertEquals(listOf("Kosuzu Momoka", "Gemiko Yamada", "飴屋ぺろり"), post.cv)
    }

    @Test
    fun `reads the cover, date, description and single HLS stream`() {
        assertEquals("https://pic.weeabo0.xyz/RJ01755181_img_main.jpg", post.cover)
        assertEquals("2026-11-05", post.date)
        assertTrue(post.description!!.startsWith("コンセプト"))
        assertEquals("https://v.weeab0o.xyz/RJ01755181.m3u8", post.streamUrl)
    }

    @Test
    fun `reads chapters in order with their start offsets in seconds`() {
        assertEquals(16, post.chapters.size)
        assertEquals(Chapter(0, "01 （EX1）ゆきの決意", 0.0), post.chapters[0])
        assertEquals(Chapter(2, "03 レズバトル開始", 544.0), post.chapters[2])
        assertEquals(post.chapters.indices.toList(), post.chapters.map { it.index })
    }

    @Test
    fun `keeps line breaks in a work description`() {
        val html = "<div itemprop=\"description\"><p>コンセプト<br>元・トップ嬢:雪姫</p><p>  VS   現役風俗嬢 </p><div>最後</div></div>"
        assertEquals("コンセプト\n元・トップ嬢:雪姫\nVS 現役風俗嬢\n最後", JasmrParsers.parsePost(html, "1").description)
    }

    // --- small helpers and index pages ---

    @Test
    fun `reads the work id from post URLs and splits the label`() {
        assertEquals("151994", JasmrParsers.workIdFromUrl("https://japaneseasmr.com/151994/"))
        assertNull(JasmrParsers.workIdFromUrl("https://japaneseasmr.com/category/futanari/"))
        assertEquals(Label("ゆりしすたーず", "RJ01755181"), JasmrParsers.parseLabel("[261031][ゆりしすたーず] 【KU100】作品 [RJ01755181]"))
    }

    private fun indexEntry(href: String, count: Int, name: String) =
        "<span class=\"tag-groups-tag\" style=\"font-size:12px\"><a href=\"$href\" title=\"($count)\" class=\"x\"><span class=\"tag-groups-label\" style=\"font-size:12px\">$name</span></a></span>"

    @Test
    fun `lists index entries most works first, keeping each path once with its highest count`() {
        val html = "<div>" +
            indexEntry("https://japaneseasmr.com/tag/wife/", 23, "wife") +
            indexEntry("https://japaneseasmr.com/tag/yuka-hinata/", 1233, "Yuka Hinata 【陽向葵ゅか】") +
            indexEntry("https://japaneseasmr.com/category/%e3%83%86%e3%82%b0/", 496, "テグ") +
            indexEntry("https://japaneseasmr.com/tag/wife/", 20, "wife") +
            indexEntry("https://otomekoe.moe/category/BL/", 999, "elsewhere") +
            "<span class=\"tag-groups-tag\"><a href=\"https://japaneseasmr.com/tag/no-count/\">no count</a></span></div>"
        assertEquals(
            listOf(
                TermEntry("/tag/yuka-hinata/", "Yuka Hinata 【陽向葵ゅか】", 1233),
                TermEntry("/category/%e3%83%86%e3%82%b0/", "テグ", 496),
                TermEntry("/tag/wife/", "wife", 23),
            ),
            JasmrParsers.parseTermIndex(html),
        )
    }

    @Test
    fun `reads the Featured Posts box - work ids and lazily loaded covers`() {
        val html = """<div class="widget widget_text clearfix"><p class="widget-title">Featured Posts</p><div class="textwidget">
          <p><a href="https://japaneseasmr.com/138259/"><img class="lazy" src="data:image/svg+xml,x" data-src="https://pic.weeabo0.xyz/RJ01473335_img_main.jpg" /></a></p>
          <p><a href="https://japaneseasmr.com/150849/"><img src="https://pic.weeabo0.xyz/other.jpg" /></a></p>
          <p><a href="https://japaneseasmr.com/138259/"><img data-src="https://pic.weeabo0.xyz/RJ01473335_img_main.jpg" /></a></p>
        </div></div>
        <div class="widget"><p class="widget-title">Something else</p><a href="https://japaneseasmr.com/1/">x</a></div>"""
        assertEquals(
            listOf(
                FeaturedWork("138259", "https://pic.weeabo0.xyz/RJ01473335_img_main.jpg", "RJ01473335"),
                FeaturedWork("150849", "https://pic.weeabo0.xyz/other.jpg", null),
            ),
            JasmrParsers.parseFeatured(html),
        )
        assertEquals(emptyList(), JasmrParsers.parseFeatured(fixture("listing-page-2.html")))
    }

    @Test
    fun `parsers match the TypeScript goldens`() {
        Goldens.assertMatches("jasmr", "listing-page-2.html", "parseListing", EchoJson.encodeToJsonElement(Listing.serializer(), listing))
        Goldens.assertMatches("jasmr", "listing-page-2.html", "parseFeatured", EchoJson.encodeToJsonElement(ListSerializer(FeaturedWork.serializer()), JasmrParsers.parseFeatured(fixture("listing-page-2.html"))))
        Goldens.assertMatches("jasmr", "post-151994.html", "parsePost", EchoJson.encodeToJsonElement(Post.serializer(), post))
    }

    // --- page client (jasmr-client.test.ts) ---

    private val server = MockWebServer()
    private val client by lazy { mockSitesClient(server) }

    @BeforeEach fun start() = server.start()

    @AfterEach fun stop() = server.close()

    private fun answer(route: (host: String, path: String, request: RecordedRequest) -> MockResponse?) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")
                val host = request.headers["X-Original-Host"].orEmpty()
                return route(host, path, request) ?: MockResponse(code = 599, body = "unexpected $host$path")
            }
        }
    }

    @Test
    fun `waits the crawl delay between two page requests`() = runTest {
        answer { _, path, _ -> htmlResponse(if (path == "/") "<html>home</html>" else "<html>page 2</html>") }
        val c = JasmrClient(client, crawlDelayMs = 10_000, cacheTtlMs = 60_000, Clock { testScheduler.currentTime })
        assertEquals("<html>home</html>", c.page("/"))
        assertEquals("<html>page 2</html>", c.page("/page/2/"))
        assertEquals(10_000L, testScheduler.currentTime)
    }

    @Test
    fun `serves a fresh copy from the cache, and fetches again after the cache time`() = runTest {
        var n = 0
        answer { _, _, _ -> htmlResponse("copy ${++n}") }
        var now = 0L
        val c = JasmrClient(client, crawlDelayMs = 0, cacheTtlMs = 1_000, Clock { now })
        assertEquals("copy 1", c.page("/151994/"))
        assertEquals("copy 1", c.page("/151994/"))
        now += 1_001
        assertEquals("copy 2", c.page("/151994/"))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `reports a Cloudflare bot check as a clear 503, other statuses as themselves`() = runTest {
        answer { _, path, _ ->
            if (path == "/check/") {
                htmlResponse("<html><title>Just a moment...</title><script src=\"/cdn-cgi/challenge-platform/h/b/x\"></script></html>", 403)
            } else {
                htmlResponse("oops", 500)
            }
        }
        val c = JasmrClient(client, 0, 60_000)
        val blocked = assertFailsWith<SourceError.Busy> { c.page("/check/") }
        assertEquals(503, blocked.status)
        assertTrue("bot check" in blocked.message!!)
        assertEquals(500, assertFailsWith<SourceError.Upstream> { c.page("/broken/") }.status)
    }

    // --- through the source (integration/jasmr.test.ts) ---

    private val referer = "https://japaneseasmr.com/"
    private val m3u8 = "https://v.weeab0o.xyz/RJ01755181.m3u8"

    private fun cvHtml() = indexEntry("https://japaneseasmr.com/tag/kaede-akino/", 1054, "Kaede Akino") +
        indexEntry("https://japaneseasmr.com/tag/yuka-hinata/", 1233, "Yuka Hinata")

    private fun tagsHtml() = indexEntry("https://japaneseasmr.com/tag/18%e7%a6%81/", 19975, "18禁") +
        indexEntry("https://japaneseasmr.com/tag/2023/", 5398, "2023") +
        indexEntry("https://japaneseasmr.com/tag/binaural/", 10154, "Binaural") +
        indexEntry("https://japaneseasmr.com/tag/whispering/", 4680, "Whispering")

    /** japaneseasmr.com, its stream host (Referer required) and Google translate ("EN:" + each line). */
    private fun mockSite() = answer { host, path, request ->
        when {
            host == "japaneseasmr.com" && path == "/" -> htmlResponse(fixture("listing-page-2.html"))
            host == "japaneseasmr.com" && path == "/151994/" -> htmlResponse(fixture("post-151994.html"))
            host == "japaneseasmr.com" && path == "/cv/" -> htmlResponse(cvHtml())
            // /circles/ shows a bot check, so that row is skipped.
            host == "japaneseasmr.com" && path == "/circles/" -> htmlResponse("<html>Just a moment... cdn-cgi/challenge-platform</html>", 403)
            host == "japaneseasmr.com" && path == "/tags/" -> htmlResponse(tagsHtml())
            host == "v.weeab0o.xyz" && path == "/RJ01755181.m3u8" && request.headers["Referer"] == referer ->
                MockResponse(body = "#EXTM3U\n#EXTINF:6000.0,\na.ts\n#EXTINF:400.0,\nb.ts\n#EXT-X-ENDLIST\n")
            host == "translate.googleapis.com" -> {
                val q = request.url.queryParameter("q").orEmpty()
                val out = q.split("\n").joinToString("\n") { "EN:$it" }
                val body = buildJsonArray { addJsonArray { addJsonArray { add(out); add(q); add(JsonNull); add(JsonNull); add(1) } }; add(JsonNull); add("ja") }
                MockResponse(headers = headersOf("Content-Type", "application/json"), body = body.toString())
            }
            else -> null
        }
    }

    private fun source(): JasmrSource {
        val translator = ListTranslator(GtxTranslator(client)::translate)
        return JasmrSource(client, translator::translate, crawlDelayMs = 0, cacheTtlMs = 60_000)
            .apply { setSettings(SourceSettings.EMPTY) }
    }

    private val album = Album(id = "jasmr:151994", title = "x")

    @Test
    fun `opens the home feed with the latest works, ratings and genres`() = runTest {
        mockSite()
        val page = source().loadHomeFeed().getPagedData(null).pagedData.loadPage(null)
        // The fixture page has no Featured box, so that row is left out.
        val (latest, ratings, genres) = page.data.map { it }
        latest as Shelf.Items
        assertEquals(3, latest.list.size)
        assertEquals("jasmr:151979", latest.list[0].id)
        assertTrue((latest.list[0] as Album).title.startsWith("EN:"))
        assertEquals(listOf("rating-sfw", "rating-r15", "rating-nsfw", "rating-r18g"), (ratings as Shelf.Categories).list.map { it.id })
        assertTrue("yuri" in (genres as Shelf.Categories).list.map { it.id })
        assertEquals("cv", page.continuation)
    }

    @Test
    fun `adds the top voice actors, circles and tags as the home feed pages on`() = runTest {
        mockSite()
        val paged = source().loadHomeFeed().getPagedData(null).pagedData
        val cv = paged.loadPage("cv")
        val row = cv.data[0] as Shelf.Categories
        assertEquals("Top voice actors", row.title)
        assertEquals(listOf("Yuka Hinata" to "1233", "Kaede Akino" to "1054"), row.list.map { it.title to it.subtitle })
        assertTrue(row.list[0].feed != null)
        assertEquals("circles", cv.continuation)
        // The circles page shows a bot check: the row is skipped and the feed goes on.
        val circles = paged.loadPage("circles")
        assertEquals(emptyList(), circles.data)
        assertEquals("tags", circles.continuation)
        val tags = paged.loadPage("tags")
        assertEquals(listOf("Binaural", "Whispering"), (tags.data[0] as Shelf.Categories).list.map { it.title })
        assertNull(tags.continuation)
    }

    @Test
    fun `loads a work with its chapters, each starting at its offset in the stream`() = runTest {
        mockSite()
        val s = source()
        val work = s.loadAlbum(album)
        assertEquals("jasmr:151994", work.id)
        assertTrue(work.title.startsWith("EN:") && "リリィプリンセス" in work.title)
        assertTrue(work.extras["originalTitle"]!!.startsWith("【KU100】リリィプリンセス"))
        val lines = work.description!!.split("\n").filter { it.isNotBlank() }
        assertTrue(lines.isNotEmpty() && lines.all { it.startsWith("EN:") })
        assertEquals(6_400_000L, work.duration)

        val tracks = s.loadAlbumTracks(album).getPagedData(null).pagedData.loadAll()
        assertEquals(16, tracks.size)
        val second = tracks[1]
        assertEquals("jasmr:151994#1", second.id)
        assertEquals("EN:02 リリィプリンセス城、門番の部屋にて", second.title)
        // Durations are in ms; the last chapter runs to the end of the stream (from the playlist).
        assertEquals(279_000L, second.duration)
        assertEquals("6041", tracks[15].extras["start"])
        assertEquals("6400", tracks[15].extras["end"])
        assertEquals(359_000L, tracks[15].duration)
        assertEquals("02 リリィプリンセス城、門番の部屋にて", second.extras["originalTitle"])
        assertTrue(second.album!!.title.startsWith("EN:"))
        assertEquals("265", second.extras["start"])
        assertEquals("544", second.extras["end"])
        assertEquals(Playable.Yes, second.isPlayable)
    }

    @Test
    fun `gives the HLS stream with the Referer the site needs`() = runTest {
        mockSite()
        val s = source()
        val track = s.loadAlbumTracks(album).getPagedData(null).pagedData.loadAll()[0]
        val media = s.loadStreamableMedia(track.streamables[0]) as StreamMedia.Server
        val http = media.sources[0] as StreamSource.Http
        assertEquals(SourceType.HLS, http.type)
        assertEquals(m3u8, http.request.url)
        assertEquals(referer, http.request.headers["Referer"])
    }

    @Test
    fun `searches the works it has already seen`() = runTest {
        mockSite()
        val s = source()
        // As in Node: search's own first-page load only parses the page; works are remembered when a listing feed
        // (Home, See all, a category) shows them. A fresh source with nothing seen finds nothing.
        assertEquals(emptyList(), s.loadSearchFeed("RJ01746828").getPagedData(null).pagedData.loadAll())
        s.loadHomeFeed().getPagedData(null).pagedData.loadPage(null)
        val found = s.loadSearchFeed("RJ01746828").getPagedData(null).pagedData.loadAll()
        assertEquals(listOf("jasmr:151979"), found.map { (it as Shelf.Item).media.id })
        assertEquals(1, s.quickSearch("rj01746828").size)
        assertEquals(emptyList(), s.quickSearch("  "))
    }
}
