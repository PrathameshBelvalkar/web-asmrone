package app.echo.source.hentaibros

import app.echo.core.SourceError
import app.echo.core.model.EchoJson
import app.echo.core.testing.Fixtures
import app.echo.core.testing.Goldens
import app.echo.core.testing.htmlResponse
import app.echo.core.testing.mockSitesClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.encodeToJsonElement
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Ported from tests/unit/hentaibros.test.ts (the parsers; matching is in :services), plus the goldens.
class HentaibrosTest {
    private fun item(src: String) = """{"sources":[{"src":"$src","type":"video/mp4"}],"id":"3239"}""".replace("\"", "&quot;")
    private fun page(src: String, h1: String = "Can Can Bunny episode 2") =
        """<html><body><h1 class="entry-title">$h1</h1>
           <video src="https://z6v2p9a8.bkcdn.net/library/994432/ad.mp4"></video>
           <div class="video-player"><div class="responsive-player"><div id="wpfp_3233" data-item="${item(src)}"></div></div></div>
           </body></html>"""

    @Test fun `lists the post sitemaps and their slugs`() {
        val index = """<sitemapindex>
          <sitemap><loc>https://hentaibros.net/post-sitemap.xml</loc></sitemap>
          <sitemap><loc>https://hentaibros.net/post-sitemap2.xml</loc></sitemap>
          <sitemap><loc>https://hentaibros.net/page-sitemap.xml</loc></sitemap>
          <sitemap><loc>https://evil.example/post-sitemap3.xml</loc></sitemap></sitemapindex>"""
        assertEquals(
            listOf("https://hentaibros.net/post-sitemap.xml", "https://hentaibros.net/post-sitemap2.xml"),
            HentaibrosParsers.postSitemapsOf(index),
        )
        val posts = """<urlset>
          <url><loc>https://hentaibros.net/</loc></url>
          <url><loc>https://hentaibros.net/can-can-bunny-episode-2/</loc></url>
          <url><loc>https://hentaibros.net/d-spray-episode-1/</loc></url></urlset>"""
        assertEquals(listOf("can-can-bunny-episode-2", "d-spray-episode-1"), HentaibrosParsers.postSlugsOf(posts))
    }

    @Test fun `reads the player's video, not the ads, and escapes spaces`() {
        assertEquals(
            EpisodeVideo("Can Can Bunny episode 2", "https://cdn.vintageporno.stream/Can%20Can%20Bunny%2002%20Sub.mp4"),
            HentaibrosParsers.episodeVideoOf(page("https://cdn.vintageporno.stream/Can%20Can%20Bunny%2002%20Sub.mp4")),
        )
        assertEquals("https://povblowjob.net/1Ldk%2008%20Sub.mp4", HentaibrosParsers.episodeVideoOf(page("https://povblowjob.net/1Ldk 08 Sub.mp4"))?.file)
    }

    @Test fun `takes only an https video address`() {
        assertNull(HentaibrosParsers.episodeVideoOf(page("http://cdn.example/a.mp4")))
        assertNull(HentaibrosParsers.episodeVideoOf(page("https://cdn.example/a.html")))
        assertNull(HentaibrosParsers.episodeVideoOf("<h1>No player</h1>"))
    }

    @Test fun `matches the TypeScript goldens`() {
        fun f(name: String) = Fixtures.read("hentaibros", name)
        Goldens.assertMatches("hentaibros", "sitemap_index.xml", "postSitemapsOf", EchoJson.encodeToJsonElement(HentaibrosParsers.postSitemapsOf(f("sitemap_index.xml"))))
        Goldens.assertMatches("hentaibros", "post-sitemap.xml", "postSlugsOf", EchoJson.encodeToJsonElement(HentaibrosParsers.postSlugsOf(f("post-sitemap.xml"))))
        val video = HentaibrosParsers.episodeVideoOf(f("episode-can-can-bunny-episode-2.html"))
        Goldens.assertMatches(
            "hentaibros", "episode-can-can-bunny-episode-2.html", "episodeVideoOf",
            video?.let { EchoJson.encodeToJsonElement(it) } ?: JsonNull,
        )
    }

    // --- client ---

    private val server = MockWebServer()
    private val asked = mutableListOf<String>()
    private val answers = mutableMapOf<String, MockResponse>()

    @BeforeEach fun start() {
        server.start()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += request.url.encodedPath
                return answers[request.url.encodedPath] ?: MockResponse(code = 599)
            }
        }
    }

    @AfterEach fun stop() = server.close()

    @Test fun `reads every post sitemap the index lists, once each`() = runTest {
        answers["/sitemap_index.xml"] = htmlResponse(
            "<sitemapindex><sitemap><loc>https://hentaibros.net/post-sitemap.xml</loc></sitemap><sitemap><loc>https://hentaibros.net/post-sitemap2.xml</loc></sitemap></sitemapindex>",
        )
        answers["/post-sitemap.xml"] = htmlResponse("<urlset><url><loc>https://hentaibros.net/a-episode-1/</loc></url></urlset>")
        answers["/post-sitemap2.xml"] = htmlResponse(
            "<urlset><url><loc>https://hentaibros.net/b-episode-1/</loc></url><url><loc>https://hentaibros.net/a-episode-1/</loc></url></urlset>",
        )
        assertEquals(listOf("a-episode-1", "b-episode-1"), HentaibrosClient(mockSitesClient(server), gapMs = 0).postSlugs())
    }

    @Test fun `pauses every request after a bot check`() = runTest {
        answers["/x-episode-1/"] = htmlResponse("<title>Just a moment...</title>", 503)
        val client = HentaibrosClient(mockSitesClient(server), gapMs = 0)
        assertFailsWith<SourceError.Busy> { client.episodePage("x-episode-1") }
        assertFailsWith<SourceError.Busy> { client.episodePage("y-episode-1") }
        assertTrue(client.isPaused)
        assertEquals(listOf("/x-episode-1/"), asked)
        assertFailsWith<SourceError.BadRequest> { client.episodePage("../wp-admin") }
    }
}
