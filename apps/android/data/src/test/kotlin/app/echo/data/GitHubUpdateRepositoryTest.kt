package app.echo.data

import app.echo.core.http.EchoHttp
import app.echo.core.update.GitHubReleases
import app.echo.data.remote.GitHubUpdateRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GitHubUpdateRepositoryTest {
    private var status = 200
    private val http = EchoHttp.shared().newBuilder().addInterceptor(
        Interceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("")
                .body(RELEASES.toResponseBody("application/json".toMediaType())).build()
        },
    ).build()
    private val settings = MemorySettings()

    private fun repo(installed: String) =
        GitHubUpdateRepository(GitHubReleases(http, "o/r", "https://api.test".toHttpUrl()), settings, installed, now = { 42L })

    @Test
    fun `stable offers the newest release and keeps the installed one's notes`() = runTest {
        val repo = repo("1.0.0")
        repo.check()
        val feed = repo.feed.value
        assertEquals("1.1.0", feed.available?.version)
        assertEquals(29.0f, feed.available!!.sizeMb)
        assertEquals("https://dl/1.1.0.apk", feed.available!!.apkUrl)
        assertEquals(listOf("1.1.0", "1.0.0"), feed.history.map { it.version })
        assertEquals(listOf("first"), feed.installed.notes)
        assertEquals(42L, settings.settings.first().updates.lastCheckedAt)
        assertFalse(feed.checking)
    }

    @Test
    fun `nothing newer means no offer`() = runTest {
        val repo = repo("1.1.0")
        repo.check()
        assertNull(repo.feed.value.available)
    }

    @Test
    fun `a failed check keeps the last answer and says why`() = runTest {
        val repo = repo("1.0.0")
        repo.check()
        status = 500
        repo.check()
        assertEquals("1.1.0", repo.feed.value.available?.version)
        assertNotNull(repo.feed.value.error)
        assertFalse(repo.feed.value.checking)
    }

    private companion object {
        fun release(tag: String, pre: Boolean, note: String) =
            """{"tag_name":"$tag","prerelease":$pre,"published_at":"2026-12-03T10:00:00Z","body":"## Changelog\n\n- $note",""" +
                """"assets":[{"name":"x.apk","size":29000000,"browser_download_url":"https://dl/${tag.removePrefix("android-v")}.apk"}]}"""

        val RELEASES = listOf(
            release("android-v1.2.0-beta.1", true, "beta"),
            release("android-v1.1.0", false, "second"),
            release("android-v1.0.0", false, "first"),
        ).joinToString(",", "[", "]")
    }
}
