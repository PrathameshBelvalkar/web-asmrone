package app.echo.core.translation

import app.echo.core.model.music.SourceSettings
import app.echo.core.text.compareNatural
import app.echo.core.text.compareText
import app.echo.core.text.encodeKeyword
import app.echo.core.text.kotlinDoubleToString
import app.echo.core.text.parseKotlinBoolean
import app.echo.core.text.replaceAllLiteralIgnoreCase
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.JsonNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Ported from tests/unit/text-and-translation.test.ts and the translation cases of tests/unit/jasmr-parsers.test.ts.
class TextAndTranslationTest {
    @Test
    fun `encodeKeyword matches Java URLEncoder for the characters that differ`() {
        assertEquals("a%20b", encodeKeyword("a b"))
        assertEquals("%21%27%28%29%7E*-._", encodeKeyword("!'()~*-._"))
        assertEquals("%24tag%3Ax%24", encodeKeyword("\$tag:x\$"))
    }

    @Test
    fun `kotlinDoubleToString keeps one decimal for whole numbers`() {
        assertEquals("4.0", kotlinDoubleToString(4.0))
        assertEquals("4.5", kotlinDoubleToString(4.5))
    }

    @Test
    fun `parseKotlinBoolean is true only for true`() {
        assertTrue(parseKotlinBoolean("true"))
        assertTrue(parseKotlinBoolean("TRUE"))
        assertFalse(parseKotlinBoolean("yes"))
    }

    @Test
    fun `replaceAllLiteralIgnoreCase is literal, not regex`() {
        assertEquals("  (x)", replaceAllLiteralIgnoreCase("Foo foo (x)", "foo", ""))
        assertEquals("a-b a-b", replaceAllLiteralIgnoreCase("a.b a.b", ".", "-"))
    }

    @Test
    fun `compareText orders by code unit`() {
        assertTrue(compareText("B", "a") < 0)
        assertEquals(listOf("A", "a", "b"), listOf("b", "A", "a").sortedWith(::compareText))
    }

    @Test
    fun `compareNatural orders numbers by value`() {
        assertEquals(listOf("#1.mp3", "#2.mp3", "#10.mp3"), listOf("#10.mp3", "#2.mp3", "#1.mp3").sortedWith(::compareNatural))
        assertEquals(
            listOf("01_intro.wav", "2_main.wav", "10_end.wav"),
            listOf("10_end.wav", "01_intro.wav", "2_main.wav").sortedWith(::compareNatural),
        )
    }

    @Test
    fun `moveFirstGroupToEnd moves a leading bracketed group to the end, and only that`() {
        assertEquals(" Title[RJ123]", moveFirstGroupToEnd("[RJ123] Title"))
        assertEquals("Title【x】", moveFirstGroupToEnd("【x】Title"))
        assertEquals("Title [x]", moveFirstGroupToEnd("Title [x]"))
    }

    @Test
    fun `splitIntoChunks returns one chunk when everything fits in 1800 characters with separators`() {
        assertEquals(listOf(listOf("a", "b")), splitIntoChunks(listOf("a", "b")))
        assertEquals(1, splitIntoChunks(listOf("x".repeat(900), "y".repeat(899))).size)
    }

    @Test
    fun `splitIntoChunks splits past 1800 and keeps every item in order`() {
        val items = (0 until 10).map { it.toString().repeat(400) }
        val chunks = splitIntoChunks(items)
        assertTrue(chunks.size > 1)
        assertEquals(items, chunks.flatten())
        chunks.forEach { chunk -> assertTrue(chunk.sumOf { it.length } + chunk.size - 1 <= 1800) }
    }

    @Test
    fun `splitIntoChunks keeps a single oversize item in its own chunk`() {
        val big = "z".repeat(2000)
        assertEquals(listOf("a", big), splitIntoChunks(listOf("a", big)).flatten())
    }

    @Test
    fun `parseTranslation joins the translated segments, skipping ones without text`() {
        val body = buildJsonArray {
            addJsonArray {
                addJsonArray { add("Hello "); add("你好 "); add(JsonNull); add(JsonNull); add(1) }
                addJsonArray { add("world"); add("世界"); add(JsonNull); add(JsonNull); add(1) }
            }
            add(JsonNull)
            add("zh")
        }.toString()
        assertEquals("Hello world", GtxTranslator.parseTranslation(body))
        assertEquals("kept", GtxTranslator.parseTranslation("""[[[null, "x"], ["kept", "y"]]]"""))
        assertFailsWith<TranslationError> { GtxTranslator.parseTranslation("""{"error":1}""") }
        Json.parseToJsonElement(body) // the fixture itself is valid JSON
    }

    @Test
    fun `language table has 108 entries, auto excluded from targets, English fallback`() {
        assertEquals(108, Languages.ALL.size)
        assertEquals("ITALIAN", Languages.forCode("it").name)
        assertFalse(Languages.targets().any { it.code == "auto" })
        assertEquals("en", Languages.forCode("xx").code)
        assertEquals("en", Languages.forCode(null).code)
    }

    // --- TitleTranslator (jasmr-parsers.test.ts) ---

    private val calls = mutableListOf<Pair<List<String>, String>>()
    private val fake: suspend (List<String>, TranslationLanguage) -> Map<String, String>? = { list, language ->
        calls += list to language.code
        list.associateWith { "EN:$it" }
    }

    private fun settings(vararg values: Pair<String, Any?>) = SourceSettings.of(mapOf(*values))

    @Test
    fun `translates a batch once, into the Translation Language, skipping blanks and duplicates`() = runTest {
        val t = TitleTranslator({ settings("translationLanguage" to "en") }, fake).lookup(listOf("猫", "猫", " ", "犬"))
        assertEquals("EN:猫", t("猫"))
        assertEquals("unknown", t("unknown"))
        assertEquals(listOf(listOf("猫", "犬") to "en"), calls)
    }

    @Test
    fun `does nothing when switched off or when the target is Japanese`() = runTest {
        val off = TitleTranslator({ settings("jasmrTranslateTitles" to false) }, fake).lookup(listOf("猫"))
        val ja = TitleTranslator({ settings("translationLanguage" to "ja") }, fake).lookup(listOf("猫"))
        assertEquals(listOf("猫", "猫"), listOf(off("猫"), ja("猫")))
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `keeps originals when translation fails`() = runTest {
        val t = TitleTranslator({ null }, { _, _ -> null }).lookup(listOf("猫"))
        assertEquals("猫", t("猫"))
    }

    @Test
    fun `translates descriptions line by line`() {
        assertEquals("EN:一行目\n\nEN:二行目", translateDescription("一行目\n\n二行目") { "EN:$it" })
    }

    @Test
    fun `splits long text into sentence pieces under the limit`() {
        val sentence = "あ".repeat(40) + "。"
        val pieces = splitLongText(sentence.repeat(30), 200)
        assertTrue(pieces.all { it.length <= 200 })
        assertEquals(sentence.repeat(30), pieces.joinToString(""))
        assertEquals(listOf("short"), splitLongText("short"))
        assertEquals(listOf("い".repeat(150) + "、", "う".repeat(150)), splitLongText("い".repeat(150) + "、" + "う".repeat(150), 200))
    }

    @Test
    fun `translates long texts piece by piece and joins them`() = runTest {
        val text = ("え".repeat(299) + "。").repeat(3)
        val t = TitleTranslator({ null }) { list, _ -> list.associateWith { "[${it.length}]" } }.lookup(listOf(text))
        assertEquals("[600] [300]", t(text))
    }

    @Test
    fun `the list translator keeps order, caches, and gives null when a chunk fails`() = runTest {
        var requests = 0
        val translator = ListTranslator({ text, _ -> requests++; text.split("\n").joinToString("\n") { "T:$it" } })
        val en = Languages.ENGLISH
        assertEquals(mapOf("a" to "T:a", "b" to "T:b"), translator.translate(listOf("a", "b"), en))
        translator.translate(listOf("a", "b"), en)
        assertEquals(1, requests)
        // A newline inside one item would shift every later line: it is sent as a space.
        assertEquals("T:x y", translator.translate(listOf("x\ny"), en)?.get("x\ny"))
        val failing = ListTranslator({ _, _ -> throw TranslationError("503") })
        assertEquals(null, failing.translate(listOf("a"), en))
    }
}
