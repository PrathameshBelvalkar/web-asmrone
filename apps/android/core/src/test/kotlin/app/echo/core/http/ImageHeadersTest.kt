package app.echo.core.http

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ImageHeadersTest {
    private val headers = ImageHeaders().apply {
        register("hentaiasmr.moe", mapOf("Referer" to "https://hentaiasmr.moe/"))
        register("localhost", mapOf("Referer" to "https://site.test/", "X-Test" to "1"))
    }

    @Test
    fun `a host matches itself and its subdomains, nothing else`() {
        assertEquals("https://hentaiasmr.moe/", headersFor("https://img.hentaiasmr.moe/a.jpg")["Referer"])
        assertEquals("https://hentaiasmr.moe/", headersFor("https://hentaiasmr.moe/a.jpg")["Referer"])
        assertEquals(emptyMap(), headersFor("https://nothentaiasmr.moe/a.jpg"))
        assertEquals(emptyMap(), headersFor("https://example.com/a.jpg"))
    }

    private fun headersFor(url: String) = headers.headersFor(url.toHttpUrl())

    private val server = MockWebServer()

    @BeforeEach fun start() = server.start()

    @AfterEach fun stop() = server.close()

    @Test
    fun `the interceptor adds them, keeping what the request set`() = runTest {
        val client = OkHttpClient.Builder().addInterceptor(headers.interceptor).build()
        server.enqueue(MockResponse(body = "png"))
        server.enqueue(MockResponse(body = "png"))
        client.get(server.url("/a.png"))
        client.get(server.url("/b.png"), mapOf("Referer" to "https://own.test/"))
        server.takeRequest().let {
            assertEquals("https://site.test/", it.headers["Referer"])
            assertEquals("1", it.headers["X-Test"])
        }
        server.takeRequest().let {
            assertEquals("https://own.test/", it.headers["Referer"])
            assertEquals("1", it.headers["X-Test"])
        }
        assertNull(ImageHeaders().headersFor(server.url("/")).takeIf { it.isNotEmpty() })
    }
}
