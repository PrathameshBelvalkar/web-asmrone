package app.echo.data

import app.echo.core.SourceError
import app.echo.core.model.manga.MangaCard
import app.echo.core.model.manga.MangaGallery
import app.echo.core.model.manga.MangaIndex
import app.echo.core.model.manga.MangaIndexQuery
import app.echo.core.model.manga.MangaList
import app.echo.core.model.manga.MangaListQuery
import app.echo.core.model.manga.MangaPage
import app.echo.core.model.manga.MangaSort
import app.echo.core.model.manga.MangaSource
import app.echo.core.model.manga.MangaTag
import app.echo.core.model.manga.MangaTagKind
import app.echo.data.model.GalleryTag
import app.echo.data.model.MangaRange
import app.echo.data.model.PageImage
import app.echo.data.model.Tag
import app.echo.data.model.TagKind
import app.echo.data.model.TagSort
import app.echo.data.remote.RemoteMangaRepository
import app.echo.data.repository.ErrorKind
import app.echo.data.repository.Load
import app.echo.services.MangaService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** RemoteMangaRepository: 3hentai's lists and galleries as the screens' models, always through the content rules. */
class RemoteMangaRepositoryTest {
    private class Scripted : MangaSource {
        val lists = mutableListOf<MangaListQuery>()
        val indexes = mutableListOf<MangaIndexQuery>()
        var list: () -> MangaList = { MangaList(null, emptyList(), 1, 1, false) }
        var index = MangaIndex(emptyList(), 1, 1)
        var gallery: MangaGallery? = null
        override suspend fun list(query: MangaListQuery): MangaList { lists += query; return list() }
        override suspend fun index(query: MangaIndexQuery): MangaIndex { indexes += query; return index }
        override suspend fun gallery(id: String): MangaGallery = gallery ?: throw SourceError.NotFound()
    }

    private val source = Scripted()
    private val repo = RemoteMangaRepository(MangaService(source))

    private fun card(id: String, language: String? = "eng", title: String = "Card $id", tagIds: List<Int> = emptyList()) =
        MangaCard(id, title, language, "https://x/$id/thumb.jpg", listOf("https://x/$id/cover.jpg"), null, tagIds)

    private fun tag(kind: MangaTagKind, slug: String, name: String = slug, count: Int? = null) = MangaTag(kind, slug, name, count, null)

    private fun gallery(vararg tags: MangaTag, title: String = "Title") =
        MangaGallery("7", title, null, null, "https://x/c.jpg", listOf("https://x/t.jpg"), listOf(MangaPage(1, "https://x/1.jpg", "https://x/1t.jpg", 1280, 1800)), tags.toList(), "2026-11-18T10:00:00Z", null)

    private suspend fun <T> Flow<Load<T>>.result(): Load<T> = last()
    private suspend fun <T> Flow<Load<T>>.value(): T = (last() as Load.Content).value

    @Test
    fun `browse asks for new, popular and a language's own list`() = runTest {
        source.list = { MangaList(null, listOf(card("1"), card("2", "kor"), card("3", null)), 2, 9, true) }
        val page = repo.browse(0, null, 2).value()
        assertEquals(listOf("EN", "KO", ""), page.items.map { it.language })
        assertEquals(listOf("https://x/1/cover.jpg"), page.items[0].coverFallbacks)
        assertTrue(page.hasMore && page.lastPage == 9 && page.items[0].pageCount == 0)
        repo.browse(1, null, 1).value()
        repo.browse(1, "EN", 3).value()
        assertEquals(
            listOf(MangaListQuery.Browse(MangaSort.NEW, 2), MangaListQuery.Browse(MangaSort.POPULAR, 1), MangaListQuery.ByTag(MangaTagKind.LANGUAGE, "english", MangaSort.POPULAR, 3)),
            source.lists,
        )
    }

    @Test
    fun `search adds the language to the query`() = runTest {
        repo.search(" milf ", "JP", 1).result()
        repo.search("milf", null, 2).result()
        assertEquals(listOf(MangaListQuery.Search("milf language:japanese", 1), MangaListQuery.Search("milf", 2)), source.lists)
    }

    @Test
    fun `a gallery's tags keep the ids of their lists`() = runTest {
        source.gallery = gallery(
            tag(MangaTagKind.TAG, "full-color", "full color"), tag(MangaTagKind.ARTIST, "orita"), tag(MangaTagKind.GROUP, "circle"),
            tag(MangaTagKind.LANGUAGE, "translated"), tag(MangaTagKind.LANGUAGE, "english"), tag(MangaTagKind.CATEGORY, "doujinshi"),
        )
        val g = repo.gallery("7").value()
        assertEquals(listOf(GalleryTag("tag:full-color", "full color")), g.tags)
        assertEquals(listOf(GalleryTag("artist:orita", "orita")), g.artists)
        assertEquals("orita", g.artist)
        assertEquals("EN", g.language)
        assertEquals("Doujinshi", g.category)
        assertEquals("2026-11-18", g.addedOn)
        assertEquals(1, g.pageCount)
        assertEquals(listOf(PageImage(1, "https://x/1.jpg", "https://x/1t.jpg", 1280, 1800)), g.pages)
    }

    @Test
    fun `with no artist, the group is who made it`() = runTest {
        source.gallery = gallery(tag(MangaTagKind.GROUP, "circle"))
        assertEquals("circle", repo.gallery("7").value().artist)
    }

    @Test
    fun `a tag list has its name, its count and its range`() = runTest {
        source.list = { MangaList(tag(MangaTagKind.TAG, "milf", "milf", 900), listOf(card("1")), 1, 4, true) }
        val found = repo.byTag("tag:milf", MangaRange.WEEK, 1).value()
        assertEquals("milf" to 900, found.name to found.count)
        assertEquals(MangaListQuery.ByTag(MangaTagKind.TAG, "milf", MangaSort.WEEK, 1), source.lists.single())
        assertEquals(Load.Error(ErrorKind.NOT_FOUND), repo.byTag("nothing:x", MangaRange.NEW, 1).result())
        source.list = { MangaList(null, emptyList(), 1, 1, false) }
        assertEquals(Load.Empty, repo.byTag("tag:milf", MangaRange.NEW, 1).result())
    }

    @Test
    fun `a page the rules emptied still leads to the next`() = runTest {
        source.list = { MangaList(null, listOf(card("1", tagIds = listOf(MangaService.BLOCKED_TAG_IDS.first()))), 1, 9, true) }
        val page = repo.browse(0, null, 1).value()
        assertTrue(page.items.isEmpty() && page.hasMore)
    }

    @Test
    fun `what the rules refuse is blocked, not missing`() = runTest {
        source.gallery = gallery(tag(MangaTagKind.TAG, "lolicon"))
        assertEquals(Load.Error(ErrorKind.BLOCKED), repo.gallery("7").result())
        assertEquals(Load.Error(ErrorKind.BLOCKED), repo.byTag("tag:shotacon", MangaRange.NEW, 1).result())
        assertEquals(Load.Empty, repo.search("lolicon", null, 1).result())
        assertTrue(source.lists.isEmpty())
    }

    @Test
    fun `the index asks by letter and order`() = runTest {
        source.index = MangaIndex(listOf(tag(MangaTagKind.ARTIST, "orita", "Orita", 5), tag(MangaTagKind.ARTIST, "lolicon")), 1, 3)
        val page = repo.tagIndex(TagKind.ARTIST, 'o', TagSort.AZ, 1).value()
        assertEquals(listOf(Tag("artist:orita", "Orita", 5)), page.items)
        assertTrue(page.hasMore)
        repo.tagIndex(TagKind.TAG, null, TagSort.POPULAR, 3).value().let { assertTrue(!it.hasMore) }
        assertEquals(
            listOf(MangaIndexQuery(MangaTagKind.ARTIST, "o", MangaIndexQuery.Sort.AZ, 1), MangaIndexQuery(MangaTagKind.TAG, null, MangaIndexQuery.Sort.POPULAR, 3)),
            source.indexes,
        )
    }
}
