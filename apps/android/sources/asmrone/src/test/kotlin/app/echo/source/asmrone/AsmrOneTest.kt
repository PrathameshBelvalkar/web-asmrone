package app.echo.source.asmrone

import app.echo.core.lyrics.LyricsParser
import app.echo.core.SourceError
import app.echo.core.model.music.Album
import app.echo.core.model.music.Lyric
import app.echo.core.model.music.LyricLine
import app.echo.core.model.music.QuickSearchItem
import app.echo.core.model.music.Shelf
import app.echo.core.model.music.SourceSettings
import app.echo.core.model.music.Streamable
import app.echo.core.model.music.StreamableType
import app.echo.core.model.music.Track
import app.echo.core.testing.AsmrFixtures
import app.echo.core.testing.jsonResponse
import app.echo.core.testing.mockSitesClient
import app.echo.core.translation.GtxTranslator
import app.echo.core.translation.ListTranslator
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonArray
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Ported from tests/unit/lyrics-and-tree.test.ts and the phone's cases of tests/integration/extension.test.ts (the
// settings page, likes, server playlists, login and radio stay with the desktop app).
class AsmrOneTest {
    // --- LRC / WebVTT ---

    @Test
    fun `LRC gives every timestamp on a line the same text and chains end times`() {
        assertEquals(
            listOf(LyricLine("Hello", 1000, 3500), LyricLine("Hello", 3500, 5000), LyricLine("World", 5000, 10000)),
            LyricsParser.parseLrc("[00:01.00][00:03.50]Hello\n[00:05.00]World\n"),
        )
    }

    @Test
    fun `LRC skips lines with no text and keeps leading spaces after the timestamp`() {
        assertEquals(listOf(LyricLine("  spaced", 2000, 7000)), LyricsParser.parseLrc("[00:01.00]\n[00:02.00]  spaced"))
    }

    @Test
    fun `WebVTT parses cues and ignores the header and index lines`() {
        val vtt = "WEBVTT\n\n1\n00:01.000 --> 00:03.000\nHello\nthere\n\n2\n00:04.000 --> 00:06.000\nBye\n"
        assertEquals(listOf(LyricLine("Hello\nthere", 1000, 3000), LyricLine("Bye", 4000, 6000)), LyricsParser.parseWebVtt(vtt))
    }

    @Test
    fun `WebVTT ignores cue settings after the end time`() {
        val vtt = "WEBVTT\n\n00:01.000 --> 00:02.500 align:start position:10%\nLine\n"
        assertEquals(listOf(LyricLine("Line", 1000, 2500)), LyricsParser.parseWebVtt(vtt))
    }

    @Test
    fun `parseTimeToMillis reads MM-SS and HH-MM-SS, padding short millisecond parts, and rejects malformed times`() {
        assertEquals(62_500, LyricsParser.parseTimeToMillis("01:02.5"))
        assertEquals(3_602_123, LyricsParser.parseTimeToMillis("01:00:02.123"))
        assertEquals(2000, LyricsParser.parseTimeToMillis("00:02"))
        assertFailsWith<IllegalArgumentException> { LyricsParser.parseTimeToMillis("12") }
        assertFailsWith<IllegalArgumentException> { LyricsParser.parseTimeToMillis("a:b") }
    }

    // --- media tree ---

    private val file = FileFields("h", FolderWork(1, "s", "t"), "w", "https://cdn/h", "https://cdn/dl/h", 1.0)
    private fun audio(title: String, hash: String = title) =
        AudioNode(title, file.copy(hash = hash, mediaStreamUrl = "https://cdn/$hash", mediaDownloadUrl = "https://cdn/dl/$hash"), null, 1.0)
    private fun folder(title: String, vararg children: MediaNode) = FolderNode(title, children.toMutableList())

    private val tree = folder(
        "root",
        folder("Disc", audio("intro.wav", "h1"), folder("mp3", audio("a.mp3", "h2"), audio("b.mp3", "h3"))),
        folder("extras", folder("deep", folder("deeper", audio("z.wav", "h4")))),
    )

    @Test
    fun `finds the mp3 folder, or else the folder with the most audio`() {
        assertEquals("Disc/mp3", MediaTree.findMainAudioFolder(tree))
        assertEquals("x", MediaTree.findMainAudioFolder(folder("root", folder("x", audio("one.wav", "q1")))))
    }

    @Test
    fun `lists every folder with audio, with its path`() {
        assertEquals(
            listOf("Disc" to 1, "Disc / mp3" to 2, "extras / deep / deeper" to 1),
            MediaTree.audioFolders(tree).map { (path, f) -> path to MediaTree.getAllAudioFiles(f, false).size },
        )
        assertEquals(listOf("" to 1), MediaTree.audioFolders(folder("root", audio("a.mp3"))).map { it.first to it.second.children.size })
    }

    @Test
    fun `getFolder stops at the last valid ancestor`() {
        assertEquals("Disc", MediaTree.getFolder(tree, "Disc/missing/deeper").title)
        assertEquals("root", MediaTree.getFolder(tree, "").title)
    }

    @Test
    fun `recursive audio listing returns each file once, including deep ones`() {
        assertEquals(listOf("a.mp3", "b.mp3", "intro.wav", "z.wav"), MediaTree.getAllAudioFiles(tree, true).map { it.title }.sorted())
    }

    @Test
    fun `findFile matches translated or original titles, depth first`() {
        assertTrue(MediaTree.findFile(tree, "z.wav") is AudioNode)
        assertNull(MediaTree.findFile(tree, "nope"))
    }

    @Test
    fun `applyTranslations rewrites audio and folder titles only, on a copy`() {
        val copy = MediaTree.deepCopy(tree)
        MediaTree.applyTranslations(copy, mapOf("intro.wav" to "Intro", "Disc" to "Disk"))
        assertTrue("Intro" in MediaTree.getAllTitles(copy) && "Disk" in MediaTree.getAllTitles(copy))
        assertTrue("intro.wav" in MediaTree.getAllTitles(tree))
    }

    @Test
    fun `deepCopy keeps the untranslated title of folders`() {
        val node = folder("Original").apply { title = "Translated" }
        assertEquals("Original", MediaTree.deepCopy(node).untranslatedTitle)
    }

    // --- through the source ---

    private val server = MockWebServer()
    private var settings = mutableMapOf<String, Any?>()
    private lateinit var source: AsmrOneSource
    private val routes = mutableListOf<(String, String, RecordedRequest) -> MockResponse?>()

    @BeforeEach fun start() {
        server.start()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val host = request.headers["X-Original-Host"].orEmpty()
                val path = request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")
                // Translation is the identity: the query echoes back as one segment.
                if (host == "translate.googleapis.com") {
                    val q = request.url.queryParameter("q").orEmpty()
                    val body = buildJsonArray { addJsonArray { addJsonArray { add(q); add(q); add(JsonNull); add(JsonNull); add(1) } }; add(JsonNull); add("en") }
                    return MockResponse(headers = headersOf("Content-Type", "application/json"), body = body.toString())
                }
                return routes.firstNotNullOfOrNull { it(host, path, request) } ?: MockResponse(code = 599, body = "unexpected $host$path")
            }
        }
        val client = mockSitesClient(server)
        val gtx = GtxTranslator(client)
        source = AsmrOneSource(client, AsmrTranslation(gtx::translate, ListTranslator(gtx::translate)::translate))
        source.setSettings(SourceSettings.of(settings))
    }

    @AfterEach fun stop() = server.close()

    private fun api(match: (String, RecordedRequest) -> Boolean, response: () -> MockResponse) {
        routes += { host, path, req -> if (host == "api.asmr-100.com" && match(path, req)) response() else null }
    }

    private fun tags() = api({ p, _ -> p == "/api/tags/" }) { jsonResponse(AsmrFixtures.TAGS.toString()) }

    private fun works(vararg w: kotlinx.serialization.json.JsonObject, page: Int = 1, size: Int = 20, total: Int = w.size) =
        jsonResponse(AsmrFixtures.worksResponse(w.toList(), page, size, total).toString())

    private fun work(id: Int, title: String) = AsmrFixtures.work(mapOf("id" to JsonPrimitive(id), "title" to JsonPrimitive(title)))

    @Test
    fun `home skips a shelf the upstream fails, keeps the others, and shows the tags grid last`() = runTest {
        tags()
        api({ p, r -> p == "/api/recommender/popular" && r.method == "POST" }) { MockResponse(code = 504, body = "gateway") }
        api({ p, r -> p == "/api/recommender/recommend-for-user" && r.method == "POST" }) { works(work(1, "One")) }
        api({ p, _ -> p.startsWith("/api/works?") }) { works(work(2, "Two")) }
        val shelves = source.loadHomeFeed().getPagedData(null).pagedData.loadAll()
        assertEquals(listOf("recommended", "all", "tags"), shelves.map { (it as? Shelf.Items)?.id ?: (it as Shelf.Categories).id })
    }

    @Test
    fun `a home-page tag shelf appears when its tag is selected`() = runTest {
        tags()
        settings["showTags"] = setOf("Alpha")
        api({ p, _ -> p.startsWith("/api/search/") }) { works(work(9, "Tagged")) }
        api({ p, _ -> p.startsWith("/api/recommender/") }) { works() }
        api({ p, _ -> p.startsWith("/api/works?") }) { works() }
        val shelves = source.loadHomeFeed().getPagedData(null).pagedData.loadAll()
        val tagShelf = shelves.first { it is Shelf.Items && it.id == "tag_1" } as Shelf.Items
        assertEquals("Alpha", tagShelf.title)
        val first = tagShelf.list[0] as Album
        assertEquals("9", first.id)
        assertEquals("★★★★☆", first.subtitle)
    }

    @Test
    fun `the More feed of a home shelf loads page 2 first, not page 1 again`() = runTest {
        tags()
        api({ p, _ -> p.startsWith("/api/recommender/") }) { works() }
        val requested = mutableListOf<String>()
        api({ p, _ -> p.startsWith("/api/works?") && PAGE_1.containsMatchIn(p) }) { works(work(1, "One"), page = 1, size = 20, total = 40) }
        api({ p, _ -> p.startsWith("/api/works?") && PAGE_2.containsMatchIn(p) }) { requested += "2"; works(work(50, "Page2"), page = 2, size = 20, total = 40) }
        val shelves = source.loadHomeFeed().getPagedData(null).pagedData.loadAll()
        val all = shelves.first { it is Shelf.Items && it.id == "all" } as Shelf.Items
        val next = all.more!!.load(1)
        assertEquals(listOf("2"), requested)
        assertEquals(1, next.shelves.size)
        assertEquals(false, next.hasMore)
    }

    @Test
    fun `maps a work to an album with stars, a description and the liked flag`() = runTest {
        api({ p, _ -> p == "/api/workInfo/123" }) { jsonResponse(AsmrFixtures.work().toString()) }
        val album = source.loadAlbum(Album(id = "123", title = "x", description = null))
        assertEquals("123", album.id)
        // Work.translate moves the leading [RJ..] group to the end, even without a real translation.
        assertEquals(" Title[RJ123]", album.title)
        assertEquals("★★★★☆", album.subtitle)
        assertTrue("Tags: Tag EN" in album.description!!)
        assertTrue("Rating: 4.0" in album.description!!)
        assertTrue("Downloads: 1, Price: 0, Reviews: 2" in album.description!!)
        assertEquals(listOf("VA One"), album.artists.map { it.name })
        assertEquals("true", album.extras["isLiked"])
        assertTrue(album.releaseDate!!.epochTimeMs > 0)
    }

    private fun treeRoutes() {
        api({ p, _ -> p == "/api/tracks/123?v=1" }) { jsonResponse(AsmrFixtures.TREE.toString()) }
        api({ p, _ -> p == "/api/workInfo/123" }) { jsonResponse(AsmrFixtures.work().toString()) }
    }

    @Test
    fun `lists the tracks of the mp3 folder, sorted by title, with the folder title`() = runTest {
        treeRoutes()
        val tracks = source.loadAlbumTracks(Album(id = "123", title = "Title")).getPagedData(null).pagedData.loadAll()
        assertEquals(listOf("a.wav", "b.wav"), tracks.map { it.title })
        assertEquals("mp3", tracks[0].extras["folderTitle"])
        assertEquals(StreamableType.Server, tracks[0].streamables[0].type)
        assertEquals("https://cdn/s1", tracks[0].streamables[0].id)
        assertEquals(3000L, tracks[0].duration)
    }

    @Test
    fun `the album feed has folder categories and a related shelf when it loads`() = runTest {
        treeRoutes()
        api({ p, r -> p == "/api/recommender/item-neighbors" && r.method == "POST" }) { works(work(7, "Near")) }
        val shelves = source.loadAlbumFeed(Album(id = "123", title = "Title")).getPagedData(null).pagedData.loadAll()
        assertEquals(listOf("Category", "Category", "Items"), shelves.map { it::class.simpleName })
        val related = shelves[2] as Shelf.Items
        assertEquals("related" to "Related", related.id to related.title)
    }

    @Test
    fun `a playlist stub's streamable can't be played`() = runTest {
        val e = assertFailsWith<SourceError.BadRequest> { source.loadStreamableMedia(Streamable.server("OPEN_ALBUM", 1)) }
        assertEquals("Open the album below to access the track", e.message)
    }

    @Test
    fun `finds the vtt by name, downloads it and returns timed lines`() = runTest {
        api({ p, _ -> p == "/api/tracks/123?v=1" }) { jsonResponse(AsmrFixtures.TREE.toString()) }
        routes += { host, path, _ -> if (host == "cdn" && path == "/dl/sub.vtt") MockResponse(body = "WEBVTT\n\n00:01.000 --> 00:02.000\nHi there\n") else null }
        val track = Track(id = "h2", title = "b.wav", album = Album(id = "123", title = "T"), extras = mapOf("untranslatedTitle" to "b.wav", "id" to "123"))
        val lyrics = source.searchTrackLyrics(track).getPagedData(null).pagedData.loadAll().single()
        assertEquals("123", lyrics.extras["workId"])
        val loaded = source.loadLyrics(lyrics)
        assertEquals(Lyric.Timed(listOf(LyricLine("Hi there", 1000, 2000)), fillTimeGaps = true), loaded.lyrics)
    }

    @Test
    fun `quick search turns typed tags into tag tokens and suggests completions`() = runTest {
        tags()
        val options = source.quickSearch("alpha ze")
        // Kotlin template spacing: "<used tags> <rest> <last word>" keeps the double space when rest is empty.
        assertEquals(QuickSearchItem.Query("\$tag:Alpha\$  ze", searched = false), options[0])
        assertEquals(QuickSearchItem.Query("\$tag:Alpha\$  \$tag:Zeta\$", searched = false), options[1])
    }

    @Test
    fun `follows the site mirror setting`() = runTest {
        settings["siteMirror"] = "asmr-200"
        routes += { host, path, _ -> if (host == "api.asmr-200.com" && path == "/api/tags/") jsonResponse(AsmrFixtures.TAGS.toString()) else null }
        // Only the asmr-200 host answers: any request to the default mirror would fail the call.
        assertEquals(listOf(QuickSearchItem.Query(" x x", searched = false)), source.quickSearch("x"))
        assertEquals("api.asmr-200.com", server.takeRequest().headers["X-Original-Host"])
    }

    private companion object {
        val PAGE_1 = Regex("[?&]page=1(&|$)")
        val PAGE_2 = Regex("[?&]page=2(&|$)")
    }
}
