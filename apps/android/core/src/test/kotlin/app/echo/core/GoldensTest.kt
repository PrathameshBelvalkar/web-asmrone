package app.echo.core

import app.echo.core.testing.AsmrFixtures
import app.echo.core.testing.Fixtures
import app.echo.core.testing.Goldens
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GoldensTest {
    private fun json(text: String) = Json.parseToJsonElement(text)

    @Test
    fun `every golden belongs to a known source and an existing fixture`() {
        val folders = Goldens.root.listFiles().orEmpty().filter { it.isDirectory }
        assertTrue(folders.isNotEmpty())
        folders.forEach { dir ->
            val source = SourceId.fromId(dir.name)
            assertTrue(source != null && source.hasFixtures, "golden folder for unknown source ${dir.name}")
            val fixtures = File(Fixtures.root, dir.name).listFiles().orEmpty().map { it.nameWithoutExtension }.toSet()
            dir.listFiles().orEmpty().filter { it.extension == "json" }.forEach { golden ->
                val fixture = golden.name.removeSuffix(".json").substringBeforeLast('.')
                assertTrue(fixture in fixtures, "golden ${dir.name}/${golden.name} has no fixture $fixture")
            }
        }
    }

    @Test
    fun `every source with fixtures has goldens`() {
        SourceId.entries.filter { it.hasFixtures }.forEach { source ->
            val files = File(Goldens.root, source.id).listFiles().orEmpty()
            assertTrue(files.any { it.extension == "json" }, "no goldens for ${source.id}")
        }
    }

    @Test
    fun `reads a golden by fixture and parser`() {
        val video = Goldens.read("hentaibros", "episode-can-can-bunny-episode-2.html", "episodeVideoOf")
        assertEquals("Can Can Bunny episode 2", video.jsonObject["title"]?.jsonPrimitive?.content)
    }

    @Test
    fun `compares without key order, treats missing as null and numbers by value`() {
        assertNull(Goldens.firstDifference(json("""{"a":1,"b":null}"""), json("""{"a":1.0}""")))
        assertNull(Goldens.firstDifference(json("""{"a":1,"b":2}"""), json("""{"b":2,"a":1}""")))
        assertEquals(
            "$.items[1].t: expected \"x\", got \"y\"",
            Goldens.firstDifference(json("""{"items":[{},{"t":"x"}]}"""), json("""{"items":[{},{"t":"y"}]}""")),
        )
        assertEquals("$.n: expected \"1\", got 1", Goldens.firstDifference(json("""{"n":"1"}"""), json("""{"n":1}""")))
        assertEquals(
            "$: expected 2 items, got 1",
            Goldens.firstDifference(json("[1,2]"), json("[1]")),
        )
        assertFailsWith<AssertionError> {
            Goldens.assertMatches("hentaibros", "sitemap_index.xml", "postSitemapsOf", json("[]"))
        }
    }

    @Test
    fun `asmr one builders match the TypeScript helper`() {
        val work = AsmrFixtures.work(mapOf("id" to JsonPrimitive(7)))
        assertEquals("7", work["id"]?.jsonPrimitive?.content)
        assertEquals("[RJ123] Title", work["title"]?.jsonPrimitive?.content)
        val page = AsmrFixtures.worksResponse(listOf(work), totalCount = 40)
        assertEquals("40", page["pagination"]?.jsonObject?.get("totalCount")?.jsonPrimitive?.content)
        val mp3 = AsmrFixtures.TREE[1].jsonObject
        assertEquals("mp3", mp3["title"]?.jsonPrimitive?.content)
        assertEquals(listOf("b.wav", "a.wav"), mp3["children"]!!.jsonArray.map { it.jsonObject["title"]!!.jsonPrimitive.content })
        assertEquals("Zeta", AsmrFixtures.TAGS[0].jsonObject["i18n"]!!.jsonObject["en-us"]!!.jsonObject["name"]!!.jsonPrimitive.content)
    }
}
