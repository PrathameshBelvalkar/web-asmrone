package app.echo.android.feature.asmr

import app.cash.turbine.test
import app.echo.android.feature.asmr.results.AsmrResultsViewModel
import app.echo.android.feature.asmr.results.ResultsFilter
import app.echo.android.feature.asmr.search.AsmrSearchViewModel
import app.echo.android.testing.FakeLibrary
import app.echo.android.testing.FakePlaylists
import app.echo.android.testing.MainDispatcherRule
import app.echo.android.ui.readableQuery
import app.echo.data.fake.FakeAsmrRepository
import app.echo.data.fake.FakeConfig
import app.echo.data.fake.FakePlayerController
import app.echo.data.model.Artist
import app.echo.data.model.AsmrSearchResults
import app.echo.data.model.Work
import app.echo.data.repository.AsmrRepository
import app.echo.data.repository.ErrorKind
import kotlinx.coroutines.flow.flow
import app.echo.data.model.PlaylistPrivacy
import app.echo.data.model.Section
import app.echo.data.repository.Load
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AsmrSearchViewModelsTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `1_2 shows trending and recent, suggestions only while typing`() = runTest {
        val library = FakeLibrary().apply { addSearch(Section.ASMR, "Circle Aoi") }
        val vm = AsmrSearchViewModel(FakeAsmrRepository(FakeConfig(latencyMs = 0)), library)
        vm.state.test {
            var s = awaitItem()
            while (s.trending.isEmpty() || s.recent.isEmpty()) s = awaitItem()
            assertEquals(listOf("Circle Aoi"), s.recent)
            assertTrue(s.suggestions.isEmpty())
            vm.setQuery("rain")
            while (s.suggestions.isEmpty()) s = awaitItem()
            assertTrue(s.suggestions.all { "rain" in it || " " in it })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `1_2 submitting saves to recent, newest first`() = runTest {
        val library = FakeLibrary().apply { addSearch(Section.ASMR, "Circle Aoi") }
        val vm = AsmrSearchViewModel(FakeAsmrRepository(FakeConfig(latencyMs = 0)), library)
        vm.submit("rain").join()
        assertEquals(listOf("rain", "Circle Aoi"), library.recentSearches(Section.ASMR).first())
        vm.removeRecent("Circle Aoi").join()
        assertEquals(listOf("rain"), library.recentSearches(Section.ASMR).first())
    }

    @Test
    fun `1_3 loads all kinds, filters and matching playlists`() = runTest {
        val playlists = FakePlaylists().apply { create("Rain collection", PlaylistPrivacy.PUBLIC); create("For the train", PlaylistPrivacy.PRIVATE) }
        val vm = AsmrResultsViewModel("rain", FakeAsmrRepository(FakeConfig(latencyMs = 0)), playlists, FakePlayerController(backgroundScope))
        vm.state.test {
            var s = awaitItem()
            while (s.results !is Load.Content) s = awaitItem()
            val r = (s.results as Load.Content).value
            assertTrue(r.works.isNotEmpty() && r.artists.isNotEmpty() && r.tracks.isNotEmpty())
            assertEquals(listOf("Rain collection"), s.playlists.map { it.name })
            vm.setFilter(ResultsFilter.TRACKS)
            while (s.filter != ResultsFilter.TRACKS) s = awaitItem()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `1_3 no matches is empty`() = runTest {
        val vm = AsmrResultsViewModel("zzzz", FakeAsmrRepository(FakeConfig(latencyMs = 0)), FakePlaylists(), FakePlayerController(backgroundScope))
        vm.state.test {
            var s = awaitItem()
            while (s.results == Load.Loading) s = awaitItem()
            assertEquals(Load.Empty, s.results)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `search tokens read as words`() {
        assertEquals("Ear Cleaning", "\$tag:Ear Cleaning\$".readableQuery())
        assertEquals("Maid sleep", " \$tag:Maid\$  sleep".readableQuery())
        assertEquals("rain", "rain".readableQuery())
    }

    /** Three pages of works, no tracks; the second page fails once. */
    private class Paged(private val base: FakeAsmrRepository = FakeAsmrRepository(FakeConfig(latencyMs = 0))) : AsmrRepository by base {
        var failOnce = false
        val pages = mutableListOf<Int>()
        override val searchesTracks = false
        override fun search(query: String, page: Int) = flow<Load<AsmrSearchResults>> {
            emit(Load.Loading)
            pages += page
            if (page == 2 && failOnce) {
                failOnce = false
                emit(Load.Error(ErrorKind.OFFLINE))
            } else {
                emit(Load.Content(AsmrSearchResults(listOf(Work("p$page", "Page $page", "C")), listOf(Artist("a", "A", 1)), emptyList(), hasMore = page < 3)))
            }
        }
    }

    @Test
    fun `1_3 goes on page by page, and can try a failed page again`() = runTest {
        val repo = Paged().apply { failOnce = true }
        val vm = AsmrResultsViewModel("rain", repo, FakePlaylists(), FakePlayerController(backgroundScope))
        vm.state.test {
            var s = awaitItem()
            while (s.results !is Load.Content) s = awaitItem()
            assertEquals(listOf(ResultsFilter.ALL, ResultsFilter.WORKS, ResultsFilter.ARTISTS, ResultsFilter.PLAYLISTS), s.filters)
            vm.loadMore()
            while (!s.moreFailed) s = awaitItem()
            vm.loadMore() // waits for "Try again"
            vm.retryMore()
            while ((s.results as Load.Content).value.works.size < 2) s = awaitItem()
            vm.loadMore()
            while ((s.results as Load.Content).value.hasMore) s = awaitItem()
            val found = (s.results as Load.Content).value
            assertEquals(listOf("p1", "p2", "p3"), found.works.map { it.id })
            assertEquals(3, found.artists.single().workCount)
            vm.loadMore()
            assertEquals(listOf(1, 2, 2, 3), repo.pages)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
