package app.echo.source.hanime

import app.echo.core.SourceError
import app.echo.core.model.EchoJson
import app.echo.core.model.hanime.HanimeCensorship
import app.echo.core.model.hanime.HanimeRef
import app.echo.core.model.hanime.HanimeStoryboard
import app.echo.core.model.hanime.HanimeTagArt
import app.echo.core.testing.Fixtures
import app.echo.core.testing.Goldens
import app.echo.core.testing.htmlResponse
import app.echo.core.testing.mockSitesClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.encodeToJsonElement
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Ported from tests/unit/hanime.test.ts, plus the parity goldens of the hanime fixtures.
class HanimeTest {
    private val items = HanimeSchema.catalogItems(Fixtures.read("hanime", "catalog.json"))
    private val titles = items.map { HanimeSchema.rawTitle(it)!! }
    private fun bySlug(slug: String) = titles.first { it.slug == slug }
    private val records = titles.filterNot(HanimeMappers::isBlockedTitle).map(HanimeMappers::toRecord)

    // --- mappers ---

    @Test fun `reads every fixture title`() = assertEquals(items.size, titles.size)

    @Test fun `pulls the other-language titles out of search_titles`() {
        val t = bySlug("yabai-fukushuu-yami-site-2")
        assertEquals(listOf("ヤバい! -復讐・闇サイト-", "위험해! -복수・암흑", "危机！-复仇·暗黑网站"), HanimeMappers.altTitles(t.searchTitles, t.name))
        val s = bySlug("25-sai-no-joshikousei-season-1")
        assertEquals(listOf("25세의 여고생", "25歳の女子高生", "25岁的女高中生"), HanimeMappers.altTitles(s.searchTitles, s.name))
    }

    @Test fun `turns the description into paragraphs`() {
        assertEquals(listOf("One two", "Three"), HanimeMappers.paragraphs("<p>One <b>two</b></p><p>Three</p>"))
        assertEquals(listOf("Line one", "Line two"), HanimeMappers.paragraphs("Line one<br><br>Line two"))
        assertEquals(emptyList(), HanimeMappers.paragraphs(""))
    }

    @Test fun `finds the series and episode from the name`() {
        assertEquals(HanimeMappers.SeriesOf("ane koi", "Ane Koi", 2), HanimeMappers.seriesOf("Ane Koi 2"))
        HanimeMappers.seriesOf("Eroriman 2 Episode 1").let { assertEquals("eroriman 2", it.key); assertEquals(1, it.episode) }
        assertEquals(HanimeMappers.SeriesOf("overflow", "Overflow", null), HanimeMappers.seriesOf("Overflow"))
    }

    @Test fun `reads censorship from the tags`() {
        assertEquals(HanimeCensorship.UNCENSORED, HanimeMappers.censorshipOf(listOf("hd", "uncensored")))
        assertEquals(HanimeCensorship.CENSORED, HanimeMappers.censorshipOf(listOf("censored")))
        assertNull(HanimeMappers.censorshipOf(listOf("hd")))
    }

    @Test fun `blocks only the listed series and blocked tags, not words in other titles`() {
        assertTrue(HanimeMappers.isBlockedTitle(bySlug("test-blocked-series-1")))
        assertTrue(HanimeMappers.isBlockedTitle(bySlug("test-blocked-tag-1")))
        // エロリーマン holds ロリ, and these have "school girl": all stay.
        assertFalse(HanimeMappers.isBlockedTitle(bySlug("eroriman-1")))
        assertFalse(HanimeMappers.isBlockedTitle(bySlug("25-sai-no-joshikousei-season-1")))
        assertEquals(titles.size - 2, records.size)
    }

    @Test fun `keeps only hanime-cdn images and slugs the studio`() {
        val r = HanimeMappers.toRecord(bySlug("ane-koi-1").copy(posterUrl = "https://evil.example/x.jpg", brand = "Pink Pineapple"))
        assertEquals("", r.poster)
        assertTrue(r.cover.startsWith("https://hanime-cdn.com/images/"))
        assertEquals(HanimeRef("pink-pineapple", "Pink Pineapple"), r.studio)
    }

    @Test fun `accepts numbers as strings and drops titles that can't be read`() {
        val ok = EchoJson.parseToJsonElement(
            """{"id":"7","name":"X 1","slug":"x-1","cover_url":"https://hanime-cdn.com/images/c.jpg","poster_url":"https://hanime-cdn.com/images/p.jpg",
               "views":"12","likes":"bad","tags":["a",1],"created_at_unix":"100","released_at_unix":50,"description":null,"brand":null}""",
        )
        val raw = HanimeSchema.rawTitle(ok)!!
        assertEquals(7, raw.id)
        assertEquals(12, raw.views)
        assertEquals(0, raw.likes)
        assertEquals(emptyList(), raw.tags)
        assertEquals("", raw.description)
        assertNull(HanimeSchema.rawTitle(EchoJson.parseToJsonElement("""{"id":0,"name":"X","slug":"x"}""")))
    }

    // --- goldens ---

    @Test fun `matches the TypeScript goldens`() {
        Goldens.assertMatches("hanime", "catalog.json", "rawTitleSchema", EchoJson.encodeToJsonElement(titles))
        Goldens.assertMatches("hanime", "catalog.json", "toRecord", EchoJson.encodeToJsonElement(records))
        Goldens.assertMatches(
            "hanime", "title-ane-koi-1.html", "parseTitlePage",
            EchoJson.encodeToJsonElement(HanimeParsers.parseTitlePage(page("title-ane-koi-1.html"))),
        )
        Goldens.assertMatches(
            "hanime", "browse.html", "parseBrowseTags",
            EchoJson.encodeToJsonElement(HanimeParsers.parseBrowseTags(page("browse.html"))),
        )
    }

    // --- page parsers ---

    private fun page(name: String) = Fixtures.read("hanime", name)

    @Test fun `reads the Preview storyboard, length, badges, other names and synopsis from a title page`() {
        val d = HanimeParsers.parseTitlePage(page("title-ane-koi-1.html"))
        assertEquals(HanimeStoryboard("https://hanime-cdn.com/images/storyboards/ane-koi-1-720p-v2u.jpg", 5, 36, 180), d.storyboard)
        assertEquals(25 * 60 + 45, d.durationSec)
        assertEquals(listOf("FHD 1080p", "26 min", "Sub EN", "Dub JP"), d.badges)
        assertContains(d.altNames, "姉恋 スキ・キライ・ダイスキ.")
        assertEquals(7, d.altNames.size)
        assertTrue(d.synopsis[0].startsWith("Based on a manga"))
    }

    @Test fun `leaves out what a page lacks, and storyboards on other hosts`() {
        val d = HanimeParsers.parseTitlePage(
            """<astro-island props='{"storyboard_url":[0,"https://evil.example/s.jpg"],"storyboard_columns":[0,5],"storyboard_rows":[0,36],"storyboard_tile_count":[0,180]}'></astro-island>""",
        )
        assertEquals(app.echo.core.model.hanime.HanimeDetails(null, emptyList(), emptyList(), emptyList(), null), d)
    }

    @Test fun `reads each tag card on Browse - description and picture`() {
        val tags = HanimeParsers.parseBrowseTags(page("browse.html"))
        assertEquals(HanimeTagArt("B-b-but I poop from there!", "https://hanime-cdn.com/images/tags/anal-vertical.min.jpg"), tags["anal"])
        assertTrue(tags["2000-year-old dragon girl"]!!.image!!.contains("2kdragon"))
    }

    // --- client ---

    private val server = MockWebServer()
    private val answers = mutableMapOf<String, () -> MockResponse>()
    private val asked = mutableListOf<String>()

    @BeforeEach fun start() {
        server.start()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val key = request.headers["X-Original-Host"] + request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")
                asked += key
                return answers[key]?.invoke() ?: MockResponse(code = 599, body = "unexpected $key")
            }
        }
    }

    @AfterEach fun stop() = server.close()

    private fun client() = HanimeClient(mockSitesClient(server), pageGapMs = 0)

    @Test fun `accepts only the catalog address, without a query string`() {
        assertTrue(HanimeClient.isCatalogAddress("https://guest.freeanimehentai.net/api/v11/search_hvs"))
        assertTrue(HanimeClient.isCatalogAddress("https://guest.freeanimehentai.net/api/v12/search_hvs"))
        assertFalse(HanimeClient.isCatalogAddress("https://guest.freeanimehentai.net/api/v11/search_hvs?page=1"))
        assertFalse(HanimeClient.isCatalogAddress("https://evil.example/api/v11/search_hvs"))
        assertFalse(HanimeClient.isCatalogAddress("http://guest.freeanimehentai.net/api/v11/search_hvs"))
    }

    @Test fun `unzips a gzipped answer`() = runTest {
        answers["guest.freeanimehentai.net/api/v11/search_hvs"] = {
            val gz = Buffer().also { b -> GZIPOutputStream(b.outputStream()).use { it.write("""{"data":[]}""".toByteArray()) } }
            MockResponse.Builder().code(200).headers(headersOf("Content-Encoding", "gzip")).body(gz).build()
        }
        assertEquals("""{"data":[]}""", client().catalog())
    }

    @Test fun `backs off on a Cloudflare block and stops asking`() = runTest {
        answers["guest.freeanimehentai.net/api/v11/search_hvs"] = { htmlResponse("<title>Attention Required! | Cloudflare</title>", 403) }
        val client = client()
        assertFailsWith<SourceError.Busy> { client.catalog() }
        assertTrue(client.isPaused)
        assertFailsWith<SourceError.Busy> { client.catalog() }
        assertEquals(1, asked.size)
    }

    @Test fun `reads the moved catalog address from the home page`() = runTest {
        answers["hanime.tv/"] = {
            htmlResponse("""<script>window.AppConfig={"search_hvs_url":"https:\/\/guest.freeanimehentai.net\/api\/v12\/search_hvs"}</script>""")
        }
        assertEquals("https://guest.freeanimehentai.net/api/v12/search_hvs", client().discoverCatalogUrl())
    }

    @Test fun `refuses other addresses and slugs without a request`() = runTest {
        assertFailsWith<SourceError.BadRequest> { client().catalog("https://evil.example/api/v11/search_hvs") }
        assertFailsWith<SourceError.BadRequest> { client().titlePage("../admin") }
        assertEquals(emptyList(), asked)
    }
}
