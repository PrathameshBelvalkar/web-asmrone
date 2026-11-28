package app.echo.core.text

import java.net.URLEncoder
import java.text.Collator
import java.util.Locale

// Text helpers with Kotlin/Java semantics (`extension/asmrone/util/text.ts`, which copies them from the original
// Kotlin extension).

/** Code-unit string ordering, the same as Kotlin `String.compareTo` (not locale-aware). */
public fun compareText(a: String, b: String): Int = a.compareTo(b).coerceIn(-1, 1)

public fun <T> List<T>.sortedByText(key: (T) -> String): List<T> = sortedWith { x, y -> compareText(key(x), key(y)) }

private val collator: Collator = Collator.getInstance(Locale.ENGLISH).apply { strength = Collator.TERTIARY }
private val CHUNK = Regex("\\d+|\\D+")

/**
 * Natural ordering for file titles: digit runs compare as numbers, so "#2" comes before "#10"; the text between
 * them compares as English collation (Node uses `Intl.Collator('en', { numeric: true })`). Ties fall back to
 * code-unit order so the result is stable.
 */
public fun compareNatural(a: String, b: String): Int {
    val x = CHUNK.findAll(a).map { it.value }.toList()
    val y = CHUNK.findAll(b).map { it.value }.toList()
    for (i in 0 until minOf(x.size, y.size)) {
        val p = x[i]
        val q = y[i]
        val c = if (p[0].isDigit() && q[0].isDigit()) {
            p.trimStart('0').length.compareTo(q.trimStart('0').length).takeIf { it != 0 }
                ?: p.trimStart('0').compareTo(q.trimStart('0'))
        } else {
            collator.compare(p, q)
        }
        if (c != 0) return c.coerceIn(-1, 1)
    }
    return x.size.compareTo(y.size).takeIf { it != 0 } ?: compareText(a, b)
}

public fun <T> List<T>.sortedByNatural(key: (T) -> String): List<T> = sortedWith { x, y -> compareNatural(key(x), key(y)) }

/** Java `URLEncoder` for keywords in a URL path, with space as `%20` (as the Kotlin extension does). */
public fun encodeKeyword(value: String): String = URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")

/** Kotlin `Double.toString`: whole numbers keep one decimal place ("4.0"). */
public fun kotlinDoubleToString(value: Double): String = value.toString()

/** Case-insensitive, literal (non-regex) replace of every occurrence. */
public fun replaceAllLiteralIgnoreCase(text: String, needle: String, replacement: String): String =
    if (needle.isEmpty()) text else text.replace(needle, replacement, ignoreCase = true)

/** Kotlin `String.toBoolean()`: true only for "true" (case-insensitive). */
public fun parseKotlinBoolean(value: String): Boolean = value.equals("true", ignoreCase = true)

/** JavaScript `encodeURIComponent`: what Node puts in ids and query strings. */
public fun encodeURIComponent(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)
    .replace("+", "%20").replace("%21", "!").replace("%27", "'").replace("%28", "(").replace("%29", ")").replace("%7E", "~")

/** JavaScript `decodeURIComponent` (a `+` stays a `+`). */
public fun decodeURIComponent(value: String): String = java.net.URLDecoder.decode(value.replace("+", "%2B"), Charsets.UTF_8)
