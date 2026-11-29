package app.echo.services

import app.echo.core.SourceError
import app.echo.core.model.manga.MangaIndexQuery
import app.echo.core.model.manga.MangaListQuery
import app.echo.core.model.manga.MangaSort
import app.echo.core.model.manga.MangaTag
import app.echo.core.model.manga.MangaTagKind
import app.echo.core.testing.Fixtures
import app.echo.core.testing.htmlResponse
import app.echo.core.testing.mockSitesClient
import app.echo.source.threehentai.ThreehentaiSource
import app.echo.source.threehentai.ThreehentaiTimes
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

// Ported from tests/integration/manga.test.ts.
class MangaServiceTest {
    private val server = MockWebServer()
    private lateinit var service: MangaService
    private val pages = mutableMapOf<String, String>()
    private val asked = mutableListOf<String>()

    @BeforeEach fun start() {
        server.start()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")
                asked += path
                return pages[path]?.let { htmlResponse(it) } ?: MockResponse(code = 599, body = "unexpected $path")
            }
        }
        service = MangaService(ThreehentaiSource(mockSitesClient(server), ThreehentaiTimes(0, 0, 0, 0)))
    }

    @AfterEach fun stop() = server.close()

    private fun fixture(name: String) = Fixtures.read("threehentai", name)
    private val browse = MangaListQuery.Browse(MangaSort.NEW, 1)
    private fun by(kind: MangaTagKind, slug: String) = MangaListQuery.ByTag(kind, slug, MangaSort.NEW, 1)

    private data class T(val id: Int, val type: String, val name: String)

    /** A reader page whose gallery has the given tags (only the parts the parser reads). */
    private fun readerPage(id: Int, tags: List<T>, title: String = "Gallery $id", japanese: String = "null"): String {
        val list = tags.joinToString(",") { """{"id":${it.id},"type":"${it.type}","name":"${it.name}","url":"/${it.type}/${it.name.replace(' ', '-')}/"}""" }
        return """<html><script>var reader = new N.reader({ media_url: 'x', gallery: {"id":$id,"media_id":"123","title":{"english":"$title","japanese":$japanese,"pretty":null},
            "images":{"pages":[{"t":"j","w":800,"h":1200}],"cover":{"t":"j","w":350,"h":500},"thumbnail":null},"scanlator":"","upload_date":1700000000,"tags":[$list],"num_pages":1}, start_page: 1 });</script></html>"""
    }

    /** A listing page with one card per entry (id, tag ids, title). */
    private fun listing(vararg cards: Triple<Int, List<Int>, String?>): String =
        """<html><div class="listing-container">""" + cards.joinToString("") { (id, tags, title) ->
            """<div class="doujin" data-tags="${tags.joinToString(" ")}"><a href="/d/$id/" class="cover"><img data-src="https://3-hentai.xyz/$id/thumb.jpg"><div class="title flag flag-eng">${title ?: "Card $id"}</div></a></div>"""
        } + "</div></html>"

    private fun card(id: Int, vararg tags: Int, title: String? = null) = Triple(id, tags.toList(), title)

    @Test
    fun `drops cards with a blocked tag`() = runTest {
        pages["/kai"] = fixture("tag-yuri.html")
        val list = service.list(browse)
        assertEquals(20, list.items.size)
        assertTrue(list.items.none { c -> c.tagIds.any { it in MangaService.BLOCKED_TAG_IDS } })
        assertTrue(list.hasMore)
    }

    @Test
    fun `serves a gallery`() = runTest {
        pages["/d/699591/1/"] = fixture("reader-699591-1.html")
        assertEquals(53, service.gallery("699591").pages.size)
    }

    @Test
    fun `refuses a gallery with a blocked tag, then drops its tag from listings too`() = runTest {
        pages["/d/5/1/"] = readerPage(5, listOf(T(777777, "tag", "lolicon")))
        assertFailsWith<SourceError.Blocked> { service.gallery("5") }
        pages["/d/6/1/"] = readerPage(6, listOf(T(888, "tag", "lolibaba")))
        assertFailsWith<SourceError.Blocked> { service.gallery("6") }
        pages["/tag/yuri/"] = listing(card(1, 9), card(2, 777777, 9), card(3, 30))
        assertEquals(listOf("1"), service.list(by(MangaTagKind.TAG, "yuri")).items.map { it.id })
    }

    @Test
    fun `drops cards and refuses galleries whose titles say the characters are children`() = runTest {
        pages["/kai"] = listing(
            card(1, 9, title = "My Childhood Friend"),
            card(2, 9, title = "武装少女 元気満満的中学秘密少女社团"),
            card(3, 9, title = "[Artist] Elementary School Trip"),
            card(4, 9, title = "A JC Story"),
            card(5, 9, title = "Office Lady Overtime"),
        )
        assertEquals(listOf("1", "5"), service.list(browse).items.map { it.id })
        pages["/d/7/1/"] = readerPage(7, listOf(T(9, "tag", "sole female")), title = "Middle School Club")
        assertFailsWith<SourceError.Blocked> { service.gallery("7") }
        pages["/d/8/1/"] = readerPage(8, listOf(T(9, "tag", "sole female")), japanese = "\"ロリの話\"")
        assertFailsWith<SourceError.Blocked> { service.gallery("8") }
    }

    @Test
    fun `returns nothing for searches and tag pages that name a blocked tag, without asking the site`() = runTest {
        listOf("tag:lolicon", "Shota", "%6Coli").forEach { q ->
            val list = service.list(MangaListQuery.Search(q, 1))
            assertEquals(0, list.items.size)
            assertEquals(false, list.hasMore)
        }
        listOf(
            by(MangaTagKind.TAG, "low-lolicon"), by(MangaTagKind.TAG, "oppai-loli"), by(MangaTagKind.TAG, "lolibaba"),
            by(MangaTagKind.TAG, "%6Colicon"), by(MangaTagKind.ARTIST, "loli-fan"),
        ).forEach { assertFailsWith<SourceError.Blocked> { service.list(it) } }
        assertEquals(emptyList<MangaTag>(), service.searchIndex(MangaTagKind.TAG, "loli"))
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `leaves blocked tags out of the A-Z index`() = runTest {
        pages["/tags/?letter=l"] = """<a class="name" href="/tag/lingerie/" data-qty="5K">lingerie</a><a class="name" href="/tag/lolicon/" data-qty="9K">lolicon</a>
            <a class="name" href="/tag/low-shotacon/" data-qty="1K">low shotacon</a><a class="name" href="/tag/lolibaba/" data-qty="2K">lolibaba</a>
            <a class="name" href="/tag/shotaro-ishinomori/" data-qty="3">shotaro ishinomori</a>"""
        val index = service.index(MangaIndexQuery(MangaTagKind.TAG, "l", MangaIndexQuery.Sort.AZ, 1))
        assertEquals(listOf("lingerie" to 5000, "shotaro-ishinomori" to 3), index.items.map { it.slug to it.count })
    }

    @Test
    fun `searches a name list by reading every page of the first letter`() = runTest {
        fun names(vararg list: Pair<String, String>) =
            list.joinToString("") { (slug, qty) -> """<a class="name" href="/artist/$slug/" data-qty="$qty">${slug.replace('-', ' ')}</a>""" }
        pages["/artists/?letter=s"] = names("sasaki" to "12", "shotaro-ishinomori" to "3", "big-sasaki-fan" to "1") +
            """<ul class="pagination"><a href="/artists/?letter=s&page=2">2</a></ul>"""
        pages["/artists/?letter=s&page=2"] = names("studio-sasa" to "40", "shota-lover" to "9") +
            """<ul class="pagination"><a href="/artists/?letter=s&page=1">1</a></ul>"""
        // Names starting with the query first, then by gallery count; blocked names are left out.
        assertEquals(listOf("sasaki", "studio-sasa", "big-sasaki-fan"), service.searchIndex(MangaTagKind.ARTIST, "Sasa").map { it.slug })
    }

    @Test
    fun `names the artist of an artist list, and refuses a list whose heading is a blocked tag`() = runTest {
        pages["/artist/orita/"] = """<h1><a class="name" href="/artist/orita/" data-qty="65">orita</a></h1>${listing(card(1, 9))}"""
        val list = service.list(by(MangaTagKind.ARTIST, "orita"))
        assertEquals(MangaTag(MangaTagKind.ARTIST, "orita", "orita", 65, null), list.tag)
        assertEquals(1, list.items.size)
        pages["/tag/school-days/"] = """<h1><a class="name" href="/tag/school-days/" data-qty="5">lolicon</a></h1>${listing(card(1, 9))}"""
        assertFailsWith<SourceError.Blocked> { service.list(by(MangaTagKind.TAG, "school-days")) }
    }

    @Test
    fun `checks its input`() = runTest {
        assertFailsWith<SourceError.NotFound> { service.gallery("abc") }
        assertFailsWith<SourceError.BadRequest> { service.list(by(MangaTagKind.TAG, "a/b")) }
        assertEquals(emptyList<String>(), asked)
    }
}
