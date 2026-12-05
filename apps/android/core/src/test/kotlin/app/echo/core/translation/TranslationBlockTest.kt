package app.echo.core.translation

import app.echo.core.Clock
import app.echo.core.testing.mockSitesClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonArray
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Google's block is respected like any site's, and translations kept on disk outlive it. */
class TranslationBlockTest {
    private val server = MockWebServer()
    private var now = 0L
    private val gtx by lazy { GtxTranslator(mockSitesClient(server), Clock { now }) }
    private val en = Languages.ENGLISH
    private val sorry = MockResponse(code = 429, body = "<html><head><title>Sorry...</title></head>unusual traffic from your computer network</html>")

    private fun ok(text: String) = MockResponse(
        headers = headersOf("Content-Type", "application/json"),
        body = buildJsonArray { addJsonArray { addJsonArray { add(text); add("x"); add(JsonNull); add(JsonNull); add(1) } } }.toString(),
    )

    @BeforeEach fun start() = server.start()

    @AfterEach fun stop() = server.close()

    @Test
    fun `a 429 pauses translation 15 minutes, with no request until the pause ends`() = runTest {
        server.enqueue(sorry)
        assertFailsWith<TranslationError> { gtx.translate("猫", en) }
        assertTrue(gtx.isPaused)
        assertFailsWith<TranslationPaused> { gtx.translate("犬", en) }
        assertEquals(1, server.requestCount)

        now += 15 * 60_000L
        server.enqueue(ok("dog"))
        assertEquals("dog", gtx.translate("犬", en))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `the bot-check page with a 403 counts as a block too`() = runTest {
        server.enqueue(MockResponse(code = 403, body = "<title>Sorry...</title> unusual traffic"))
        assertFailsWith<TranslationError> { gtx.translate("猫", en) }
        assertTrue(gtx.isPaused)
    }

    @Test
    fun `while paused, lists keep their originals and nothing is reported again`() = runTest {
        server.enqueue(sorry)
        val failures = mutableListOf<Throwable>()
        val list = ListTranslator(gtx::translate, { failures += it })
        assertNull(list.translate(listOf("猫"), en))
        assertNull(list.translate(listOf("犬"), en))
        assertEquals(1, failures.size) // the 429 itself, once
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `translations on disk are used without asking Google, also after a restart`() = runTest {
        val file = Files.createTempDirectory("tr").resolve("translations.json").toFile()
        server.enqueue(ok("Cat\nDog"))
        ListTranslator(gtx::translate, store = FileTranslationStore(file)).translate(listOf("猫", "犬"), en)
        assertEquals(1, server.requestCount)

        // A new run (new memory cache) with Google blocking: the stored titles still come back.
        server.enqueue(sorry)
        val again = ListTranslator(gtx::translate, store = FileTranslationStore(file)).translate(listOf("犬", "猫"), en)
        assertEquals(mapOf("犬" to "Dog", "猫" to "Cat"), again)
        assertEquals(1, server.requestCount)
        assertEquals("Cat", FileTranslationStore(file).get("en", "猫"))
        assertNull(FileTranslationStore(file).get("ja", "猫")) // per language
    }

    @Test
    fun `a store keeps only the most recent entries`() {
        val file = Files.createTempDirectory("tr").resolve("t.json").toFile()
        val store = FileTranslationStore(file, maxEntries = 2)
        store.putAll("en", mapOf("a" to "A", "b" to "B"))
        store.putAll("en", mapOf("c" to "C"))
        assertNull(FileTranslationStore(file, 2).get("en", "a"))
        assertEquals("C", FileTranslationStore(file, 2).get("en", "c"))
    }
}
