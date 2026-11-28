package app.echo.core.testing

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.io.File

/**
 * What the TypeScript parsers return for each shared fixture (`web/backend-express/tests/goldens`,
 * written by `npm run dump-goldens`). A Kotlin parser test encodes its result to JSON and checks it
 * equals the golden for the same fixture and parser:
 *
 * ```kotlin
 * val listing = parseListing(Fixtures.read("hasmr", "home.html"), "https://hentaiasmr.moe")
 * Goldens.assertMatches("hasmr", "home.html", "parseListing", Json.encodeToJsonElement(listing))
 * ```
 *
 * Objects compare without key order, a missing field equals `null`, and numbers compare by value
 * (`3` equals `3.0`).
 */
public object Goldens {
    public val root: File by lazy {
        val path = System.getProperty("echo.goldens")
            ?: error("echo.goldens is not set. Run tests through Gradle (the echo.jvm.library plugin sets it).")
        File(path).also { check(it.isDirectory) { "Golden folder not found: $it" } }
    }

    /** `tests/goldens/<source>/<fixture without extension>.<parser>.json`. */
    public fun file(source: String, fixture: String, parser: String): File =
        File(File(root, source), "${fixture.substringBeforeLast('.')}.$parser.json")
            .also { check(it.isFile) { "Golden not found: $it (run npm run dump-goldens)" } }

    public fun read(source: String, fixture: String, parser: String): JsonElement =
        Json.parseToJsonElement(file(source, fixture, parser).readText())

    /**
     * Throws an [AssertionError] naming the first differing path, e.g. `$.items[3].title`. With [onlyActualFields],
     * golden fields the Kotlin model doesn't have are ignored (zod `looseObject` passes unknown fields through, the
     * Kotlin classes keep only what the app reads); every field the Kotlin model has must still match.
     */
    public fun assertMatches(
        source: String,
        fixture: String,
        parser: String,
        actual: JsonElement,
        onlyActualFields: Boolean = false,
    ) {
        val difference = firstDifference(read(source, fixture, parser), actual, onlyActualFields = onlyActualFields)
        if (difference != null) throw AssertionError("$source/$fixture → $parser differs from the golden: $difference")
    }

    /** The first place [expected] and [actual] differ, or null when they match. */
    public fun firstDifference(
        expected: JsonElement,
        actual: JsonElement,
        path: String = "$",
        onlyActualFields: Boolean = false,
    ): String? = when {
        expected is JsonObject && actual is JsonObject ->
            (if (onlyActualFields) actual.keys.toSortedSet() else (expected.keys + actual.keys).sorted()).firstNotNullOfOrNull {
                firstDifference(expected[it] ?: JsonNull, actual[it] ?: JsonNull, "$path.$it", onlyActualFields)
            }
        expected is JsonArray && actual is JsonArray ->
            if (expected.size != actual.size) {
                "$path: expected ${expected.size} items, got ${actual.size}"
            } else {
                expected.indices.firstNotNullOfOrNull { firstDifference(expected[it], actual[it], "$path[$it]", onlyActualFields) }
            }
        expected is JsonPrimitive && actual is JsonPrimitive && samePrimitive(expected, actual) -> null
        else -> "$path: expected ${short(expected)}, got ${short(actual)}"
    }

    private fun samePrimitive(a: JsonPrimitive, b: JsonPrimitive): Boolean {
        if (a is JsonNull || b is JsonNull) return a is JsonNull && b is JsonNull
        if (a.isString != b.isString) return false
        if (a.isString) return a.content == b.content
        val x = a.doubleOrNull
        val y = b.doubleOrNull
        return if (x != null && y != null) x == y else a.content == b.content
    }

    private fun short(e: JsonElement): String = e.toString().let { if (it.length > 120) it.take(117) + "..." else it }
}
