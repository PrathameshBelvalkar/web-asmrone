package app.echo.core.text

/**
 * JavaScript's text rules, for parsers ported from Node that must give the same strings.
 *
 * - `\s` in JavaScript also matches no-break and other Unicode spaces; Java's `\s` is ASCII only.
 * - `String.prototype.trim()` removes the same set.
 * - `\b` in JavaScript only knows ASCII word characters; Android's regex engine (ICU) counts every letter.
 */
public object JsText {
    /** The characters JavaScript's `\s` matches, as the inside of a character class. */
    public const val SPACE_CLASS: String =
        "\\t\\n\\u000B\\f\\r \\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff"

    /** JavaScript's `\s` (one character). */
    public const val SPACE: String = "[$SPACE_CLASS]"

    /** JavaScript's `\b` before or after an ASCII word: write `${B}word$B`. Only right next to word characters. */
    public const val WORD_START: String = "(?<![A-Za-z0-9_])"
    public const val WORD_END: String = "(?![A-Za-z0-9_])"

    private val SPACES = Regex("$SPACE+")
    private val EDGES = Regex("^$SPACE+|$SPACE+$")

    /** `text.trim()`. */
    public fun trim(text: String): String = text.replace(EDGES, "")

    /** `text.replace(/\s+/g, ' ').trim()`. */
    public fun collapse(text: String): String = trim(text.replace(SPACES, " "))

    /** `text.split(/\s+/)`. */
    public fun splitSpaces(text: String): List<String> = text.split(SPACES)
}
