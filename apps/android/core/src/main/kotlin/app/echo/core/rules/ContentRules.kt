package app.echo.core.rules

/**
 * Content rules shared by the Manga, JAV and Hentai areas (`lib/content-rules.ts`). They are fixed in
 * the code, not settings. A refused item becomes `SourceError.Blocked` (451).
 *
 * The word lists are copied word for word. One thing differs in how they are written: JavaScript's `\b`
 * only knows ASCII word characters, while Android's regex engine (ICU) counts Japanese and Chinese
 * letters as word characters too, so `\bJS\b` would stop matching `JS女子`. Every `\b` is therefore
 * spelled as an ASCII look-around, which matches exactly what Node matches.
 */
public object ContentRules {
    /**
     * Words that name a blocked tag or a variant of one (`loli`, `lolibaba`, `shota`), matched anywhere
     * in a search, a tag name or a tag slug. `shota` followed by `r` is left alone: Shotaro is a common
     * Japanese given name.
     */
    public val BLOCKED_WORD: Regex = Regex("loli|shota(?!r)|toddler", RegexOption.IGNORE_CASE)

    private val CHILD_TITLE_WORDS = listOf(
        "loli",
        "shota(?!r)",
        "toddler",
        "elementary school",
        "grade school",
        "middle school",
        "junior high",
        "\\bJ[SC]\\b",
        "\\bchild(?:ren)?\\b",
        "\\bkids?\\b",
        "小学",
        "中学",
        "女子中",
        "男子中",
        "幼女",
        "幼児",
        "幼稚園",
        "園児",
        "ロリ",
        "ショタ",
        "児童",
        "初中",
        "萝莉",
        "正太",
    )

    /**
     * Titles that say the characters are children: school years below high school and words for young
     * children, in English, Japanese and Chinese. Tags are incomplete on the sites, so titles are checked too.
     */
    public val BLOCKED_TITLE: Regex = jsRegex(CHILD_TITLE_WORDS)

    /**
     * JAV titles also name the school roles whose genres are blocked (schoolgirl, school and sailor
     * uniforms), since list cards carry the title but not the genres.
     */
    public val BLOCKED_JAV_TITLE: Regex = jsRegex(
        CHILD_TITLE_WORDS + listOf(
            "school ?girls?",
            "school uniform",
            "sailor uniform",
            "school swimsuit",
            "\\bJK\\b",
            "女子校生",
            "女子高生",
            "セーラー服",
            "スク水",
        ),
    )

    /**
     * A case-insensitive alternation of [words] that behaves like the same JavaScript `/…/i` regex:
     * `\b` becomes an ASCII word boundary.
     */
    public fun jsRegex(words: List<String>): Regex =
        Regex(words.joinToString("|") { asciiBoundaries(it) }, RegexOption.IGNORE_CASE)

    private const val W = "[A-Za-z0-9_]"
    private const val BOUNDARY = "(?:(?<=$W)(?!$W)|(?<!$W)(?=$W))"

    /** Replaces each `\b` (not `\\b`) in [pattern] with an ASCII-only word boundary. */
    public fun asciiBoundaries(pattern: String): String = pattern.replace(Regex("""(?<!\\)\\b"""), Regex.escapeReplacement(BOUNDARY))
}
