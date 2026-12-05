package app.echo.services.hanime

import app.echo.core.Clock
import app.echo.core.SourceError
import app.echo.core.model.EchoJson
import app.echo.core.model.hanime.HanimeChangeKind
import app.echo.core.model.hanime.HanimeCensorship
import app.echo.core.model.hanime.HanimeQuery
import app.echo.core.model.hanime.HanimeRef
import app.echo.core.model.hanime.HanimeSort
import app.echo.core.model.hanime.HanimeSuggestion
import app.echo.core.testing.Fixtures
import app.echo.core.testing.htmlResponse
import app.echo.core.testing.jsonResponse
import app.echo.core.testing.mockSitesClient
import app.echo.source.hanime.HanimeSchema
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Ported from tests/integration/hanime.test.ts, tests/integration/hanime-stream.test.ts and the catalog, sync and
// matching cases of tests/unit/hanime.test.ts and tests/unit/hentaibros.test.ts.
class HanimeServiceTest {
    @TempDir lateinit var dir: File

    private val server = MockWebServer()
    private val catalogAnswers = ArrayDeque<MockResponse>()
    private val pages = mutableMapOf<String, () -> MockResponse>()
    private val asked = mutableListOf<String>()
    private var now = Instant.parse("2026-11-17T12:00:00Z").toEpochMilli()
    private val clock = Clock { now }
    private val fixtureText = Fixtures.read("hanime", "catalog.json")
    private fun fixture(): JsonArray = EchoJson.parseToJsonElement(fixtureText).jsonObject["data"]!!.jsonArray

    @BeforeEach fun start() {
        server.start()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val key = request.headers["X-Original-Host"] + request.url.encodedPath
                synchronized(asked) { asked += key }
                if (key == "guest.freeanimehentai.net/api/v11/search_hvs") {
                    return synchronized(catalogAnswers) { catalogAnswers.removeFirstOrNull() } ?: MockResponse(code = 599)
                }
                return pages[key]?.invoke() ?: MockResponse(code = 599, body = "unexpected $key")
            }
        }
        pages["hanime.tv/browse"] = { htmlResponse(Fixtures.read("hanime", "browse.html")) }
        // hentaibros.net's post list can't be read, so every title is listed (unless a test sets the posts).
        pages["hentaibros.net/sitemap_index.xml"] = { htmlResponse("<sitemapindex></sitemapindex>") }
    }

    @AfterEach fun stop() = server.close()

    private fun serve(body: String, code: Int = 200) = synchronized(catalogAnswers) { catalogAnswers += jsonResponse(body, code) }

    private fun serve(data: List<JsonObject>) = serve(buildJsonObject { put("data", JsonArray(data)) }.toString())

    private class Built(val hanime: Hanime, val scope: CoroutineScope)

    private fun TestScope.build(): Hanime {
        val http = mockSitesClient(server)
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val store = HanimeStore(dir)
        val hanimeClient = app.echo.source.hanime.HanimeClient(http, pageGapMs = 0, clock = clock)
        val bros = app.echo.source.hentaibros.HentaibrosClient(http, gapMs = 0, clock = clock)
        val sync = HanimeSync(hanimeClient, store, clock)
        val available = HanimeAvailability(sync, bros, store, scope, clock)
        val service = HanimeService(sync, hanimeClient, available, scope, clock)
        return Hanime(sync, available, service, HanimeStreamService(service, available, bros, scope, clock))
    }

    private fun query(
        q: String? = null,
        tags: List<String> = emptyList(),
        tagMode: HanimeQuery.TagMode = HanimeQuery.TagMode.AND,
        exclude: List<String> = emptyList(),
        studios: List<String> = emptyList(),
        censorship: HanimeCensorship? = null,
        years: IntRange? = null,
        series: String? = null,
        sort: HanimeSort = HanimeSort.UPLOADED,
        order: HanimeQuery.Order = HanimeQuery.Order.DESC,
        page: Int = 1,
        size: Int = 24,
    ) = HanimeQuery(q, tags, tagMode, exclude, studios, censorship, years, series, sort, order, page, size)

    private val raws get() = fixture().map { it.jsonObject }
    private val listed get() = raws.filterNot { it["slug"]!!.jsonPrimitive.content.startsWith("test-") }

    @Test fun `answers BUSY before the catalog is downloaded`() = runTest {
        assertFailsWith<SourceError.Busy> { build().service.list(query()) }
    }

    @Test fun `downloads the catalog, drops ads and blocked titles, and lists the newest upload first`() = runTest {
        val h = build()
        serve(fixtureText)
        h.sync.sync()
        val total = raws.size - 2
        assertEquals(total, h.service.status().titles)
        val res = h.service.list(query())
        assertEquals(1, res.page)
        assertEquals(total, res.total)
        assertEquals(2, res.lastPage)
        assertTrue(res.hasMore)
        assertEquals(24, res.items.size)
        val newest = raws.maxBy { it["created_at_unix"]!!.jsonPrimitive.long }
        assertEquals(newest["slug"]!!.jsonPrimitive.content, res.items[0].slug)
        assertTrue("ads.example" !in EchoJson.encodeToString(app.echo.core.model.hanime.HanimeList.serializer(app.echo.core.model.hanime.HanimeCard.serializer()), res))
        for (f in listOf("catalog.json", "views.json", "state.json")) assertTrue(File(dir, f).isFile, f)
    }

    @Test fun `filters by tags, excluded tags, studio, censorship and years, and sorts`() = runTest {
        val h = build()
        serve(fixtureText)
        h.sync.sync()
        fun tags(o: JsonObject) = o["tags"]!!.jsonArray.map { it.jsonPrimitive.content }

        val yuri = h.service.list(query(tags = listOf("yuri"), size = 60))
        assertEquals(listed.count { "yuri" in tags(it) }, yuri.total)
        val either = h.service.list(query(tags = listOf("yuri", "yaoi"), tagMode = HanimeQuery.TagMode.OR, size = 60))
        assertEquals(listed.count { "yuri" in tags(it) || "yaoi" in tags(it) }, either.total)
        val without = h.service.list(query(exclude = listOf("yuri"), size = 60))
        assertEquals(listed.size - yuri.total, without.total)
        val unc = h.service.list(query(censorship = HanimeCensorship.UNCENSORED, size = 60))
        assertTrue(unc.items.all { it.censorship == HanimeCensorship.UNCENSORED })

        val views = h.service.list(query(sort = HanimeSort.VIEWS, size = 3))
        assertEquals(listed.sortedByDescending { it["views"]!!.jsonPrimitive.long }.take(3).map { it["slug"]!!.jsonPrimitive.content }, views.items.map { it.slug })

        val old = h.service.list(query(years = 1990..2005, size = 60))
        assertTrue(old.items.all { it.releasedAt.take(4).toInt() <= 2005 })

        val studio = yuri.items[0].studio.slug
        assertTrue(h.service.list(query(studios = listOf(studio), size = 60)).items.all { it.studio.slug == studio })

        val series = h.service.list(query(series = "ane koi", sort = HanimeSort.NAME, order = HanimeQuery.Order.ASC))
        assertEquals(listOf("ane-koi-1", "ane-koi-2"), series.items.map { it.slug })

        assertFailsWith<SourceError.BadRequest> { h.service.list(query(tags = listOf("not-a-tag"))) }
        assertFailsWith<SourceError.Blocked> { h.service.list(query(tags = listOf("loli"))) }
    }

    @Test fun `searches with relevance and suggests titles, series, tags and studios`() = runTest {
        val h = build()
        serve(fixtureText)
        h.sync.sync()
        assertEquals(listOf("ane-koi-1", "ane-koi-2"), h.service.list(query(q = "ane koi", sort = HanimeSort.RELEVANCE)).items.map { it.slug })

        val s = h.service.suggest("ane", 6)
        assertTrue(s.any { it is HanimeSuggestion.Title })
        assertTrue(s.any { it is HanimeSuggestion.Series })
        val tag = h.service.suggest("tentac", 6).filterIsInstance<HanimeSuggestion.Tag>().single().ref
        assertEquals("tentacle", tag.slug)
        assertEquals("tentacle", tag.name)

        assertEquals(emptyList(), h.service.suggest("loli", 6))
        assertEquals(0, h.service.list(query(q = "loli")).total)
    }

    @Test fun `shows a title with its episodes and similar titles, and 451 or 404 for others`() = runTest {
        val h = build()
        serve(fixtureText)
        h.sync.sync()
        val t = h.service.title("ane-koi-1")
        assertEquals(1, t.episode)
        assertEquals("ane koi", t.series?.key)
        assertEquals("Ane Koi", t.series?.name)
        assertEquals("https://hanime.tv/videos/hentai/ane-koi-1", t.siteUrl)
        assertEquals(listOf("ane-koi-1", "ane-koi-2"), t.episodes.map { it.slug })
        assertTrue(t.similar.isNotEmpty())
        assertTrue(t.altTitles.isNotEmpty())
        assertTrue(t.description.isNotEmpty())
        assertFailsWith<SourceError.Blocked> { h.service.title("test-blocked-series-1") }
        assertFailsWith<SourceError.NotFound> { h.service.title("no-such-title") }
    }

    @Test fun `lists tags in groups, studios, and Home shelves`() = runTest {
        val h = build()
        serve(fixtureText)
        h.sync.sync()
        val tags = h.service.tags()
        assertTrue(tags.any { it.group == "Acts" })
        assertTrue(tags.flatMap { it.tags }.any { it.slug == "school-girl" })
        val anal = tags.flatMap { it.tags }.first { it.slug == "anal" }
        assertEquals("B-b-but I poop from there!", anal.description)
        assertEquals("https://hanime-cdn.com/images/tags/anal-vertical.min.jpg", anal.image)
        assertTrue(File(dir, "tags.json").readText().contains("poop"))

        val names = h.service.studios(byName = true).map { it.name }
        assertEquals(names.sortedWith { a, b -> app.echo.core.text.Collation.compare(a, b) }, names)

        val home = h.service.home()
        assertEquals(listOf("new", "trending", "views", "rating"), home.take(4).map { it.key })
        assertTrue(home[0].items.isNotEmpty())
    }

    @Test fun `records added, updated and removed titles, but not view counts`() = runTest {
        val h = build()
        serve(fixtureText)
        h.sync.sync()
        val next = raws.toMutableList()
        val first = next[0]
        val second = next[1]
        next[0] = JsonObject(first + ("views" to JsonPrimitive(first["views"]!!.jsonPrimitive.long + 5000)))
        next[1] = JsonObject(second + ("name" to JsonPrimitive("Renamed Title")))
        val removed = next.removeAt(5)
        next += JsonObject(first + mapOf("id" to JsonPrimitive(777), "slug" to JsonPrimitive("brand-new-1"), "name" to JsonPrimitive("Brand New 1")))
        serve(next)
        now += 6 * 60_000
        val result = assertNotNull(h.sync.sync())
        assertEquals(1, result.added)
        assertEquals(1, result.updated)
        assertEquals(1, result.removed)

        val changes = h.service.changes(null, 50).map { it.kind to it.slug }.sortedBy { it.second }
        assertEquals(
            listOf(
                HanimeChangeKind.ADDED to "brand-new-1",
                HanimeChangeKind.REMOVED to removed["slug"]!!.jsonPrimitive.content,
                HanimeChangeKind.UPDATED to second["slug"]!!.jsonPrimitive.content,
            ).sortedBy { it.second },
            changes,
        )
        assertFailsWith<SourceError.NotFound> { h.service.title(removed["slug"]!!.jsonPrimitive.content) }
    }

    @Test fun `skips an unchanged catalog and rejects one that lost half its titles`() = runTest {
        val h = build()
        serve(fixtureText)
        h.sync.sync()
        serve(fixtureText)
        assertNull(h.sync.sync())
        assertEquals(emptyList(), h.service.changes(null, 50))

        serve(raws.take(10))
        val e = assertFailsWith<SourceError.Upstream> { h.sync.sync() }
        assertTrue(e.message!!.contains("only 10 titles"))
        assertTrue(h.service.status().error!!.contains("only 10 titles"))
        assertEquals(raws.size - 2, h.service.list(query()).total)
    }

    @Test fun `keeps its copy and pauses on a Cloudflare block`() = runTest {
        val h = build()
        serve(fixtureText)
        h.sync.sync()
        synchronized(catalogAnswers) { catalogAnswers += htmlResponse("<title>Just a moment...</title>", 503) }
        assertFailsWith<SourceError.Busy> { h.sync.sync() }
        val status = h.service.status()
        assertTrue(status.paused)
        assertTrue(status.error!!.contains("limiting"))
        assertTrue(h.service.list(query()).total > 0)
    }

    @Test fun `loads the saved copy at start`() = runTest {
        serve(fixtureText)
        build().sync.sync()
        val again = build()
        assertEquals("ane-koi-2", again.service.title("ane-koi-2").slug)
        assertEquals(listOf("hanime.tv/browse", "guest.freeanimehentai.net/api/v11/search_hvs").sorted(), asked.filter { "hentaibros" !in it }.distinct().sorted())
    }

    @Test fun `pushes a change to listeners when a sync changes something`() = runTest {
        val h = build()
        serve(fixtureText)
        h.sync.sync()
        val heard = async { h.sync.changes.first() }
        testScheduler.runCurrent()
        serve(raws + JsonObject(raws[0] + mapOf("id" to JsonPrimitive(778), "slug" to JsonPrimitive("pushed-1"), "name" to JsonPrimitive("Pushed 1"))))
        h.sync.sync()
        assertEquals(1, heard.await().added)
    }

    @Test fun `reads a title page once for its Preview, length and other names, then serves it from cache`() = runTest {
        val h = build()
        serve(fixtureText)
        h.sync.sync()
        pages["hanime.tv/videos/hentai/ane-koi-1"] = { htmlResponse(Fixtures.read("hanime", "title-ane-koi-1.html")) }
        val both = listOf(async { h.service.titleDetails("ane-koi-1") }, async { h.service.titleDetails("ane-koi-1") }).awaitAll()
        assertEquals(1545, both[0].durationSec)
        assertEquals(listOf("FHD 1080p", "26 min", "Sub EN", "Dub JP"), both[0].badges)
        assertEquals(5 to 180, both[0].storyboard!!.columns to both[0].storyboard!!.tiles)
        assertEquals(7, both[1].altNames.size)
        h.service.titleDetails("ane-koi-1")
        assertEquals(1, asked.count { it == "hanime.tv/videos/hentai/ane-koi-1" })
        assertFailsWith<SourceError.Blocked> { h.service.titleDetails("test-blocked-series-1") }
        assertFailsWith<SourceError.NotFound> { h.service.titleDetails("no-such-title") }
    }

    @Test fun `lists a year by season, and picks a random title`() = runTest {
        val h = build()
        serve(fixtureText)
        h.sync.sync()
        val res = h.service.seasons(null)
        assertEquals(res.years[0], res.year)
        val months = mapOf("Winter" to 1..3, "Spring" to 4..6, "Summer" to 7..9, "Fall" to 10..12)
        for (s in res.seasons) for (c in s.items) assertTrue(c.releasedAt.substring(5, 7).toInt() in months.getValue(s.season.name))
        assertEquals(2014, h.service.seasons(2014).year)
        assertTrue(h.service.random().slug.isNotEmpty())
    }

    // --- streams (tests/integration/hanime-stream.test.ts) ---

    private val file = "https://cdn.vintageporno.stream/Ane%20Koi%2001%20Sub.mp4"
    private fun page(src: String, h1: String = "Ane Koi episode 1") =
        """<html><h1>$h1</h1><div data-item="${"""{"sources":[{"src":"$src"}]}""".replace("\"", "&quot;")}"></div></html>"""

    private fun withPosts() {
        val site = "https://hentaibros.net"
        pages["hentaibros.net/sitemap_index.xml"] = { htmlResponse("<sitemapindex><sitemap><loc>$site/post-sitemap.xml</loc></sitemap></sitemapindex>") }
        pages["hentaibros.net/post-sitemap.xml"] = {
            htmlResponse("<urlset><url><loc>$site/ane-koi-episode-1/</loc></url><url><loc>$site/kotowari-episode-1/</loc></url></urlset>")
        }
        pages["hentaibros.net/ane-koi-episode-1/"] = { htmlResponse(page(file)) }
        pages["hentaibros.net/kotowari-episode-1/"] = { htmlResponse("<title>Just a moment...</title>", 503) }
    }

    @Test fun `finds the title's episode page and answers with its video, once`() = runTest {
        withPosts()
        val h = build()
        serve(fixtureText)
        h.sync.sync()
        val s = h.streams.stream("ane-koi-1")
        assertEquals(app.echo.core.model.hanime.HanimeStream(file, "https://hentaibros.net/ane-koi-episode-1/", "Ane Koi episode 1"), s)
        h.streams.stream("ane-koi-1")
        assertEquals(1, asked.count { it == "hentaibros.net/ane-koi-episode-1/" })
    }

    @Test fun `lists only the titles with a video, everywhere`() = runTest {
        withPosts()
        val h = build()
        serve(fixtureText)
        h.sync.sync()
        assertEquals(listOf("ane-koi-1", "kotowari-1"), h.service.list(query(size = 60)).items.map { it.slug }.sorted())
        assertEquals(2, h.service.status().titles)
        assertEquals(listOf("ane-koi-1"), h.service.suggest("ane", 6).filterIsInstance<HanimeSuggestion.Title>().map { it.card.slug })
        // Its series has two episodes, but only one has a video.
        assertEquals(emptyList(), h.service.title("ane-koi-1").episodes)
        assertFailsWith<SourceError.NoVideo> { h.service.title("ane-koi-2") }
        val saved = EchoJson.decodeFromString(HanimePostsFile.serializer(), File(dir, "hentaibros-posts.json").readText())
        assertEquals(listOf("ane-koi-episode-1", "kotowari-episode-1"), saved.slugs.sorted())
    }

    @Test fun `answers NO_VIDEO for a title the site doesn't have, and applies the content rules`() = runTest {
        withPosts()
        val h = build()
        serve(fixtureText)
        h.sync.sync()
        assertFailsWith<SourceError.NoVideo> { h.streams.stream("ane-koi-2") }
        assertFailsWith<SourceError.Blocked> { h.streams.stream("test-blocked-series-1") }
        assertFailsWith<SourceError.NotFound> { h.streams.stream("no-such-title") }
        assertEquals(0, asked.count { it.endsWith("-episode-1/") })
    }

    @Test fun `stops asking hentaibros for a while after a bot check`() = runTest {
        withPosts()
        val h = build()
        serve(fixtureText)
        h.sync.sync()
        assertFailsWith<SourceError.Busy> { h.streams.stream("kotowari-1") }
        // The pause covers every request to the site, not only that page.
        assertFailsWith<SourceError.Busy> { h.streams.stream("ane-koi-1") }
        assertEquals(listOf("hentaibros.net/kotowari-episode-1/"), asked.filter { it.endsWith("-episode-1/") })
    }

    // --- catalog, sync helpers and matching (unit tests) ---

    private val records = fixture().mapNotNull { HanimeSchema.rawTitle(it) }
        .filterNot(app.echo.source.hanime.HanimeMappers::isBlockedTitle).map(app.echo.source.hanime.HanimeMappers::toRecord)

    @Test fun `searches names, other languages and tags, best first`() {
        val catalog = HanimeCatalog(records, setOf("test-blocked-series-1"))
        assertEquals(listOf("ane-koi-1", "ane-koi-2"), catalog.search("ane koi").map { it.entry.slug })
        assertTrue(catalog.search("fuku")[0].entry.slug.startsWith("yabai-fukushuu"))
        assertTrue(catalog.search("復讐").any { it.entry.slug == "yabai-fukushuu-yami-site-2" })
        assertEquals(2, catalog.search("위험해").size)
        assertTrue(catalog.search("yuri").isNotEmpty())
        assertEquals(emptyList(), catalog.search("zzzz-nothing"))
        assertEquals("ane-koi-2", catalog.search("Ane Koi 2")[0].entry.slug)
    }

    @Test fun `groups series by episode, counts tags and studios, marks new uploads`() {
        val catalog = HanimeCatalog(records, setOf("test-blocked-series-1"))
        assertEquals(listOf(1, 2), catalog.seriesOf("ane koi").map { it.episode })
        assertTrue((catalog.tag("blow-job")?.count ?: 0) > 0)
        assertTrue(catalog.studioList().all { (it.count ?: 0) > 0 })
        assertTrue(catalog.isBlocked("test-blocked-series-1"))
        val one = catalog["ane-koi-1"]!!
        val similar = catalog.similar(one, 5)
        assertTrue(similar.isNotEmpty() && similar.all { it.seriesKey != "ane koi" })
        val two = catalog["ane-koi-2"]!!
        val card = catalog.card(two, two.uploadedMs + 60_000)
        assertTrue(card.isNew)
        assertEquals(2, card.episode)
        assertTrue(!catalog.card(two, two.uploadedMs + 30 * 86_400_000L).isNew)
    }

    @Test fun `diffs by id and ignores view counts`() {
        val before = HanimeCatalog(records.take(5))
        val next = listOf(records[0].copy(views = records[0].views + 1000), records[1].copy(name = "Renamed"), records[2], records[3], records[6])
        val changes = HanimeSync.diff(before, next, "2026-11-17T00:00:00Z")
        assertEquals(
            listOf(HanimeChangeKind.UPDATED to records[1].slug, HanimeChangeKind.ADDED to records[6].slug, HanimeChangeKind.REMOVED to records[4].slug),
            changes.map { it.kind to it.slug },
        )
        assertEquals(listOf("name"), changes[0].fields)
    }

    @Test fun `takes the views from about a week ago as the trending baseline`() {
        val t = Instant.parse("2026-11-17T12:00:00Z").toEpochMilli()
        assertNull(HanimeSync.baselineOf(HanimeViewsFile(), t))
        assertNull(HanimeSync.baselineOf(HanimeViewsFile(mapOf("2026-11-17" to mapOf("1" to 5L))), t))
        val b = HanimeSync.baselineOf(
            HanimeViewsFile(mapOf("2026-11-05" to mapOf("1" to 1L), "2026-11-10" to mapOf("1" to 10L), "2026-11-16" to mapOf("1" to 20L))),
            t,
        )
        assertEquals(10L, b?.views?.get(1))
    }

    private val posts = listOf(
        "boku-ni-sexfriend-ga-dekita-riyuu-episode-3",
        "boku-ni-sexfriend-ga-dekita-riyuu-episode-2",
        "shinsei-kourin-dacryon-runa-episode-1",
        "kanpeki-ojou-sama-no-watakushi-ga-dogeza-de-mazo-ochi-suru-choro-in-na-wakenai-desu-wa-episode-4",
        "samurai-hormone-the-animation-episode-1",
        "blackmail-ii-episode-1",
        "m-okui-last-order-episode-1",
    ).map(StreamMatch::streamPost)

    private fun title(slug: String, name: String) = object : StreamMatch.MatchableTitle {
        override val slug = slug
        override val name = name
        override val altTitles = emptyList<String>()
    }

    @Test fun `matches other spellings, added subtitles and the animation, by episode`() {
        assertEquals("boku-ni-sexfriend-ga-dekita-riyuu-episode-3", StreamMatch.matchPost(title("boku-ni-sefure-ga-dekita-riyuu-3", "Boku ni Sefure ga Dekita Riyuu 3"), posts)?.slug)
        assertEquals("shinsei-kourin-dacryon-runa-episode-1", StreamMatch.matchPost(title("shinsei-kourin-dacryon-luna-1", "Shinsei Kourin Dacryon Luna 1"), posts)?.slug)
        assertEquals(
            "kanpeki-ojou-sama-no-watakushi-ga-dogeza-de-mazo-ochi-suru-choro-in-na-wakenai-desu-wa-episode-4",
            StreamMatch.matchPost(title("kanpeki-ojou-sama-no-watakushi-4", "Kanpeki Ojou-sama no Watakushi 4"), posts)?.slug,
        )
        assertEquals("samurai-hormone-the-animation-episode-1", StreamMatch.matchPost(title("samurai-hormone-1", "Samurai Hormone 1"), posts)?.slug)
        // No number counts as episode 1.
        assertEquals("m-okui-last-order-episode-1", StreamMatch.matchPost(title("m-ogui-last-order", "M Ogui: Last Order"), posts)?.slug)
    }

    @Test fun `never matches another episode or an unrelated title`() {
        assertNull(StreamMatch.matchPost(title("boku-ni-sefure-ga-dekita-riyuu-4", "Boku ni Sefure ga Dekita Riyuu 4"), posts))
        assertNull(StreamMatch.matchPost(title("romance-wa-tsurugi-no-kagayaki-1", "Romance wa Tsurugi no Kagayaki 1"), posts))
    }

    @Test fun `keeps HanimeRef counts out of a plain title tag list`() {
        assertEquals(HanimeRef("blow-job", "blow job"), HanimeRef(app.echo.source.hanime.HanimeConstants.slugify("blow job"), "blow job"))
    }
}
