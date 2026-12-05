package app.echo.android.feature.manga

import app.echo.android.feature.manga.browse.MangaBrowseViewModel
import app.echo.android.testing.FakeLibrary
import app.echo.android.testing.MainDispatcherRule
import app.echo.android.feature.manga.gallery.MangaGalleryViewModel
import app.echo.data.fake.FakeCatalog
import app.echo.data.fake.FakeConfig
import app.echo.data.fake.FakeMangaRepository
import app.echo.data.model.ReaderSettings
import app.echo.data.model.ReadingMode
import app.echo.android.feature.manga.search.MangaSearchViewModel
import app.echo.data.model.Section
import app.echo.data.model.TagKind
import app.echo.data.model.TagSort
import app.echo.data.model.TapZones
import app.echo.data.repository.GalleryReaderPrefs
import app.echo.data.repository.Load
import app.echo.data.repository.withOverrides
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MangaScreensTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `the language filter keeps only galleries in that language`() = runTest {
        val vm = MangaBrowseViewModel(FakeMangaRepository(FakeConfig(latencyMs = 0)), FakeLibrary())
        vm.setLanguage(MangaLanguage.ENGLISH)
        val list = vm.state.first { it.language == MangaLanguage.ENGLISH && it.galleries.list.isNotEmpty() }.galleries.list
        assertTrue(list.all { it.language == "EN" })
    }

    private fun index(sort: TagSort) = MangaIndexViewModel(TagKind.TAG, FakeMangaRepository(FakeConfig(latencyMs = 0)), sort)

    @Test
    fun `A to Z shows one letter's names at a time`() = runTest {
        val vm = index(TagSort.AZ)
        vm.setLetter('b')
        val names = vm.state.first { it.letter == 'b' && it.names.list.isNotEmpty() }.names.list
        assertTrue(names.all { it.name.lowercase().startsWith("b") })
    }

    @Test
    fun `Popular is by gallery count, whatever the letter`() = runTest {
        val names = index(TagSort.POPULAR).state.first { it.names.list.isNotEmpty() }.names.list
        assertEquals(names.sortedByDescending { it.count }, names)
        assertTrue(names.map { it.name.first() }.distinct().size > 1)
    }

    @Test
    fun `the query finds names, ignoring case`() = runTest {
        val vm = index(TagSort.POPULAR)
        val some = vm.state.first { it.names.list.isNotEmpty() }.names.list.first().name
        vm.setQuery(some.uppercase())
        val found = vm.state.first { it.query.isNotEmpty() && it.names.list.isNotEmpty() && it.names.list.all { t -> t.name.contains(some, ignoreCase = true) } }
        assertEquals(some, found.names.list.first().name)
    }

    @Test
    fun `a search that finds something is kept, one that finds nothing is not`() = runTest {
        val library = FakeLibrary()
        val vm = MangaSearchViewModel(FakeMangaRepository(FakeConfig(latencyMs = 0)), library)
        vm.submit("qzxqzx")
        vm.state.first { it.results?.items is Load.Empty }
        assertEquals(emptyList<String>(), library.recentSearches(Section.MANGA).first())
        val title = FakeCatalog.galleries.first().title
        vm.submit(" $title ")
        vm.state.first { title in it.recent }
        vm.removeRecent(title)
        vm.state.first { it.recent.isEmpty() }
    }

    @Test
    fun `a bookmark is kept in the library`() = runTest {
        val library = FakeLibrary()
        val manga = FakeMangaRepository(FakeConfig(latencyMs = 0))
        val id = FakeCatalog.galleries.first().id
        val vm = MangaGalleryViewModel(id, manga, library)
        vm.state.first { it.gallery is Load.Content }
        vm.toggleBookmark()
        vm.state.first { it.bookmarked }
        assertEquals(listOf(id), library.bookmarks.first().map { it.id })
        vm.toggleBookmark()
        vm.state.first { !it.bookmarked }
    }

    @Test
    fun `a gallery's overrides replace only the fields they set`() {
        val defaults = ReaderSettings(readingMode = ReadingMode.PAGED_RTL, tapZones = TapZones.DEFAULT, cropBorders = false)
        val merged = defaults.withOverrides(GalleryReaderPrefs(mode = ReadingMode.PAGED_LTR, cropBorders = true))
        assertEquals(ReadingMode.PAGED_LTR, merged.readingMode)
        assertTrue(merged.cropBorders)
        assertEquals(TapZones.DEFAULT, merged.tapZones)
        assertEquals(defaults, defaults.withOverrides(null))
    }
}
