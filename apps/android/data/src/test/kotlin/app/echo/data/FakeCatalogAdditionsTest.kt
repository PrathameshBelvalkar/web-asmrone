package app.echo.data

import app.cash.turbine.test
import app.echo.core.model.music.StreamRequest
import app.echo.data.fake.FakeAsmrRepository
import app.echo.data.fake.FakeCatalog
import app.echo.data.fake.FakeConfig
import app.echo.data.fake.FakeHentaiRepository
import app.echo.data.fake.FakeJavRepository
import app.echo.data.fake.FakeMangaRepository
import app.echo.data.model.HentaiFilter
import app.echo.data.model.HentaiOrder
import app.echo.data.model.IdolFacet
import app.echo.data.model.IdolFilter
import app.echo.data.model.IdolOrder
import app.echo.data.model.TagKind
import app.echo.data.model.TagSort
import app.echo.data.repository.ErrorKind
import app.echo.data.repository.Load
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The repository methods Phase 2 adds, as the fake catalogue serves them (docs/android/coding.md Phase 2). */
class FakeCatalogAdditionsTest {
    private val config = FakeConfig(latencyMs = 0)

    /** The state after Loading. */
    private suspend fun <T> Flow<Load<T>>.result(): Load<T> {
        var result: Load<T> = Load.Loading
        test {
            assertEquals(Load.Loading, awaitItem())
            result = awaitItem()
            awaitComplete()
        }
        return result
    }

    private fun <T> Load<T>.value(): T = (this as Load.Content).value

    @Test
    fun `asmr streams are the stand-in HLS stream`() = runTest {
        val track = FakeCatalog.works.first().tracks.first()
        val stream = FakeAsmrRepository(config).stream(track).result().value()
        assertEquals(StreamRequest(FakeCatalog.SAMPLE_VIDEO_URL, type = StreamRequest.Type.HLS), stream)
        assertEquals(Load.Error(ErrorKind.NOT_FOUND), FakeAsmrRepository(config).stream(track.copy(id = "nope")).result())
    }

    @Test
    fun `manga pages and index pages`() = runTest {
        val repo = FakeMangaRepository(config)
        val gallery = FakeCatalog.galleries.first()
        val pages = repo.pages(gallery.id).result().value()
        assertEquals((1..gallery.pageCount).toList(), pages.map { it.number })

        val b = repo.tagIndex(TagKind.ARTIST, 'b', TagSort.AZ, 1).result().value()
        assertTrue(b.items.isNotEmpty() && b.items.all { it.name.startsWith("B") })
        assertEquals(b.items.map { it.name }.sorted(), b.items.map { it.name })

        val all = repo.tagIndex(TagKind.ARTIST, null, TagSort.POPULAR, 1).result().value()
        assertEquals(30, all.items.size)
        assertTrue(all.hasMore)
        assertEquals(all.items.sortedByDescending { it.count }, all.items)
        assertEquals(Load.Empty, repo.tagIndex(TagKind.ARTIST, null, TagSort.AZ, 99).result())
    }

    @Test
    fun `idols by cup and debut year, in the order asked`() = runTest {
        val repo = FakeJavRepository(config)
        val g = repo.idols(IdolFilter(facets = mapOf(IdolFacet.CUP_SIZE to setOf("g"))), 1).result().value()
        assertEquals(setOf("Aoi Mizuno", "Sora Amane"), g.items.map { it.name }.toSet())
        val years = 2018..2020
        val recent = repo.idols(IdolFilter(order = IdolOrder.AZ, debutYears = years), 1).result().value()
        assertTrue(recent.items.all { it.debutYear in years })
        assertEquals(recent.items.sortedBy { it.name }, recent.items)
        assertFalse(recent.hasMore)
    }

    @Test
    fun `movie streams, and none yet for an upcoming movie`() = runTest {
        val repo = FakeJavRepository(config)
        val stream = repo.stream("m1").result().value()
        assertEquals(StreamRequest.Type.HLS, stream.request.type)
        assertEquals(Load.Error(ErrorKind.NO_VIDEO), repo.stream("u1").result())
        assertEquals(Load.Error(ErrorKind.NOT_FOUND), repo.stream("nope").result())
        val movie = FakeCatalog.movies.first()
        assertEquals(movie.code, movie.dvdId)
        assertEquals(movie.id, movie.slug)
    }

    @Test
    fun `hentai details, filtered pages and episode streams`() = runTest {
        val repo = FakeHentaiRepository(config)
        val title = FakeCatalog.hentaiTitles.first()
        val details = repo.details(title.id).result().value()
        assertTrue(details.badges.first() == title.quality && details.badges.any { it.endsWith(" min") })

        val studio = title.studio
        val page = repo.filtered(HentaiFilter(studios = setOf(studio), order = HentaiOrder.VIEWS), 1).result().value()
        assertTrue(page.items.isNotEmpty() && page.items.all { it.studio == studio })
        assertEquals(page.items.sortedByDescending { it.views }, page.items)
        assertEquals(Load.Empty, repo.filtered(HentaiFilter(query = "zzz-no-such-title"), 1).result())

        assertEquals(StreamRequest.Type.HLS, repo.stream(title.id, 1).result().value().request.type)
        assertEquals(Load.Error(ErrorKind.NO_VIDEO), repo.stream(title.id, 99).result())
    }

    @Test
    fun `the H 10 sample ids fail the same way everywhere`() = runTest {
        val repo = FakeHentaiRepository(config)
        repo.details(FakeHentaiRepository.BLOCKED).test {
            assertEquals(Load.Error(ErrorKind.BLOCKED), awaitItem())
            awaitComplete()
        }
        repo.stream(FakeHentaiRepository.BUSY, 1).test {
            assertEquals(Load.Error(ErrorKind.BUSY), awaitItem())
            awaitComplete()
        }
    }
}
