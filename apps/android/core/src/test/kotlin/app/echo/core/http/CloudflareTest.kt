package app.echo.core.http

import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CloudflareTest {
    private fun response(body: String, status: Int = 200, vararg headers: String) =
        HttpResponse(status, headersOf(*headers), body, "https://example.test/".toHttpUrl())

    @Test
    fun `block statuses always count`() {
        listOf(403, 429, 503).forEach { assertTrue(Cloudflare.isBlocked(response("", it), Cloudflare.CHALLENGE_PAGE)) }
        listOf(200, 404, 500, 502).forEach { assertFalse(Cloudflare.isBlocked(response("", it), Cloudflare.CHALLENGE_PAGE)) }
    }

    @Test
    fun `the strict pattern finds challenge pages`() {
        listOf(
            "<html><title>Just a moment...</title>",
            """<form id="challenge-form" action="/">""",
            """<div class="cf-chl-widget-x">""",
        ).forEach { assertTrue(Cloudflare.isBlocked(response(it), Cloudflare.CHALLENGE_PAGE), it) }
    }

    @Test
    fun `the strict pattern ignores the challenge-platform script that normal pages load (JAV md 3 10)`() {
        val page = """<h1>Movie</h1><script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script>"""
        assertFalse(Cloudflare.isBlocked(response(page), Cloudflare.CHALLENGE_PAGE))
        // The sites whose Node client does match it keep doing so.
        assertTrue(Cloudflare.isBlocked(response(page), Cloudflare.PLATFORM_OR_JUST_A_MOMENT))
    }

    @Test
    fun `the cf-mitigated header counts only where the Node client reads it`() {
        val r = response("<h1>ok</h1>", 200, "cf-mitigated", "challenge")
        assertTrue(Cloudflare.isBlocked(r, Cloudflare.CHALLENGE_PAGE))
        assertFalse(Cloudflare.isBlocked(r, Cloudflare.CHALLENGE_PAGE, checkHeader = false))
    }

    @Test
    fun `hanime and hentaibros variants, scanning only the start of the page`() {
        assertTrue(Cloudflare.isBlocked(response("<title>Attention Required!"), Cloudflare.CHALLENGE_OR_ATTENTION))
        assertTrue(Cloudflare.isBlocked(response("Verify you are human"), Cloudflare.CHALLENGE_ATTENTION_OR_VERIFY))
        assertFalse(Cloudflare.isBlocked(response("Verify you are human"), Cloudflare.CHALLENGE_OR_ATTENTION))
        val late = "x".repeat(4_000) + "<title>Just a moment"
        assertFalse(Cloudflare.isBlocked(response(late), Cloudflare.CHALLENGE_OR_ATTENTION, scanChars = 4_000))
        assertTrue(Cloudflare.isBlocked(response(late), Cloudflare.CHALLENGE_OR_ATTENTION))
    }
}
