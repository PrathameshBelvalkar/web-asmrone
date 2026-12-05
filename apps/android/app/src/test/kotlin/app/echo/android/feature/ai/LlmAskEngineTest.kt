package app.echo.android.feature.ai

import app.echo.android.testing.FakeLibrary
import app.echo.android.testing.FakePlaylists
import app.echo.core.ai.LlmClient
import app.echo.data.fake.FakeAsmrRepository
import app.echo.data.fake.FakeConfig
import app.echo.data.fake.FakeHentaiRepository
import app.echo.data.fake.FakeJavRepository
import app.echo.data.fake.FakeMangaRepository
import app.echo.data.model.AssistantProvider
import app.echo.data.secure.MemoryApiKeyStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The engine end to end, with the provider answered by a canned reply and the fake catalogue behind it. */
class LlmAskEngineTest {
    private val config = FakeConfig(latencyMs = 0)
    private val playlists = FakePlaylists()
    private val settings = TestSettings()
    private val requests = mutableListOf<String>()

    /** Answers chat/completions with [content] (what the model "said"), or with [status]. */
    private fun engine(content: String, status: Int = 200, hasKey: Boolean = true): LlmAskEngine {
        val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val req = chain.request()
            requests += Buffer().also { req.body?.writeTo(it) }.readUtf8()
            val body = if (status == 200) {
                """{"choices":[{"message":{"content":${quote(content)}}}],"usage":{"prompt_tokens":330,"completion_tokens":90,"total_tokens":420}}"""
            } else {
                """{"error":{"message":"Invalid API Key","code":"invalid_api_key"}}"""
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(status).message("x")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }).build()
        val keys = MemoryApiKeyStore()
        if (hasKey) kotlinx.coroutines.runBlocking { keys.set(AssistantProvider.GROQ, "gsk_" + "a".repeat(48)) }
        return LlmAskEngine(
            settings = settings,
            apiKeys = keys,
            client = { p -> LlmClient(http, p.llm) },
            catalog = AskCatalog({ FakeAsmrRepository(config) }, { FakeMangaRepository(config) }, { FakeJavRepository(config) }, { FakeHentaiRepository(config) }),
            library = FakeLibrary(),
            playlists = playlists,
        )
    }

    private fun quote(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    @Test
    fun `a playlist question picks tracks for about an hour and saves only on create`() = runTest {
        val e = engine("""{"intent":"make_playlist","source":"asmr","keywords":["rain"],"maxMinutes":60,"playlistName":"Rainy sleep"}""")
        val answers = e.answer("Make a rainy sound playlist", AskFilter.ALL, emptyList()).toList()
        assertTrue(answers.first() is AskAnswer.Working)
        val works = answers.last() as AskAnswer.Works
        assertTrue(works.canSave)
        assertEquals("Rainy sleep", works.playlistName)
        assertTrue(works.tracks.sumOf { it.durationMs } <= 70 * 60_000L)
        assertTrue(works.stepsSummary.contains("420 tokens"))
        assertTrue(playlists.playlists.first().isEmpty())

        val id = e.createPlaylist(works.playlistName, works.tracks)!!
        assertEquals(works.tracks.size, playlists.tracks(id).first().size)
    }

    @Test
    fun `the request is small and json-only`() = runTest {
        engine("""{"intent":"search","source":"asmr","keywords":["rain"]}""").answer("rain", AskFilter.ALL, emptyList()).toList()
        val body = requests.single()
        assertTrue(body.contains("json_object"))
        assertTrue(body.length < 3_000)
    }

    @Test
    fun `a search lists works without tracks`() = runTest {
        val answer = engine("""{"intent":"search","source":"asmr","keywords":["rain"]}""")
            .answer("rain asmr", AskFilter.ALL, emptyList()).toList().last() as AskAnswer.Works
        assertTrue(answer.works.isNotEmpty())
        assertFalse(answer.canSave)
    }

    @Test
    fun `manga and hentai questions answer with their cards`() = runTest {
        val manga = engine("""{"intent":"search","source":"manga","keywords":[]}""")
            .answer("new manga", AskFilter.ALL, emptyList()).toList().last()
        assertTrue(manga is AskAnswer.Mixed && manga.manga.isNotEmpty())
        val hentai = engine("""{"intent":"search","source":"hentai","sort":"newest"}""")
            .answer("what's new in hentai", AskFilter.ALL, emptyList()).toList().last()
        assertTrue(hentai is AskAnswer.Mixed && hentai.hentai.isNotEmpty())
    }

    @Test
    fun `unsupported answers with the model's reply`() = runTest {
        val a = engine("""{"intent":"unsupported","reply":"I can't book flights."}""")
            .answer("book me a flight", AskFilter.ALL, emptyList()).toList().last()
        assertEquals("I can't book flights.", (a as AskAnswer.Text).text)
    }

    @Test
    fun `a refused key says to check it, without the key`() = runTest {
        val a = engine("", status = 401).answer("rain", AskFilter.ALL, emptyList()).toList().last()
        val msg = (a as AskAnswer.Failed).message
        assertTrue(msg.contains("API key"))
        assertFalse(msg.contains("gsk_"))
    }

    @Test
    fun `no key, no call`() = runTest {
        val a = engine("{}", hasKey = false).answer("rain", AskFilter.ALL, emptyList()).toList().last()
        assertTrue(a is AskAnswer.Failed)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `a follow-up sends the previous question and query`() = runTest {
        val e = engine("""{"intent":"search","source":"asmr","keywords":["rain"],"tags":["Binaural"]}""")
        val first = e.answer("rain asmr", AskFilter.ALL, emptyList()).toList().last()
        requests.clear()
        e.answer("only binaural", AskFilter.ALL, listOf(AskTurn(1, "rain asmr", first))).toList()
        assertTrue(requests.single().contains("rain asmr"))
    }

    @Test
    fun `a model that declines an adult search still gets the search, read on the device`() = runTest {
        val a = engine("""{"intent":"unsupported","reply":"I'm sorry, but I can't help with that."}""")
            .answer("Mother son hentai new", AskFilter.ALL, emptyList()).toList().last()
        assertTrue("got $a", a is AskAnswer.Mixed || (a is AskAnswer.Text && a.text.startsWith("I couldn't find")))
        assertEquals(app.echo.core.ai.AiSource.HENTAI, a.query?.source)
        assertEquals(listOf("mother", "son"), a.query?.keywords)
    }

    @Test
    fun `small talk is answered with the model's reply`() = runTest {
        val a = engine("""{"intent":"chat","reply":"Doing great! Want some rain sounds?"}""")
            .answer("how are you", AskFilter.ALL, emptyList()).toList().last()
        assertEquals("Doing great! Want some rain sounds?", (a as AskAnswer.Text).text)
    }

    @Test
    fun `a used-up quota still answers a clear question, without the provider`() = runTest {
        val a = engine("", status = 429).answer("rain asmr", AskFilter.ALL, emptyList()).toList().last()
        assertTrue("got $a", a is AskAnswer.Works)
        assertEquals("Read on this device", (a as AskAnswer.Works).stepsSummary)
        val vague = engine("", status = 429).answer("hello there", AskFilter.ALL, emptyList()).toList().last()
        assertTrue(vague is AskAnswer.Failed)
    }

    @Test
    fun `a 30 minute playlist skips tracks far longer than that`() = runTest {
        val works = engine("""{"intent":"make_playlist","source":"asmr","keywords":["rain"],"maxMinutes":30,"playlistName":"30 minute rain playlist"}""")
            .answer("30 minute rain playlist", AskFilter.ALL, emptyList()).toList().last() as AskAnswer.Works
        assertTrue(works.tracks.sumOf { it.durationMs } <= 40 * 60_000L)
        assertEquals("Rain", works.playlistName)
    }
}
