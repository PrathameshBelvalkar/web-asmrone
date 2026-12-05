package app.echo.core.update

import app.echo.core.SourceError
import app.echo.core.http.EchoHttp
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppVersionTest {
    private fun v(s: String) = AppVersion.parse(s)!!

    @Test
    fun `parses plain, v-prefixed and pre-release versions, refuses the rest`() {
        assertEquals(AppVersion(1, 2, 3), v("1.2.3"))
        assertEquals(AppVersion(1, 2, 3), v("v1.2.3"))
        assertEquals(AppVersion(1, 2, 0, "beta.1"), v("1.2.0-beta.1"))
        listOf("", "1.2", "1.2.3.4", "abc", "1.2.x").forEach { assertNull(AppVersion.parse(it), it) }
    }

    @Test
    fun `orders by numbers, a pre-release before its release`() {
        val sorted = listOf("1.10.0", "1.2.0", "1.2.0-beta.10", "1.2.0-beta.2", "0.9.9", "1.2.0-rc.1", "2.0.0").map(::v).sorted()
        assertEquals(listOf("0.9.9", "1.2.0-beta.2", "1.2.0-beta.10", "1.2.0-rc.1", "1.2.0", "1.10.0", "2.0.0"), sorted.map { it.toString() })
    }
}

class ReleaseNotesTest {
    private val body = """
        <p align="center"><img src="x"></p>

        ## Changelog

        Since android-v1.0.0:

        - 5i: Theater gestures: swipe to seek ([586f8f39](https://github.com/o/r/commit/586f8f39))
        - Fix **bold** and `code` in [the reader](https://x) ([971f007c](https://github.com/o/r/commit/971f007c))

        **Full changelog**: https://github.com/o/r/compare/android-v1.0.0...android-v1.1.0

        ## Download

        - not a change

        ```
        ABCDEF0123456789abcdef0123456789abcdef0123456789abcdef0123456789  NekoHub-1.1.0-android.apk
        ```
    """.trimIndent()

    @Test
    fun `takes only the changelog bullets, as plain text`() {
        assertEquals(
            listOf("5i: Theater gestures: swipe to seek", "Fix bold and code in the reader"),
            ReleaseNotes.changelog(body),
        )
    }

    @Test
    fun `finds the apk's checksum`() {
        assertEquals("abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789", ReleaseNotes.sha256(body, "NekoHub-1.1.0-android.apk"))
        assertNull(ReleaseNotes.sha256(body, "other.apk"))
    }
}

class GitHubReleasesTest {
    private val server = MockWebServer()
    private val github get() = GitHubReleases(EchoHttp.shared(), "o/r", server.url("/"))

    @BeforeEach fun start() = server.start()

    @AfterEach fun stop() = server.close()

    private fun release(tag: String, draft: Boolean = false, pre: Boolean = false, apk: Boolean = true) = """
        {"tag_name":"$tag","draft":$draft,"prerelease":$pre,"published_at":"2026-12-01T10:00:00Z","body":"## Changelog\n\n- change in $tag",
         "assets":[${if (apk) """{"name":"NekoHub-x-android.apk","size":20000000,"browser_download_url":"https://dl/$tag.apk"}""" else ""}]}
    """.trimIndent()

    private val releases = listOf(
        release("v2.1.0"), // Mac
        release("tools-1", pre = true),
        release("android-v1.3.0", draft = true),
        release("android-v1.2.0-beta.1", pre = true),
        release("android-v1.1.0"),
        release("android-v1.0.0"),
        release("android-v0.9.0", apk = false),
    ).joinToString(",", "[", "]")

    @Test
    fun `reads published android releases with an apk, newest first`() = runTest {
        server.enqueue(MockResponse(body = releases))
        val list = github.android()
        assertEquals(listOf("1.2.0-beta.1", "1.1.0", "1.0.0"), list.map { it.version.toString() })
        assertEquals("/repos/o/r/releases?per_page=50", server.takeRequest().target)
        assertEquals(listOf("change in android-v1.1.0"), list[1].notes)
        assertEquals("https://dl/android-v1.1.0.apk", list[1].apkUrl)
        assertTrue(list[0].prerelease)
    }

    @Test
    fun `offers the newest release, never a pre-release`() {
        val list = GitHubReleases.parse(releases)
        val stable = list.check(AppVersion(1, 0, 0))
        assertEquals("1.1.0", stable.available?.version.toString())
        assertEquals(listOf("1.1.0", "1.0.0"), stable.history.map { it.version.toString() })
        assertNull(list.check(AppVersion(1, 1, 0)).available)
    }

    @Test
    fun `a rate limit is busy, other errors are upstream`() = runTest {
        server.enqueue(MockResponse(code = 403))
        server.enqueue(MockResponse(code = 500))
        assertFailsWith<SourceError.Busy> { github.android() }
        assertFailsWith<SourceError.Upstream> { github.android() }
    }
}
