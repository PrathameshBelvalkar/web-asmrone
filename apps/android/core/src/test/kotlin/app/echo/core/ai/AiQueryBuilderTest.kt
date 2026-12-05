package app.echo.core.ai

import app.echo.core.http.EchoHttp
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiQueryBuilderTest {

    @Test
    fun `local reading needs a source or a playlist, and keeps the words`() {
        val q = AiQueryBuilder.local("Mother son hentai new")!!
        assertEquals(AiSource.HENTAI, q.source)
        assertEquals(AiSort.NEWEST, q.sort)
        assertEquals(listOf("mother", "son"), q.keywords)
        assertEquals(AiIntent.MAKE_PLAYLIST, AiQueryBuilder.local("rainy sleep playlist")!!.intent)
        assertEquals(listOf("Sleep Induction"), AiQueryBuilder.local("rainy sleep playlist")!!.tags)
        assertEquals(AiSource.JAV, AiQueryBuilder.local("latest uncensored jav")!!.source)
        assertEquals(null, AiQueryBuilder.local("how are you"))
        assertEquals(AiSource.MANGA, AiQueryBuilder.local("how are you", AiSource.MANGA)!!.source)
        assertEquals(AiIntent.CHAT, AiQueryBuilder.parse("""{"intent":"chat","reply":"Hi!"}""").intent)
    }

    @Test
    fun `asmr_one searches sound words in Japanese, tags stay tokens`() {
        val q = AiQueryBuilder.parse("""{"intent":"make_playlist","source":"asmr","keywords":["rain"],"tags":["binaural"]}""", null)
        assertEquals("雨音 \$tag:Binaural\$", AiQueryBuilder.asmrKeyword(q, tokens = true))
        assertEquals("rain binaural", AiQueryBuilder.asmrKeyword(q, tokens = false))
        assertEquals("雨音", AiQueryBuilder.japaneseKeywords(q))
        assertEquals("maid", AiQueryBuilder.japanese("maid"))
    }

    @Test
    fun `the rainy playlist answer becomes a safe query`() {
        val q = AiQueryBuilder.parse(
            """{"intent":"make_playlist","source":"asmr","keywords":["rain","sound"],"tags":["rain","sleep","binaural"],
               "voiceActor":null,"maxMinutes":60,"sort":"popular","limit":10,"playlistName":"Rainy Sound Playlist"}""",
        )
        assertEquals(AiIntent.MAKE_PLAYLIST, q.intent)
        assertEquals(AiSource.ASMR, q.source)
        assertEquals(listOf("Sleep Induction", "Binaural"), q.tags) // known tags in asmr.one's spelling
        assertEquals(listOf("rain"), q.keywords) // "sound" is noise; the unknown tag "rain" is a word
        assertEquals(60, q.maxMinutes)
        assertEquals("雨音 \$tag:Sleep Induction\$ \$tag:Binaural\$", AiQueryBuilder.asmrKeyword(q))
        assertEquals("rain sleep induction binaural", AiQueryBuilder.asmrKeyword(q, tokens = false))
    }

    @Test
    fun `hostile values can't inject tokens or blow up limits`() {
        val q = AiQueryBuilder.parse(
            """{"intent":"search","source":"asmr","keywords":["${'$'}tag:Gore${'$'} rain"],"voiceActor":"x${'$'} ${'$'}va:evil",
               "limit":9999,"minMinutes":900,"maxMinutes":-5}""",
        )
        assertTrue(q.keywords.none { '$' in it })
        assertFalse(AiQueryBuilder.asmrKeyword(q).contains("\$tag:Gore"))
        assertEquals(AiQueryBuilder.MAX_LIMIT, q.limit)
        assertEquals(1, q.minMinutes) // swapped after clamping: 600 and 1
        assertEquals(600, q.maxMinutes)
        assertTrue(q.voiceActor!!.none { it == '$' })
        assertEquals(1, AiQueryBuilder.asmrKeyword(q).count { it == '$' } / 2) // only the app's own va token
    }

    @Test
    fun `garbage, fences and aliases`() {
        assertEquals(AiIntent.UNSUPPORTED, AiQueryBuilder.parse("I can't help with that").intent)
        assertEquals(AiIntent.UNSUPPORTED, AiQueryBuilder.parse("""{"intent":"hack the planet"}""").intent)
        val fenced = AiQueryBuilder.parse("```json\n{\"intent\":\"playlist\",\"source\":\"anime\",\"sort\":\"latest\",\"limit\":\"5\"}\n```")
        assertEquals(AiIntent.MAKE_PLAYLIST, fenced.intent)
        assertEquals(AiSource.HENTAI, fenced.source)
        assertEquals(AiSort.NEWEST, fenced.sort)
        assertEquals(5, fenced.limit)
        assertNull(AiQueryBuilder.parse("""{"intent":"search","artist":"null"}""").artist)
    }

    @Test
    fun `a search without words takes them from the question`() {
        val empty = AiQueryBuilder.parse("""{"intent":"make_playlist","source":"asmr","keywords":[],"tags":[]}""")
        val q = AiQueryBuilder.withQuestionWords(empty, "Make rainy sound playlist with whispering")
        assertEquals(listOf("rain"), q.keywords)
        assertEquals(listOf("Whispering"), q.tags)
        assertEquals(listOf("rain", "story"), AiQueryBuilder.parse("""{"intent":"search","keywords":["rainy","story"]}""").keywords)
        val latest = AiQueryBuilder.parse("""{"intent":"search","source":"hentai","sort":"newest"}""")
        assertEquals(latest, AiQueryBuilder.withQuestionWords(latest, "what's new in hentai this season"))
    }

    @Test
    fun `the filter chip wins, and other sources keep tags as words`() {
        val q = AiQueryBuilder.parse("""{"intent":"search","source":"asmr","tags":["maid","full colour"]}""", forcedSource = AiSource.MANGA)
        assertEquals(AiSource.MANGA, q.source)
        assertTrue(q.tags.isEmpty())
        assertEquals(listOf("maid", "full", "colour"), q.keywords)
    }

    @Test
    fun `follow ups carry one compact previous turn`() {
        val prev = AiQuery(AiIntent.SEARCH, keywords = listOf("rain"), tags = listOf("Binaural"))
        val messages = AiPrompt.messages("only shorter ones", AiSource.ASMR, "Rain for sleep" to prev)
        assertEquals(listOf("system", "user", "assistant", "user"), messages.map { it.role })
        assertEquals("[source: asmr] only shorter ones", messages.last().content)
        assertTrue(messages[2].content.length < 200)
        assertTrue(AiPrompt.SYSTEM.length < 1200) // stays a few hundred tokens
    }
}

class LlmClientTest {
    private val server = MockWebServer()
    private val client get() = LlmClient(EchoHttp.shared(), LlmProvider.GROQ, server.url("/openai/v1/"))

    @BeforeEach fun start() = server.start()
    @AfterEach fun stop() = server.close()

    @Test
    fun `json completion sends a small JSON-mode request and reads usage`() = runTest {
        server.enqueue(
            MockResponse(
                body = """{"choices":[{"message":{"role":"assistant","content":"{\"intent\":\"search\"}"}}],
                    "usage":{"prompt_tokens":260,"completion_tokens":40}}""",
            ),
        )
        val answer = client.chatJson("gsk_secret", "openai/gpt-oss-20b", AiPrompt.messages("rain", null, null))
        assertEquals("{\"intent\":\"search\"}", answer.content)
        assertEquals(300, answer.totalTokens)
        val request = server.takeRequest()
        assertEquals("/openai/v1/chat/completions", request.target)
        assertEquals("Bearer gsk_secret", request.headers["Authorization"])
        val body = request.body!!.utf8()
        assertTrue("\"json_object\"" in body)
        assertTrue("\"reasoning_effort\":\"low\"" in body)
        assertTrue("\"max_tokens\":400" in body)
    }

    @Test
    fun `models keep only chat models`() = runTest {
        server.enqueue(MockResponse(body = """{"data":[{"id":"whisper-large-v3"},{"id":"openai/gpt-oss-20b"},{"id":"meta-llama/llama-prompt-guard-2-22m"},{"id":"qwen/qwen3.8-27b"},{"id":"canopylabs/orpheus-v1-english"}]}"""))
        assertEquals(listOf("openai/gpt-oss-20b", "qwen/qwen3.8-27b"), client.models("k"))
    }

    @Test
    fun `errors map to what the app explains`() = runTest {
        server.enqueue(MockResponse(code = 401, body = """{"error":{"message":"Invalid API Key"}}"""))
        assertFalse(client.verify("bad"))
        server.enqueue(MockResponse(code = 429, headers = Headers.headersOf("retry-after", "12")))
        assertEquals(12, assertFailsWith<LlmError.RateLimited> { client.chatJson("k", "m", emptyList()) }.retryAfterSec)
        server.enqueue(MockResponse(code = 404, body = """{"error":{"message":"The model `llama-3.1-8b-instant` does not exist","code":"model_not_found"}}"""))
        assertEquals("llama-3.1-8b-instant", assertFailsWith<LlmError.ModelGone> { client.chatJson("k", "llama-3.1-8b-instant", emptyList()) }.model)
        server.enqueue(MockResponse(code = 500, body = "oops"))
        val failed = assertFailsWith<LlmError.Failed> { client.chatJson("gsk_secret", "m", emptyList()) }
        assertFalse("gsk_secret" in (failed.message ?: ""))
    }
}
