package app.echo.source.hasmr

import app.echo.core.SourceError
import app.echo.core.model.EchoJson
import app.echo.core.model.music.Album
import app.echo.core.model.music.Shelf
import app.echo.core.model.music.SourceSettings
import app.echo.core.model.music.StreamMedia
import app.echo.core.model.music.StreamSource
import app.echo.core.testing.Fixtures
import app.echo.core.testing.Goldens
import app.echo.core.testing.htmlResponse
import app.echo.core.testing.mockSitesClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Ported from tests/unit/hasmr.test.ts, plus the parity goldens of the hasmr fixtures.
class HasmrTest {
    init {
        app.echo.core.testing.IcuCollation.install()
    }

    private fun fixture(name: String) = Fixtures.read("hasmr", name)
    private val site = HasmrIds.SITE
    private val workPath = "/rj01742594.html"

    // --- parsers ---

    @Test
    fun `reads the works on a listing page and the link to the next page`() {
        val listing = HasmrParsers.parseListing(fixture("listing-page-2.html"), "$site/page/2")
        assertEquals(18, listing.cards.size)
        val first = listing.cards[0]
        assertEquals("rj01748880", first.slug)
        assertEquals("保健室で出会った人見知りの色白爆乳彼女と秘密のあまあま純愛生活", first.title)
        assertEquals(864L, first.views)
        assertEquals(6598.0, first.durationSec)
        assertTrue(first.cover!!.startsWith("https://hentaiasmr.moe/wp-content/"))
        assertEquals("$site/page/3", listing.nextUrl)
    }

    @Test
    fun `never picks up the hidden trap page from the front page`() {
        val listing = HasmrParsers.parseListing(fixture("home.html"), site)
        assertTrue(listing.cards.isNotEmpty())
        assertFalse(listing.cards.any { "honeypot" in it.slug.lowercase() })
    }

    @Test
    fun `reads a work - circle, cast, categories, tags, length and its MP3 tracks only`() {
        val work = HasmrParsers.parseWork(fixture("work-rj01742594.html"), "$site$workPath")
        assertEquals("165721", work.postId)
        assertEquals(
            "クールダウナー軍隊長の性的な常識を改変し、部下への性処理生ハメを当然と思い込ませいつでも使える生コキおまんこへ",
            work.title,
        )
        assertEquals("Atolie Stars", work.circle)
        assertEquals(listOf("こやまはる", "Haru Koyama"), work.voices)
        assertTrue("Atolie Stars" in work.categories.map { it.name })
        assertTrue(work.tags.isNotEmpty())
        assertEquals(listOf("こやまはる"), work.actors.map { it.name })
        assertEquals(5221.0, work.durationSec)
        assertEquals(7, work.tracks.size)
        assertEquals(HasmrTrack(1, "https://cdn.hentaiasmr.moe/mf/165721/1.mp3"), work.tracks[0])
        // The embedded ad videos come from other hosts and are never played.
        assertTrue(work.tracks.all { it.url.startsWith("https://cdn.hentaiasmr.moe/") })
    }

    @Test
    fun `weighs the tag cloud by its font size and reads the actor list`() {
        val tags = HasmrParsers.parseTagCloud(fixture("tags.html"))
        assertTrue(tags.size > 900)
        assertTrue(tags[0].weight >= tags[1].weight)
        val actors = HasmrParsers.parseActorList(fixture("voice-actors.html"))
        assertTrue(actors.isNotEmpty())
        assertTrue(actors.none { it.name == "?" })
    }

    @Test
    fun `reads counts, clocks and ISO durations`() {
        assertEquals(864L, HasmrParsers.parseCount("864"))
        assertEquals(1000L, HasmrParsers.parseCount("1K"))
        assertEquals(2500L, HasmrParsers.parseCount("2.5K"))
        assertNull(HasmrParsers.parseCount(null))
        assertEquals(5221.0, HasmrParsers.parseClock("01:27:01"))
        assertEquals(725.0, HasmrParsers.parseClock("12:05"))
        assertEquals(5221.0, HasmrParsers.parseIsoDuration("PT01H27M01S"))
        assertNull(HasmrParsers.parseIsoDuration("nope"))
    }

    @Test
    fun `parsers match the TypeScript goldens`() {
        Goldens.assertMatches("hasmr", "home.html", "parseListing", EchoJson.encodeToJsonElement(HasmrListing.serializer(), HasmrParsers.parseListing(fixture("home.html"), site)))
        Goldens.assertMatches("hasmr", "listing-page-2.html", "parseListing", EchoJson.encodeToJsonElement(HasmrListing.serializer(), HasmrParsers.parseListing(fixture("listing-page-2.html"), "$site/page/2")))
        Goldens.assertMatches("hasmr", "work-rj01742594.html", "parseWork", EchoJson.encodeToJsonElement(HasmrWork.serializer(), HasmrParsers.parseWork(fixture("work-rj01742594.html"), "$site$workPath")))
        Goldens.assertMatches("hasmr", "tags-2026-11.html", "parseTagCloud", EchoJson.encodeToJsonElement(ListSerializer(WeightedTag.serializer()), HasmrParsers.parseTagCloud(fixture("tags-2026-11.html"))))
        Goldens.assertMatches("hasmr", "tags.html", "parseTagCloud", EchoJson.encodeToJsonElement(ListSerializer(WeightedTag.serializer()), HasmrParsers.parseTagCloud(fixture("tags.html"))))
        Goldens.assertMatches("hasmr", "voice-actors.html", "parseActorList", EchoJson.encodeToJsonElement(ListSerializer(NamedLink.serializer()), HasmrParsers.parseActorList(fixture("voice-actors.html"))))
    }

    // --- pages since 2026-11 ---

    @Test
    fun `reads works from the new addresses and leaves out the video items`() {
        val listing = HasmrParsers.parseListing(fixture("home-2026-11.html"), site)
        assertEquals(8, listing.cards.size)
        // The whole name is the id: one code can have several posts.
        assertTrue(listing.cards.all { Regex("^rj\\d+(-[^/]+)?$").matches(it.slug) })
        assertTrue(listing.cards[0].slug.startsWith("rj01433986-%e3"))
        assertTrue(listing.cards.none { Regex("^RJ\\d+", RegexOption.IGNORE_CASE).containsMatchIn(it.title) })
        assertEquals("$site/page/2", listing.nextUrl)
    }

    @Test
    fun `reads the title without the repeated code, and durations with a day part`() {
        val work = HasmrParsers.parseWork(fixture("work-rj01433986.html"), "$site/rj01433986.html")
        assertTrue(work.title!!.startsWith("やれやれ系事務的クールなメイドさん"))
        assertEquals(listOf(1, 2, 3, 4, 5, 6), work.tracks.map { it.number })
        assertEquals(16 * 60 + 53.0, HasmrParsers.parseWork(fixture("work-rj01678993.html"), site).durationSec)
        assertEquals(86_405.0, HasmrParsers.parseIsoDuration("P1DT0H0M5S"))
    }

    @Test
    fun `plays a work whose audio is one output mp3 as track 1`() {
        val url = "https://cdn.hentaiasmr.moe/mf/85896/output.mp3"
        assertEquals(listOf(HasmrTrack(1, url)), HasmrParsers.parseWork(fixture("work-rj01025237-output.html"), site).tracks)
        assertEquals(url, HasmrIds.decodeStreamId(HasmrIds.streamId(url)))
    }

    @Test
    fun `the new pages match the TypeScript goldens`() {
        Goldens.assertMatches("hasmr", "home-2026-11.html", "parseListing", EchoJson.encodeToJsonElement(HasmrListing.serializer(), HasmrParsers.parseListing(fixture("home-2026-11.html"), site)))
        listOf("work-rj336386-single.html" to "rj336386", "work-rj01642271-2.html" to "rj01642271-2", "work-rj01433986.html" to "rj01433986", "work-rj01678993.html" to "rj01678993", "work-rj01025237-output.html" to "rj01025237").forEach { (f, slug) ->
            Goldens.assertMatches("hasmr", f, "parseWork", EchoJson.encodeToJsonElement(HasmrWork.serializer(), HasmrParsers.parseWork(fixture(f), "$site/$slug.html")))
        }
    }

    @Test
    fun `goes on to the next page of a search or an order, not of Latest`() {
        fun next(rel: String, page: String) = HasmrParsers.parseListing("<link rel=\"next\" href=\"$rel\" />", page).nextUrl
        assertEquals("$site/page/2?filter=popular", next("$site/page/2", "$site/?filter=popular"))
        val search = next("$site/search/a%20b/page/3", "$site/page/2?s=a%20b")
        assertEquals("$site/page/3?s=a%20b", search)
        assertTrue(HasmrClient.isAllowedAddress(search!!.toHttpUrl()))
        assertEquals("$site/tag/x/page/2", next("$site/tag/x/page/2", "$site/tag/x"))
    }

    // --- audio on other servers ---

    @Test
    fun `reads one file on another of the site's servers, not its subtitles, with its length`() {
        val work = HasmrParsers.parseWork(fixture("work-rj336386-single.html"), site)
        assertEquals(listOf(HasmrTrack(1, "https://cdn3.hentaiasmr.moe/asmr/RJ336386.mp3")), work.tracks)
        assertEquals("https://cdn.hentaiasmr.moe/subs/en/RJ336386.vtt", work.captions)
        val album = HasmrMappers.workToAlbum(work, "rj336386", "W", "W")
        assertEquals(work.captions, HasmrMappers.workToTracks(work, album, "rj336386").single().extras["captions"])
        assertEquals((51 * 60 + 46) * 1000L, HasmrMappers.workToTracks(work, album, "rj336386").single().duration)
    }

    @Test
    fun `reads the playlist of the outside media server`() {
        val work = HasmrParsers.parseWork(fixture("work-rj01642271-2.html"), site)
        assertEquals((1..6).toList(), work.tracks.map { it.number })
        val url = work.tracks[0].url
        assertTrue(url.startsWith("https://raw.kiko-play-niptan.one/media/stream/"))
        assertEquals(url, HasmrIds.decodeStreamId(HasmrIds.streamId(url)))
    }

    @Test
    fun `keeps the names the player gives, escapes addresses, and drops ads and other hosts`() {
        val html = """<script>
            playlist.push({ file: "https://cdn.hentaiasmr.moe/otome/01_お散歩 配信.mp3", image: "x", title: "01_お散歩 配信.mp3" });
            playlist.push({ file: "https:\/\/cdn.hentaiasmr.moe\/otome\/02.mp3", image: "x", title: "Track 2" });
            playlist.push({ file: "https://cdn.hentaiasmr.moe/otome/02.mp3", image: "x", title: "again" });
            jwplayer("ad").setup({ file: "https://ads.example/x.mp3" }); jwplayer("ad").setup({ file: "https://cdn.hentaiasmr.moe/x.mp4" });
            jwplayer("e").setup({ file: "https://evilhentaiasmr.moe/x.mp3" });
        </script>"""
        assertEquals(
            listOf(
                HasmrTrack(1, "https://cdn.hentaiasmr.moe/otome/01_%E3%81%8A%E6%95%A3%E6%AD%A9%20%E9%85%8D%E4%BF%A1.mp3", "01_お散歩 配信.mp3"),
                HasmrTrack(2, "https://cdn.hentaiasmr.moe/otome/02.mp3"),
            ),
            HasmrParsers.parseWork(html, site).tracks,
        )
    }

    // --- address allow-list and streams ---

    @Test
    fun `requests only catalogue pages, never the trap or anything off-site`() {
        fun allowed(path: String) = HasmrClient.isAllowedAddress(site.toHttpUrl().resolve(path)!!)
        assertTrue(allowed("/"))
        assertTrue(allowed("/page/2"))
        assertTrue(allowed(workPath))
        assertTrue(allowed("/rj01433986-%e3%82%84.html"))
        assertTrue(allowed("/category/otome/page/2"))
        assertTrue(allowed("/?s=abc"))
        assertTrue(allowed("/?filter=most-viewed"))
        assertTrue(allowed("/今週人気の"))
        assertFalse(allowed("/honeypot-c1234leaks434"))
        assertFalse(allowed("/wp-admin/"))
        assertTrue(allowed("/?filter=random"))
        assertFalse(allowed("/?filter=longest"))
        assertFalse(allowed("https://evil.example/"))
    }

    @Test
    fun `plays only the site's own MP3 files`() {
        val mp3 = "https://cdn.hentaiasmr.moe/mf/165721/1.mp3"
        assertEquals(mp3, HasmrIds.decodeStreamId(HasmrIds.streamId(mp3)))
        assertNull(HasmrIds.decodeStreamId(HasmrIds.streamId("https://www.dismal-library.pro/301305/x.webm")))
        assertNull(HasmrIds.decodeStreamId(HasmrIds.streamId("https://cdn.hentaiasmr.moe/mf/165721/1.webm")))
        assertEquals("rj01742594", HasmrIds.workSlugOf("hasmr:rj01742594#3"))
    }

    // --- through the source ---

    private val server = MockWebServer()
    private lateinit var source: HasmrSource

    @BeforeEach fun start() {
        server.start()
        source = HasmrSource(mockSitesClient(server), { list, _ -> list.associateWith { "EN:$it" } }, gapMs = 0, cacheTtlMs = 0)
        source.setSettings(SourceSettings.of(mapOf("translationLanguage" to "en")))
    }

    @AfterEach fun stop() = server.close()

    private fun answer(route: (String) -> MockResponse?) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")
                return route(path) ?: MockResponse(code = 599, body = "unexpected $path")
            }
        }
    }

    private val stub = Album(id = "hasmr:rj01742594", title = "")

    @Test
    fun `opens a work with translated title, circle, cast and length`() = runTest {
        answer { if (it == workPath) htmlResponse(fixture("work-rj01742594.html")) else null }
        val work = source.loadAlbum(stub)
        assertTrue(work.title.startsWith("EN:クールダウナー"))
        assertTrue(work.extras["originalTitle"]!!.startsWith("クールダウナー"))
        assertTrue(work.artists.map { it.name }.containsAll(listOf("Atolie Stars", "こやまはる")))
        assertEquals(5_221_000L, work.duration)
        assertEquals(7L, work.trackCount)
    }

    @Test
    fun `plays each MP3 as a track, with the headers the audio host expects`() = runTest {
        answer { if (it == workPath) htmlResponse(fixture("work-rj01742594.html")) else null }
        val tracks = source.loadAlbumTracks(stub).getPagedData(null).pagedData.loadAll()
        assertEquals(7, tracks.size)
        assertEquals("hasmr:rj01742594#1", tracks[0].id)
        assertEquals("Track 1", tracks[0].title)
        val media = source.loadStreamableMedia(tracks[0].streamables[0]) as StreamMedia.Server
        val request = (media.sources[0] as StreamSource.Http).request
        assertEquals("https://cdn.hentaiasmr.moe/mf/165721/1.mp3", request.url)
        assertEquals(mapOf("Referer" to "https://hentaiasmr.moe/", "Accept" to "*/*", "User-Agent" to "EchoASMR/1.0"), request.headers)
    }

    @Test
    fun `refuses a work address that is not part of the catalogue, without a request`() = runTest {
        val e = assertFailsWith<SourceError.BadRequest> { source.loadAlbum(Album(id = "hasmr:honeypot-c1234leaks434", title = "")) }
        assertTrue("not part of the catalogue" in e.message!!)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `builds the home screen one row at a time, starting with Latest and categories`() = runTest {
        answer { if (it == "/") htmlResponse(fixture("home.html")) else null }
        val first = source.loadHomeFeed().getPagedData(null).pagedData.loadPage(null)
        assertEquals("weekly", first.continuation)
        assertNotNull(first.data.firstOrNull { it is Shelf.Items && it.id == "latest" })
        val categories = first.data.first { it is Shelf.Categories && it.id == "categories" } as Shelf.Categories
        assertEquals(listOf("category:otome", "category:erovoice", "category:english", "category:chinese"), categories.list.map { it.id })
    }

    @Test
    fun `pauses after a block page and does not ask again straight away`() = runTest {
        answer { if (it == workPath) htmlResponse("<html>Just a moment…</html>", 403) else null }
        assertEquals(503, assertFailsWith<SourceError.Busy> { source.loadAlbum(stub) }.status)
        assertTrue("limiting requests" in assertFailsWith<SourceError.Busy> { source.loadAlbum(stub) }.message!!)
        assertEquals(1, server.requestCount)
    }
}
