package app.echo.core.model

import app.echo.core.model.hanime.HanimeDetails
import app.echo.core.model.hanime.HanimeRecord
import app.echo.core.model.hanime.HanimeTagArt
import app.echo.core.model.jav.JavGenreGroup
import app.echo.core.model.jav.JavIdol
import app.echo.core.model.jav.JavIdolCard
import app.echo.core.model.jav.JavList
import app.echo.core.model.jav.JavMovie
import app.echo.core.model.jav.JavMovieList
import app.echo.core.model.jav.JavNewsItem
import app.echo.core.model.jav.JavNewsPost
import app.echo.core.model.manga.MangaGallery
import app.echo.core.model.manga.MangaIndex
import app.echo.core.model.manga.MangaList
import app.echo.core.testing.Goldens
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

/**
 * The core models have the same shape as the TypeScript ones: every golden whose parser returns a core
 * model decodes into the Kotlin class with no unknown field, and encodes back to the same JSON.
 */
class ModelGoldenShapeTest {
    /** Strict: a field the Kotlin model lacks fails the decode. */
    private val strict = Json(EchoJson) { ignoreUnknownKeys = false }

    private class Case(val source: String, val fixture: String, val parser: String, val serializer: KSerializer<*>)

    private val cases = buildList {
        fun add(source: String, fixture: String, parser: String, s: KSerializer<*>) = add(Case(source, fixture, parser, s))

        listOf("browse-page-1.html", "tag-yuri.html", "search-english.html").forEach {
            add("threehentai", it, "parseListing", MangaList.serializer())
        }
        add("threehentai", "reader-699591-1.html", "parseReaderPage", MangaGallery.serializer())
        add("threehentai", "gallery-699591.html", "parseGalleryPage", MangaGallery.serializer())
        add("threehentai", "tags-index.html", "parseIndexPage", MangaIndex.serializer())

        listOf("movies-page-1.html", "uncensored-page-1.html", "genre-creampie.html", "studio-kawaii.html", "search-movies.html")
            .forEach { add("javdatabase", it, "parseMovieList", JavMovieList.serializer()) }
        listOf("idols-page-1.html", "idols-cup-g.html", "search-idols.html").forEach {
            add("javdatabase", it, "parseIdolList", JavList.serializer(JavIdolCard.serializer()))
        }
        listOf("movie-fns-206.html", "movie-savr-1268.html", "movie-uncensored.html").forEach {
            add("javdatabase", it, "parseMoviePage", JavMovie.serializer())
        }
        listOf("idol-hikaru-nagi.html", "idol-yua-mikami-featured.html").forEach {
            add("javdatabase", it, "parseIdolPage", JavIdol.serializer())
        }
        add("javdatabase", "genres.html", "parseGenresPage", ListSerializer(JavGenreGroup.serializer()))
        listOf("blog-page-1.html", "category-new-jav-debuts.html").forEach {
            add("javdatabase", it, "parseNewsList", JavList.serializer(JavNewsItem.serializer()))
        }
        listOf("post-top-movies.html", "post-new-debuts.html").forEach {
            add("javdatabase", it, "parseNewsPost", JavNewsPost.serializer())
        }

        add("hanime", "catalog.json", "toRecord", ListSerializer(HanimeRecord.serializer()))
        add("hanime", "title-ane-koi-1.html", "parseTitlePage", HanimeDetails.serializer())
        add("hanime", "browse.html", "parseBrowseTags", MapSerializer(String.serializer(), HanimeTagArt.serializer()))
    }

    @TestFactory
    fun `core models round-trip the TypeScript goldens`() = cases.map { c ->
        DynamicTest.dynamicTest("${c.source}/${c.fixture} → ${c.parser}") {
            @Suppress("UNCHECKED_CAST")
            val serializer = c.serializer as KSerializer<Any>
            val golden = Goldens.read(c.source, c.fixture, c.parser)
            val decoded = strict.decodeFromJsonElement(serializer, golden)
            Goldens.assertMatches(c.source, c.fixture, c.parser, EchoJson.encodeToJsonElement(serializer, decoded))
        }
    }
}
