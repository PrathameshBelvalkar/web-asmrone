package app.echo.source.javguru

import app.echo.core.Clock
import app.echo.core.SourceError
import app.echo.core.model.EchoJson
import app.echo.core.testing.Fixtures
import app.echo.core.testing.Goldens
import app.echo.core.testing.htmlResponse
import app.echo.core.testing.jsonResponse
import app.echo.core.testing.mockSitesClient
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Ported from tests/unit/javguru.test.ts (the proxy cases have no phone counterpart), plus the javguru goldens.
class JavguruTest {
    private fun fixture(name: String) = Fixtures.read("javguru", name)

    // --- tokens ---

    @Test
    fun `reads the embed file id from a STREAM SB token`() {
        assertEquals("6a7430736c6d697566716c77", JavguruToken.gatewayValue(TOKEN))
        assertEquals("jt0slmiufqlw", JavguruToken.fileIdOf(TOKEN))
    }

    @Test
    fun `refuses tokens that are not a reversed hex file id`() {
        assertNull(JavguruToken.fileIdOf("xyz"))
        assertNull(JavguruToken.fileIdOf("abc"))
        // Hex of "a/b" reversed: not a file id.
        val hex = "a/b/c/d/e".toByteArray().joinToString("") { "%02x".format(it) }
        assertNull(JavguruToken.fileIdOf(JavguruToken.gatewayValue(hex)))
    }

    // --- parsers ---

    @Test
    fun `finds the post whose title starts with the DVD ID`() {
        val json = Json.parseToJsonElement(fixture("rest-search-dldss-575.json"))
        val post = JavguruParsers.postFor(json, "dldss-575")!!
        assertEquals(POST, post.url)
        assertTrue(Regex("^\\[DLDSS-575] My salary went up again this year.” Ignoring").containsMatchIn(post.title), post.title)
        assertNull(JavguruParsers.postFor(json, "DLDSS-57"))
        assertNull(JavguruParsers.postFor(Json.parseToJsonElement("""{"not":"a list"}"""), "DLDSS-575"))
    }

    @Test
    fun `skips posts that link off the site`() {
        val json = Json.parseToJsonElement("""[{"link":"https://evil.example/1/x/","title":{"rendered":"[ABC-123] x"}}]""")
        assertNull(JavguruParsers.postFor(json, "ABC-123"))
    }

    @Test
    fun `reads the stream buttons and their gateway addresses`() {
        val buttons = JavguruParsers.serverButtons(fixture("post-dldss-575.html"))
        assertEquals(listOf("STREAM SB", "STREAM VO", "STREAM VI", "STREAM DD", "STREAM JK"), buttons.map { it.label })
        val sb = buttons[0].gatewayUrl
        assertEquals("/searcho/", sb.encodedPath)
        assertEquals(TOKEN, sb.queryParameter("xd"))
    }

    @Test
    fun `unpacks the embed player and lists its master playlists, hls4 first`() {
        val html = fixture("embed-jt0slmiufqlw.html")
        assertTrue("jwplayer(\"vplayer\").setup" in Packer.unpack(html)!!)
        val masters = JavguruParsers.embedLinks(html, "https://javclan.com/e/jt0slmiufqlw")!!.masters
        assertEquals(3, masters.size)
        assertTrue(Regex("^https://javclan\\.com/stream/[\\w-]+/\\w+/\\d+/76402817/master\\.m3u8$").matches(masters[0]), masters[0])
        assertTrue(Regex("/hls2/.*jt0slmiufqlw_,l,n,h,\\.urlset/master\\.m3u8\\?t=").containsMatchIn(masters[1]))
        assertTrue(Regex("/hls3/.*master\\.txt$").containsMatchIn(masters[2]))
    }

    @Test
    fun `finds no player in the page the host sends without a Referer`() {
        val shell = "<html><head><title></title></head><body><div id=\"vplayer\"></div></body></html>"
        assertNull(JavguruParsers.embedLinks(shell, "https://javclan.com/e/jt0slmiufqlw"))
    }

    @Test
    fun `undoes packer escapes and words past base 36`() {
        val words = "var|x|it\\'s|" + "|".repeat(58) + "alert"
        val packed = "eval(function(p,a,c,k,e,d){return p}('0 1=\\'2\\';Z(1)',62,62,'$words'.split('|'),0,{}))"
        assertEquals("var x='it's';alert(x)", Packer.unpack(packed))
    }

    @Test
    fun `parsers match the TypeScript goldens`() {
        val post = JavguruParsers.postFor(Json.parseToJsonElement(fixture("rest-search-dldss-575.json")), "dldss-575")
        Goldens.assertMatches("javguru", "rest-search-dldss-575.json", "postFor", EchoJson.encodeToJsonElement(FoundPost.serializer(), post!!))
        val buttons = JavguruParsers.serverButtons(fixture("post-dldss-575.html"))
        Goldens.assertMatches(
            "javguru", "post-dldss-575.html", "serverButtons",
            EchoJson.encodeToJsonElement(ListSerializer(ServerButton.serializer()), buttons),
        )
        val html = fixture("embed-jt0slmiufqlw.html")
        val links = JavguruParsers.embedLinks(html, "https://javclan.com/e/jt0slmiufqlw")
        Goldens.assertMatches("javguru", "embed-jt0slmiufqlw.html", "embedLinks", EchoJson.encodeToJsonElement(EmbedLinks.serializer(), links!!))
        Goldens.assertMatches("javguru", "embed-jt0slmiufqlw.html", "unpack", Packer.unpack(html)?.let(::JsonPrimitive) ?: JsonNull)
    }

    // --- client ---

    private val server = MockWebServer()
    private val requests = mutableListOf<RecordedRequest>()
    private var route: (host: String, path: String) -> MockResponse? = { _, _ -> null }

    @BeforeEach fun start() {
        server.start()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")
                return route(request.headers["X-Original-Host"].orEmpty(), path) ?: MockResponse(code = 599, body = "unexpected $path")
            }
        }
    }

    @AfterEach fun stop() = server.close()

    private fun TestScope.client(siteGapMs: Long = 0, embedGapMs: Long = 0) =
        JavguruClient(mockSitesClient(server), JavguruTimes(siteGapMs, embedGapMs), Clock { testScheduler.currentTime })

    @Test
    fun `searches through the REST API and spaces requests to the site`() = runTest {
        route = { host, path ->
            if (host == "jav.guru" && path.startsWith("/wp-json/wp/v2/posts?") && "search=DLDSS-575" in path) jsonResponse(fixture("rest-search-dldss-575.json")) else null
        }
        val client = client(siteGapMs = 2_000, embedGapMs = 1_000)
        client.search("DLDSS-575")
        client.search("DLDSS-575")
        assertEquals(2_000, testScheduler.currentTime)
        assertEquals("EchoASMR/1.0", requests[0].headers["User-Agent"])
    }

    @Test
    fun `pauses every request after a 429 or a challenge, and never retries`() = runTest {
        route = { _, path ->
            if (path.startsWith("/wp-json/")) MockResponse(code = 429, headers = headersOf("cf-mitigated", "challenge"), body = "Too many") else null
        }
        val client = client()
        assertFailsWith<SourceError.Busy> { client.search("X-1") }
        // Paused: no second request is made.
        assertFailsWith<SourceError.Busy> { client.post(POST) }
        assertEquals(1, requests.size)
    }

    @Test
    fun `does not count the background challenge script on a normal page as a block`() = runTest {
        val page = fixture("post-dldss-575.html") + "<script src=\"/cdn-cgi/challenge-platform/scripts/jsd/main.js\"></script>"
        route = { _, path -> if (path == POST.toHttpUrl().encodedPath) htmlResponse(page) else null }
        assertTrue("STREAM SB" in client().post(POST))
    }

    @Test
    fun `reads only posts on the site`() = runTest {
        val client = client()
        assertFailsWith<SourceError.BadRequest> { client.post("https://jav.guru/wp-admin/") }
        assertFailsWith<SourceError.BadRequest> { client.post("https://evil.example/1/x/") }
        assertEquals(0, requests.size)
    }

    @Test
    fun `reads the gateway redirect without following it, and accepts only embed addresses`() = runTest {
        route = { _, path ->
            when (path) {
                "/searcho/?xr=6a7430736c6d697566716c77" -> MockResponse(code = 302, headers = headersOf("location", "https://newhost.example/e/jt0slmiufqlw"))
                "/searcho/?xr=6a7430736c6d697566716c78" -> MockResponse(code = 302, headers = headersOf("location", "https://ads.example/landing"))
                else -> null
            }
        }
        val client = client()
        assertEquals("https://newhost.example/e/jt0slmiufqlw", client.gateway("6a7430736c6d697566716c77").toString())
        assertNull(client.gateway("6a7430736c6d697566716c78"))
        assertEquals(2, requests.size) // the redirects were not followed
        assertFailsWith<SourceError.BadRequest> { client.gateway("not-hex") }
    }

    @Test
    fun `asks for the embed with the site as Referer`() = runTest {
        route = { host, path -> if (host == "javclan.com" && path == "/e/jt0slmiufqlw") htmlResponse(fixture("embed-jt0slmiufqlw.html")) else null }
        val client = client()
        val (status, _) = client.embed("https://javclan.com/e/jt0slmiufqlw".toHttpUrl())
        assertEquals(200, status)
        assertEquals("https://jav.guru/", requests[0].headers["Referer"])
        assertEquals("EchoASMR/1.0", requests[0].headers["User-Agent"])
        assertFailsWith<SourceError.BadRequest> { client.embed("https://javclan.com/stream/x".toHttpUrl()) }
    }

    private companion object {
        const val POST =
            "https://jav.guru/1077157/dldss-575-my-salary-went-up-again-this-year-ignoring-my-husband-happily-talking-about-it-im-being-creampied-by-his-boss-sumi-naho/"
        const val TOKEN = "77c617665796d6c6370347a6"
    }
}
