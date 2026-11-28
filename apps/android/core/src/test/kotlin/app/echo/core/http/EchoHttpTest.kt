package app.echo.core.http

import app.echo.core.SourceError
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EchoHttpTest {
    private val server = MockWebServer()
    private val shared = EchoHttp.shared()
    private val http = EchoHttp.source(shared, connectTimeoutMs = 2_000, responseTimeoutMs = 500)

    @BeforeEach fun start() = server.start()

    @AfterEach fun stop() = server.close()

    @Test
    fun `sends the honest user agent unless the request sets one`() = runTest {
        server.enqueue(MockResponse(body = "a"))
        server.enqueue(MockResponse(body = "b"))
        http.get(server.url("/"))
        http.get(server.url("/"), headers = mapOf("User-Agent" to "Mozilla/5.0 Chrome"))
        assertEquals("EchoASMR/1.0", server.takeRequest().headers["User-Agent"])
        assertEquals("Mozilla/5.0 Chrome", server.takeRequest().headers["User-Agent"])
    }

    @Test
    fun `asks for gzip and unzips the body`() = runTest {
        val zipped = Buffer().also { b -> GzipSink(b).buffer().use { it.writeUtf8("<h1>hello</h1>") } }
        server.enqueue(MockResponse.Builder().addHeader("Content-Encoding", "gzip").body(zipped).build())
        val r = http.get(server.url("/page"))
        assertEquals("<h1>hello</h1>", r.body)
        assertEquals("gzip", server.takeRequest().headers["Accept-Encoding"])
    }

    @Test
    fun `returns error statuses for the caller to judge`() = runTest {
        server.enqueue(MockResponse(code = 404, body = "missing"))
        server.enqueue(MockResponse(code = 503, headers = okhttp3.Headers.headersOf("cf-mitigated", "challenge")))
        assertEquals(404, http.get(server.url("/a")).status)
        val busy = http.get(server.url("/b"))
        assertEquals(503, busy.status)
        assertEquals("challenge", busy.header("cf-mitigated"))
    }

    @Test
    fun `follows redirects, unless the source turns them off`() = runTest {
        server.enqueue(MockResponse(code = 302, headers = okhttp3.Headers.headersOf("Location", "/there")))
        server.enqueue(MockResponse(body = "there"))
        val followed = http.get(server.url("/here"))
        assertEquals("there", followed.body)
        assertEquals("/there", followed.url.encodedPath)

        val noRedirects = EchoHttp.source(shared, 2_000, 500, followRedirects = false)
        server.enqueue(MockResponse(code = 302, headers = okhttp3.Headers.headersOf("Location", "/there")))
        val stopped = noRedirects.get(server.url("/here"))
        assertEquals(302, stopped.status)
        assertEquals("/there", stopped.header("Location"))
    }

    @Test
    fun `refuses an address outside the allow-list without sending anything`() = runTest {
        val e = assertFailsWith<SourceError.BadRequest> {
            http.get(server.url("/api/internal"), allowed = { it.encodedPath.startsWith("/d/") })
        }
        assertEquals(400, e.status)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a slow answer is offline, not a crash`() = runTest {
        server.enqueue(MockResponse.Builder().body("late").headersDelay(2, java.util.concurrent.TimeUnit.SECONDS).build())
        assertFailsWith<SourceError.Offline> { http.get(server.url("/slow")) }
    }

    @Test
    fun `a dropped connection is offline`() = runTest {
        server.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build())
        assertFailsWith<SourceError.Offline> { http.get(server.url("/drop")) }
    }
}
