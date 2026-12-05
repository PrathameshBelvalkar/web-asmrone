package app.echo.source.jnet

import app.echo.core.SourceError
import app.echo.core.model.EchoJson
import app.echo.core.model.music.Album
import app.echo.core.model.music.Artist
import app.echo.core.model.music.Shelf
import app.echo.core.model.music.SourceSettings
import app.echo.core.model.music.SourceType
import app.echo.core.model.music.StreamMedia
import app.echo.core.model.music.StreamSource
import app.echo.core.testing.Fixtures
import app.echo.core.testing.Goldens
import app.echo.core.testing.htmlResponse
import app.echo.core.testing.jsonResponse
import app.echo.core.testing.mockSitesClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Ported from tests/unit/jnet.test.ts, plus the parity goldens of the jnet fixtures.
class JnetTest {
    private fun fixture(name: String) = Fixtures.read("jnet", name)
    private val site = JnetIds.SITE

    // --- title and text helpers ---

    @Test
    fun `shows the site translation for the chosen language, else English, else Japanese (translated)`() {
        val title = Localized(english = "Cat", japanese = "猫", chinese = "", korean = null, spanish = "")
        assertEquals(PickedText("Cat", false), JnetMappers.pickText(title, "en"))
        assertEquals(PickedText("猫", false), JnetMappers.pickText(title, "ja"))
        assertEquals(PickedText("Cat", false), JnetMappers.pickText(title, "zh"))
        assertEquals(PickedText("猫", true), JnetMappers.pickText(Localized(japanese = "猫"), "en"))
        assertEquals(PickedText("猫", false), JnetMappers.pickText(Localized(japanese = "猫"), "ja"))
        // A language the site doesn't provide goes through the translator.
        assertEquals(PickedText("Cat", true), JnetMappers.pickText(title, "fr"))
    }

    @Test
    fun `reads durations and drops markdown from descriptions`() {
        assertEquals(6483.0, JnetMappers.parseSeconds("1:48:03"))
        assertEquals(725.0, JnetMappers.parseSeconds("12:05"))
        assertNull(JnetMappers.parseSeconds("nope"))
        assertNull(JnetMappers.parseSeconds(null))
        assertEquals("Synopsis\nChosen\nStory\nB", JnetMappers.plainDescription("# Synopsis\nChosen\n\n## Story\nB"))
    }

    // --- tracks and their offsets in the work file ---

    @Test
    fun `starts each track where the previous one ends when the lengths match the file`() {
        val video = JnetSchemas.video(Json.parseToJsonElement(fixture("video-RJ01670247.json")))
        val album = JnetMappers.videoToAlbum(video, AlbumText("Work", "Work"), null)
        val tracks = JnetMappers.videoToTracks(video, album, listOf("A", "B", "C"))
        assertEquals(
            listOf(
                listOf("jnet:RJ01670247#0", "0", "3138", 3_138_000L),
                listOf("jnet:RJ01670247#1", "3138", "6276", 3_138_000L),
                listOf("jnet:RJ01670247#2", "6276", "6483", 207_000L),
            ),
            tracks.map { listOf(it.id, it.extras["start"], it.extras["end"], it.duration) },
        )
        assertEquals(listOf("A", "B", "C"), tracks.map { it.title })
        assertEquals(1, tracks[0].streamables.size)
    }

    @Test
    fun `treats the file as one track when the track lengths do not match its length`() {
        val video = JnetSchemas.video(Json.parseToJsonElement(fixture("video-RJ436385.json")))
        val album = JnetMappers.videoToAlbum(video, AlbumText("Work", "Work"), null)
        val tracks = JnetMappers.videoToTracks(video, album, emptyList())
        assertEquals(1, tracks.size)
        assertEquals("jnet:RJ436385#0", tracks[0].id)
        assertEquals(mapOf("start" to "0", "chapter" to "0"), tracks[0].extras)
        assertEquals(6_628_000L, tracks[0].duration)
    }

    @Test
    fun `keeps the work and stream ids round-trippable and refuses foreign addresses`() {
        assertEquals("RJ01670247", JnetIds.workCodeOf("jnet:RJ01670247#2"))
        val url = "$site/media/audio/RJ01670247.m4a"
        assertEquals(url, JnetIds.decodeStreamId(JnetIds.streamId(url)))
        val video = "$site/media/video/RJ300204.mp4" // some works are one video file
        assertEquals(video, JnetIds.decodeStreamId(JnetIds.streamId(video)))
        assertNull(JnetIds.decodeStreamId(JnetIds.streamId("https://evil.example/media/audio/x.m4a")))
        assertNull(JnetIds.decodeStreamId(JnetIds.streamId("$site/api/v1/status")))
        assertEquals("Femdom Atelier", JnetIds.circleNameOf(JnetIds.circleArtistId("Femdom Atelier")))
    }

    // --- parity goldens (tests/goldens/jnet) ---

    @Test
    fun `api answers decode like the TypeScript schemas`() {
        fun check(name: String, parser: String, encoded: kotlinx.serialization.json.JsonElement) =
            Goldens.assertMatches("jnet", name, parser, encoded, onlyActualFields = true)
        val json = { name: String -> Json.parseToJsonElement(fixture(name)) }
        check("home.json", "homeSchema", EchoJson.encodeToJsonElement(Home.serializer(), JnetSchemas.home(json("home.json"))))
        check("search-binaural.json", "searchSchema", EchoJson.encodeToJsonElement(Search.serializer(), JnetSchemas.search(json("search-binaural.json"))))
        check("circle-femdom.json", "circleSchema", EchoJson.encodeToJsonElement(Circle.serializer(), JnetSchemas.circle(json("circle-femdom.json"))))
        check("tags.json", "tagsSchema", EchoJson.encodeToJsonElement(ListSerializer(JnetTag.serializer()), JnetSchemas.tags(json("tags.json"))))
        listOf("video-RJ01184999.json", "video-RJ01670247.json", "video-RJ436385.json").forEach {
            check(it, "videoSchema", EchoJson.encodeToJsonElement(Video.serializer(), JnetSchemas.video(json(it))))
        }
    }

    // --- through the source ---

    private val server = MockWebServer()
    private lateinit var source: JnetSource

    /** Every text becomes "EN:<text>". */
    private val translate: suspend (List<String>, app.echo.core.translation.TranslationLanguage) -> Map<String, String>? =
        { list, _ -> list.associateWith { "EN:$it" } }

    @BeforeEach fun start() {
        server.start()
        source = JnetSource(mockSitesClient(server), translate, gapMs = 0, cacheTtlMs = 0)
        source.setSettings(SourceSettings.of(mapOf("translationLanguage" to "en")))
    }

    @AfterEach fun stop() = server.close()

    private fun answer(route: (RecordedRequest) -> MockResponse?) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                route(request) ?: MockResponse(code = 599, body = "unexpected ${request.url}")
        }
    }

    private val RecordedRequest.path: String get() = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")

    @Test
    fun `builds the home screen from buckets, latest, most liked and tags`() = runTest {
        answer {
            when {
                it.path == "/api/v1/home" -> jsonResponse(fixture("home.json"))
                "sort=dateDescending" in it.path || "sort=likesDescending" in it.path -> jsonResponse(fixture("search-binaural.json"))
                it.path == "/api/v1/tags" -> jsonResponse(fixture("tags.json"))
                else -> null
            }
        }
        val shelves = source.loadHomeFeed().getPagedData(null).pagedData.loadAll()
        val first = shelves[0] as Shelf.Items
        assertEquals("Healing & ASMR", first.title)
        assertNotNull(shelves.firstOrNull { it is Shelf.Items && it.id == "latest" })
        assertNotNull(shelves.firstOrNull { it is Shelf.Items && it.id == "liked" })
        val tags = shelves.first { it is Shelf.Categories && it.id == "tags" } as Shelf.Categories
        assertEquals(40, tags.list.size)
        // Most used tag first, by its English name.
        val top = Json.parseToJsonElement(fixture("tags.json")).jsonArray.map { it.jsonObject }
            .sortedByDescending { it["videoCount"]!!.jsonPrimitive.long }.first()
        assertEquals(top["name"]!!.jsonObject["english"]!!.jsonPrimitive.content, tags.list[0].title)
    }

    @Test
    fun `searches with the site's own search and pages on from the total`() = runTest {
        answer { if ("search=Binaural" in it.path) jsonResponse(fixture("search-binaural.json")) else null }
        val page = source.loadSearchFeed("Binaural").getPagedData(null).pagedData.loadPage(null)
        assertEquals(3, page.data.size)
        val item = page.data[0] as Shelf.Item
        assertEquals("jnet:RJ01017541", item.media.id)
        assertEquals("Album", item.media.kind)
        // 937 results at 24 per page: there is a next page.
        assertEquals("2", page.continuation)
    }

    @Test
    fun `loads a work, its localized title and its tracks with stream addresses`() = runTest {
        answer { if (it.path == "/api/v1/videos?code=RJ01670247") jsonResponse(fixture("video-RJ01670247.json")) else null }
        val work = source.loadAlbum(Album(id = "jnet:RJ01670247", title = ""))
        assertEquals("The Snake God's Ruined Fellatio: Toyed with by Hallucinations and a Split Tongue", work.title)
        assertTrue(work.extras["originalTitle"]!!.startsWith("【5方向責め】"))
        assertEquals("FemdomAtelier", work.artists[0].name)
        assertEquals(6_483_000L, work.duration)
        assertTrue(work.description!!.startsWith("Synopsis\n"))

        val tracks = source.loadAlbumTracks(work).getPagedData(null).pagedData.loadAll()
        assertEquals(3, tracks.size)
        assertEquals("3138", tracks[1].extras["start"])
        assertEquals("6276", tracks[1].extras["end"])

        val media = source.loadStreamableMedia(tracks[1].streamables[0]) as StreamMedia.Server
        val http = media.sources[0] as StreamSource.Http
        assertEquals("$site/media/audio/RJ01670247.m4a", http.request.url)
        assertEquals(mapOf("User-Agent" to "EchoASMR/1.0"), http.request.headers)
        assertEquals(SourceType.Progressive, http.type)
    }

    @Test
    fun `lists a circle's works by its name`() = runTest {
        answer { if ("search=%2B%22FemdomAtelier%22" in it.path) jsonResponse(fixture("search-binaural.json")) else null }
        val artist = Artist(id = "jnet:circle:FemdomAtelier", name = "FemdomAtelier")
        val page = source.loadArtistFeed(artist).getPagedData(null).pagedData.loadPage(null)
        assertTrue(page.data.isNotEmpty())
    }

    @Test
    fun `backs off after a block page and does not contact the site again straight away`() = runTest {
        answer { if (it.path.startsWith("/api/v1/search?")) htmlResponse("<html>Just a moment…</html>", 403) else null }
        val first = assertFailsWith<SourceError.Busy> { source.quickSearch("x") }
        assertEquals(503, first.status)
        // A second request inside the pause is refused locally: no request reaches the server.
        val second = assertFailsWith<SourceError.Busy> { source.quickSearch("y") }
        assertTrue("limiting requests" in second.message!!)
        assertEquals(1, server.requestCount)
    }
}
