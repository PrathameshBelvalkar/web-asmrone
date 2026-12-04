package app.echo.services

import app.echo.core.Clock
import app.echo.core.SourceError
import app.echo.core.model.jav.JavKind
import app.echo.core.testing.Fixtures
import app.echo.core.testing.htmlResponse
import app.echo.core.testing.jsonResponse
import app.echo.core.testing.mockSitesClient
import app.echo.source.javdatabase.JavdatabaseSource
import app.echo.source.javdatabase.JavdatabaseTimes
import app.echo.source.javguru.JavguruClient
import app.echo.source.javguru.JavguruTimes
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

// Ported from tests/integration/jav-stream.test.ts (the proxy part has no phone counterpart: the player loads the master).
class JavStreamServiceTest {
    private val server = MockWebServer()

    /** (host, path) → answers, used in order; a missing answer is a test failure (status 599). */
    private val answers = mutableMapOf<Pair<String, String>, ArrayDeque<MockResponse>>()
    private val asked = mutableListOf<String>()
    private lateinit var streams: JavStreamService

    @BeforeEach fun start() {
        server.start()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val host = request.headers["X-Original-Host"].orEmpty()
                val path = request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")
                asked += "$host$path"
                val key = answers.keys.firstOrNull { (h, p) -> h == host && (path == p || (p.endsWith("*") && path.startsWith(p.dropLast(1)))) }
                return key?.let { answers[it]?.removeFirstOrNull() } ?: MockResponse(code = 599, body = "unexpected $host$path")
            }
        }
        val http = mockSitesClient(server)
        val clock = Clock { NOW }
        val jav = JavService(JavdatabaseSource(http, JavdatabaseTimes(0, 60_000, 60_000, 60_000), clock), clock = clock)
        streams = JavStreamService(jav, JavguruClient(http, JavguruTimes(0, 0), clock), clock = clock)
    }

    @AfterEach fun stop() = server.close()

    private fun fixture(name: String) = Fixtures.read("javguru", name)
    private fun answer(host: String, path: String, response: MockResponse) {
        answers.getOrPut(host to path) { ArrayDeque() } += response
    }

    private fun movie(slug: String, title: String = "A movie", date: String = "2026-10-01") = answer(
        JAVDATABASE, "/movies/$slug/",
        htmlResponse(
            """<html><body><main><h1>${slug.uppercase()} - $title</h1>
            <div id="poster-container"><img src="https://www.javdatabase.com/covers/full/xx/${slug}pl.webp"></div>
            <p class="mb-1"><b>Title: </b>$title</p>
            <p class="mb-1"><b>DVD ID: </b>${slug.uppercase()}</p>
            <p class="mb-1"><b>Release Date: </b>$date</p>
            </main></body></html>""",
        ),
    )

    private fun search(body: String) = answer(JAVGURU, "/wp-json/wp/v2/posts?*", jsonResponse(body))

    @Test
    fun `resolves STREAM SB to the embed master playlist, then serves it from cache`() = runTest {
        movie("dldss-575")
        search(fixture("rest-search-dldss-575.json"))
        answer(JAVGURU, POST_PATH, htmlResponse(fixture("post-dldss-575.html")))
        answer(EMBED, "/e/jt0slmiufqlw", htmlResponse(fixture("embed-jt0slmiufqlw.html")))

        val stream = streams.stream(JavKind.CENSORED, "dldss-575")
        assertEquals("sb", stream.server)
        assertTrue(Regex("^https://javclan\\.com/stream/.+/master\\.m3u8$").matches(stream.master), stream.master)
        assertEquals(NOW + 60 * 60_000, stream.expiresAt)

        // Cached: the movie page is read again (it is cached by the client), nothing goes to jav.guru.
        val before = asked.count { it.startsWith(JAVGURU) || it.startsWith(EMBED) }
        assertEquals(stream.master, streams.stream(JavKind.CENSORED, "dldss-575").master)
        assertEquals(before, asked.count { it.startsWith(JAVGURU) || it.startsWith(EMBED) })
    }

    @Test
    fun `asks the gateway only when the known embed host no longer has the file`() = runTest {
        movie("dldss-575")
        search(fixture("rest-search-dldss-575.json"))
        answer(JAVGURU, POST_PATH, htmlResponse(fixture("post-dldss-575.html")))
        answer(EMBED, "/e/jt0slmiufqlw", MockResponse(code = 404, body = "gone"))
        answer(
            JAVGURU, "/searcho/?xr=6a7430736c6d697566716c77",
            MockResponse(code = 302, headers = headersOf("location", "https://newhost.example/e/jt0slmiufqlw")),
        )
        answer("newhost.example", "/e/jt0slmiufqlw", htmlResponse(fixture("embed-jt0slmiufqlw.html")))
        // hls4 is relative, so it follows the embed to its new host.
        assertTrue(streams.stream(JavKind.CENSORED, "dldss-575").master.startsWith("https://newhost.example/stream/"))
    }

    @Test
    fun `says there is no video when jav guru has no post for the DVD ID`() = runTest {
        movie("abc-123")
        search("[]")
        val e = assertFailsWith<SourceError.NoVideo> { streams.stream(JavKind.CENSORED, "abc-123") }
        assertEquals("No stream was found for this movie.", e.message)
    }

    @Test
    fun `never looks for a stream for an upcoming movie`() = runTest {
        movie("abc-124", "Soon", "2027-01-01")
        assertFailsWith<SourceError.NoVideo> { streams.stream(JavKind.CENSORED, "abc-124") }
        assertTrue(asked.none { it.startsWith(JAVGURU) })
    }

    @Test
    fun `applies the content rules before going to jav guru`() = runTest {
        movie("abc-125", "A schoolgirl story")
        assertFailsWith<SourceError.Blocked> { streams.stream(JavKind.CENSORED, "abc-125") }
        assertTrue(asked.none { it.startsWith(JAVGURU) })
    }

    @Test
    fun `is busy and stops asking after a rate limit`() = runTest {
        movie("abc-126")
        answer(JAVGURU, "/wp-json/*", MockResponse(code = 429, headers = headersOf("cf-mitigated", "challenge"), body = "slow down"))
        assertFailsWith<SourceError.Busy> { streams.stream(JavKind.CENSORED, "abc-126") }
        // Paused: no second request to jav.guru.
        assertFailsWith<SourceError.Busy> { streams.stream(JavKind.CENSORED, "abc-126") }
        assertEquals(1, asked.count { it.startsWith(JAVGURU) })
    }

    @Test
    fun `callers asking for the same movie at once share one lookup`() = runTest {
        movie("dldss-575")
        search(fixture("rest-search-dldss-575.json"))
        answer(JAVGURU, POST_PATH, htmlResponse(fixture("post-dldss-575.html")))
        answer(EMBED, "/e/jt0slmiufqlw", htmlResponse(fixture("embed-jt0slmiufqlw.html")))
        val both = listOf(
            async { streams.stream(JavKind.CENSORED, "dldss-575") },
            async { streams.stream(JavKind.CENSORED, "dldss-575") },
        ).awaitAll()
        assertEquals(both[0], both[1])
        assertEquals(1, asked.count { it.startsWith("$JAVGURU/wp-json") })
    }

    private companion object {
        const val JAVDATABASE = "www.javdatabase.com"
        const val JAVGURU = "jav.guru"
        const val EMBED = "javclan.com"
        const val POST_PATH =
            "/1077157/dldss-575-my-salary-went-up-again-this-year-ignoring-my-husband-happily-talking-about-it-im-being-creampied-by-his-boss-sumi-naho/"

        /** 2026-11-16 at noon in Japan. */
        val NOW: Long = Instant.parse("2026-11-16T03:00:00Z").toEpochMilli()
    }
}
