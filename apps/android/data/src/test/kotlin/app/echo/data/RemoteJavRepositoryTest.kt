package app.echo.data

import app.echo.core.Clock
import app.echo.data.model.IdolFacet
import app.echo.data.model.IdolFilter
import app.echo.data.model.IdolOrder
import app.echo.data.model.MovieKind
import app.echo.data.model.MovieOrder
import app.echo.data.remote.RemoteJavRepository
import app.echo.data.repository.ErrorKind
import app.echo.data.repository.Load
import app.echo.services.JavService
import app.echo.services.JavStreamService
import app.echo.source.javdatabase.JavdatabaseSource
import app.echo.source.javdatabase.JavdatabaseTimes
import app.echo.source.javguru.JavguruClient
import app.echo.source.javguru.JavguruTimes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * RemoteJavRepository: javdatabase's pages (through JavService) as the screens' movies, lists and idols, with ids the
 * screens can open again, and the services' errors as load states.
 */
class RemoteJavRepositoryTest {
    private val asked = mutableListOf<String>()
    private val pages = mutableMapOf<String, String>()

    /** Answers the pages a test set up (by host + path); anything else is a 599 the repository must not need. */
    private val http = OkHttpClient.Builder().addInterceptor(
        Interceptor { chain ->
            val url = chain.request().url
            val key = url.host + url.encodedPath
            synchronized(asked) { asked += key + (url.encodedQuery?.let { "?$it" } ?: "") }
            val body = pages[key]
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if (body != null) 200 else 599).message("")
                .header("Content-Type", if (key.contains("wp-json")) "application/json" else "text/html")
                .body((body ?: "").toResponseBody()).build()
        },
    ).build()

    private val clock = Clock { NOW }
    private val jav = JavService(JavdatabaseSource(http, JavdatabaseTimes(0, 60_000, 60_000, 60_000), clock), clock = clock)
    private val repo = RemoteJavRepository(jav, JavStreamService(jav, JavguruClient(http, JavguruTimes(0, 0), clock), clock = clock))

    private suspend fun <T> Flow<Load<T>>.result(): Load<T> = last()
    private fun <T> Load<T>.value(): T = (this as? Load.Content)?.value ?: error("expected content, got $this")

    private fun moviePage(slug: String, date: String = "2026-10-01") {
        pages["$SITE/movies/$slug/"] = """<html><body><main><h1>${slug.uppercase()} - A movie</h1>
            <div id="poster-container"><img src="https://www.javdatabase.com/covers/full/xx/${slug}pl.webp"></div>
            <p class="mb-1"><b>Title: </b>A movie</p>
            <p class="mb-1"><b>DVD ID: </b>${slug.uppercase()}</p>
            <p class="mb-1"><b>Release Date: </b>$date</p>
            <p class="mb-1"><b>Runtime: </b>120 min.</p>
            <p class="mb-1"><b>Studio: </b><a href="https://www.javdatabase.com/studios/s1/">S1 No.1 Style</a></p>
            <p class="mb-1"><b>Director: </b><a href="https://www.javdatabase.com/directors/jo-nishihara/">Jo Nishihara</a></p>
            <p class="mb-1"><b>Genre(s): </b><a href="https://www.javdatabase.com/genres/drama/">Drama</a>, <a href="https://www.javdatabase.com/genres/4k/">4K</a></p>
            </main></body></html>"""
    }

    @Test
    fun `a movie opens by kind and slug, with its lists as 3_5 filters`() = runTest {
        moviePage("abc-123")
        val movie = repo.movie("censored:abc-123").result().value()
        assertEquals("censored:abc-123", movie.id)
        assertEquals("ABC-123", movie.code)
        assertEquals(120, movie.durationMin)
        assertEquals("studio:s1", movie.studioId)
        assertEquals("director:jo-nishihara", movie.directorId)
        assertEquals(listOf("genre:drama", "genre:4k"), movie.genreTags.map { it.id })
        assertEquals("https://www.javdatabase.com/covers/full/xx/abc-123pl.webp", movie.coverFullUrl)
        assertTrue(movie.censored)
    }

    @Test
    fun `an id that is not kind and slug is not found, and nothing is asked`() = runTest {
        assertEquals(Load.Error(ErrorKind.NOT_FOUND), repo.movie("m1").result())
        assertEquals(Load.Error(ErrorKind.NOT_FOUND), repo.movieList("all", 1).result())
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `a studio list reads the studio's page`() = runTest {
        pages["$SITE/studios/s1/"] = "<html><body><main><h1>S1 No.1 Style</h1></main></body></html>"
        repo.movieList("studio:s1", 1).result()
        assertEquals(listOf("$SITE/studios/s1/"), asked)
    }

    @Test
    fun `3_4 asks for the kind and the source's sort`() = runTest {
        repo.movies(MovieKind.UNCENSORED, MovieOrder.TOP_RATED, 2).result()
        val url = asked.single()
        assertTrue(url, url.startsWith("$SITE/uncensored/page/2/"))
        assertTrue(url, "_sort_=" in url)
    }

    @Test
    fun `idol facets go to the source in its own order, whatever order they were tapped in`() = runTest {
        val filter = IdolFilter(
            order = IdolOrder.NAME,
            facets = mapOf(IdolFacet.HAIR_COLOR to setOf("brown", "black"), IdolFacet.CUP_SIZE to setOf("g", "e")),
            debutYears = 2018..2020,
        )
        repo.idols(filter, 1).result()
        val query = asked.single().substringAfter('?')
        assertTrue(query, query.startsWith("_cup_size=e%2Cg&_hair_color=black%2Cbrown&_debut_year=2018.00%2C2020.00&_sort_="))
    }

    @Test
    fun `an empty search asks nothing`() = runTest {
        assertEquals(Load.Empty, repo.search("  ", MovieKind.CENSORED, 1).result())
        assertEquals(Load.Empty, repo.searchIdols("", 1).result())
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `a movie jav guru has no post for has no video`() = runTest {
        moviePage("abc-124")
        pages["jav.guru/wp-json/wp/v2/posts"] = "[]"
        assertEquals(Load.Error(ErrorKind.NO_VIDEO), repo.stream("censored:abc-124").result())
    }

    private companion object {
        const val SITE = "www.javdatabase.com"

        /** 2026-11-16 at noon in Japan. */
        val NOW: Long = Instant.parse("2026-11-16T03:00:00Z").toEpochMilli()
    }
}
