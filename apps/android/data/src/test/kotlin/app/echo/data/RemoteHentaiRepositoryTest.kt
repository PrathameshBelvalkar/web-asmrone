package app.echo.data

import app.echo.core.model.EchoJson
import app.echo.core.model.hanime.HanimeRecord
import app.echo.core.model.hanime.HanimeRef
import app.echo.data.model.HentaiTagCategory
import app.echo.data.model.HentaiTitle
import app.echo.data.remote.RemoteHentaiRepository
import app.echo.data.repository.ErrorKind
import app.echo.data.repository.Load
import app.echo.services.hanime.Hanime
import app.echo.services.hanime.HanimeCatalogFile
import app.echo.services.hanime.HanimePostsFile
import app.echo.services.hanime.HanimeStore
import app.echo.source.hanime.HanimeMappers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * RemoteHentaiRepository: hanime's catalogue (from the store's files) as the screens' titles, hentaibros' videos as
 * streams, and the service's errors as the H.10 states.
 */
class RemoteHentaiRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val asked = mutableListOf<String>()
    private val pages = mapOf(
        "/videos/hentai/ane-koi-1" to """<span class="badge">FHD 1080p</span><span class="badge">24 min</span><span class="badge">Sub EN</span>
            <script type="application/ld+json">{"duration":"PT24M5S"}</script>""",
        "/ane-koi-episode-2/" to """<h1>Ane Koi episode 2</h1><div data-item="{&quot;sources&quot;:[{&quot;src&quot;:&quot;https://cdn.example/Ane%20Koi%2002.mp4&quot;}]}"></div>""",
    )

    /** Answers the two pages the tests read; anything else is a failure the repository must not need. */
    private val http = OkHttpClient.Builder().addInterceptor(
        Interceptor { chain ->
            val path = chain.request().url.encodedPath
            synchronized(asked) { asked += chain.request().url.host + path }
            val body = pages[path]
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if (body != null) 200 else 599).message("")
                .body((body ?: "").toResponseBody()).build()
        },
    ).build()

    private val now = System.currentTimeMillis()
    private fun iso(daysAgo: Int) = HanimeMappers.isoOfMillis(now - daysAgo * 86_400_000L)

    private fun record(id: Int, slug: String, name: String, tags: List<String> = listOf("hd", "vanilla"), released: String = "2025-10-04T00:00:00.000Z") =
        HanimeRecord(
            id = id, slug = slug, name = name, altTitles = listOf("姉恋"), searchText = name, description = listOf("One.", "Two."),
            poster = "https://hanime-cdn.com/images/posters/$slug.jpg", cover = if (id == 3) "" else "https://hanime-cdn.com/images/covers/$slug.jpg",
            studio = HanimeRef("pink-pineapple", "Pink Pineapple"), tags = tags, releasedAt = released, uploadedAt = iso(id),
            views = 1_000L * id, likes = 90, dislikes = 10, downloads = 5,
        )

    private fun repo(): RemoteHentaiRepository {
        val dir = tmp.newFolder("hanime")
        fun write(name: String, text: String) = File(dir, name).writeText(text)
        write(
            HanimeStore.CATALOG,
            EchoJson.encodeToString(
                HanimeCatalogFile.serializer(),
                HanimeCatalogFile(
                    iso(0), "hash",
                    listOf(
                        record(1, "ane-koi-1", "Ane Koi 1", listOf("hd", "uncensored", "vanilla", "blow job")),
                        record(2, "ane-koi-2", "Ane Koi 2", released = "2026-01-10T00:00:00.000Z"),
                        record(3, "solo-title", "Solo Title", listOf("vanilla", "blow job")),
                        record(4, "no-video-1", "No Video 1"),
                    ),
                    listOf("blocked-one-1"),
                ),
            ),
        )
        write(
            HanimeStore.POSTS,
            EchoJson.encodeToString(HanimePostsFile.serializer(), HanimePostsFile(iso(0), listOf("ane-koi-episode-1", "ane-koi-episode-2", "solo-title"))),
        )
        return RemoteHentaiRepository(Hanime.create(http, dir), clock = { now })
    }

    private suspend fun <T> Flow<Load<T>>.value(): T = (last() as Load.Content).value
    private suspend fun <T> Flow<Load<T>>.error(): ErrorKind = (last() as Load.Error).kind

    @Test
    fun `lists only titles with a video, with their series, season and badges left for the page`() = runTest {
        val all = repo().catalog().value()
        assertEquals(listOf("ane-koi-1", "ane-koi-2", "solo-title"), all.map { it.id })
        val one = all.first { it.id == "ane-koi-1" }
        assertEquals("Ane Koi 1", one.title)
        assertEquals("Pink Pineapple", one.studio)
        assertEquals(2025, one.year)
        assertEquals("Fall 2025", one.season)
        assertEquals("Ane Koi", one.series)
        assertEquals(1, one.episode)
        assertEquals(listOf(1 to "ane-koi-1", 2 to "ane-koi-2"), one.episodes.map { it.number to it.titleId })
        assertEquals("https://hanime-cdn.com/images/posters/ane-koi-2.jpg", one.episodes[1].imageUrl)
        assertTrue(one.uncensored)
        assertEquals(90, one.rating)
        assertEquals("One.\n\nTwo.", one.synopsis)
        assertEquals("https://hanime.tv/videos/hentai/ane-koi-1", one.siteUrl)
        assertNull(one.quality)
        assertEquals(0, one.frames)
        assertEquals("Winter 2026", all.first { it.id == "ane-koi-2" }.season)
        val solo = all.first { it.id == "solo-title" }
        assertNull(solo.series)
        assertNull(solo.coverUrl)
        assertEquals(listOf(1), solo.episodes.map { it.number })
        // Nothing was asked of the sites: the catalogue and the post list come from the files.
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `shows the H10 states for titles without a video, blocked and unknown`() = runTest {
        val repo = repo()
        assertEquals(ErrorKind.NO_VIDEO, repo.title("no-video-1").error())
        assertEquals(ErrorKind.BLOCKED, repo.title("blocked-one-1").error())
        assertEquals(ErrorKind.NOT_FOUND, repo.title("nothing-here").error())
        val t: HentaiTitle = repo.title("ane-koi-1").value()
        assertEquals(listOf("solo-title"), t.similarIds)
    }

    @Test
    fun `reads the title page for badges and length, and plays another episode of the series`() = runTest {
        val repo = repo()
        val d = repo.details("ane-koi-1").value()
        assertEquals(listOf("FHD 1080p", "24 min", "Sub EN"), d.badges)
        assertEquals(24 * 60_000L + 5_000, d.durationMs)
        val stream = repo.stream("ane-koi-1", 2).value()
        assertEquals("https://cdn.example/Ane%20Koi%2002.mp4", stream.request.url)
        assertEquals(listOf("hanime.tv/videos/hentai/ane-koi-1", "hentaibros.net/ane-koi-episode-2/"), asked)
    }

    @Test
    fun `gives Home its keyed shelves and the tags their groups`() = runTest {
        val repo = repo()
        val shelves = repo.home().value()
        assertEquals(listOf("new", "trending", "views", "rating"), shelves.take(4).map { it.key })
        assertEquals("solo-title", shelves.first { it.key == "views" }.items.first().id)
        val tags = repo.tags().value().associate { it.name to it.category }
        assertEquals(HentaiTagCategory.FORMAT, tags["hd"])
        assertEquals(HentaiTagCategory.ACTS, tags["blow job"])
        assertEquals(HentaiTagCategory.STORY, tags["vanilla"])
        // Same score: the more viewed first.
        assertEquals(listOf("Ane Koi 2", "Ane Koi 1"), repo.search("ane").value().map { it.title })
    }
}
