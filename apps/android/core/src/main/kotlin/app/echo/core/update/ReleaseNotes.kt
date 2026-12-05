package app.echo.core.update

/**
 * Reads the release notes `.github/scripts/release-notes.mjs` writes: a `## Changelog` list of
 * `- subject ([abc1234](…/commit/abc1234))` lines, and a checksum block of `<sha256>  <file>` lines.
 */
public object ReleaseNotes {
    /** The most bullets the update sheet shows. */
    public const val MAX_NOTES: Int = 8

    private val commitLink = Regex("""\s*\(\[[0-9a-f]{6,40}]\([^)]*\)\)\s*$""")
    private val link = Regex("""\[([^\]]*)]\([^)]*\)""")
    private val emphasis = Regex("""(\*\*|__|`)""")
    private val checksum = Regex("""^([0-9a-fA-F]{64})\s+\*?(\S+)\s*$""")

    /** The changelog's bullets as plain text (links, bold and code marks removed), at most [MAX_NOTES]. */
    public fun changelog(body: String): List<String> {
        val lines = body.lines()
        val start = lines.indexOfFirst { it.trim().equals("## Changelog", ignoreCase = true) }
        val section = if (start >= 0) lines.drop(start + 1).takeWhile { !it.startsWith("## ") } else lines
        return section.asSequence()
            .map { it.trim() }
            .filter { it.startsWith("- ") || it.startsWith("* ") }
            .map { it.drop(2).replace(commitLink, "").replace(link, "$1").replace(emphasis, "").trim() }
            .filter { it.isNotEmpty() }
            .take(MAX_NOTES)
            .toList()
    }

    /** The SHA-256 listed for [fileName] in the notes, lowercase; null if there is none. */
    public fun sha256(body: String, fileName: String): String? = body.lineSequence()
        .mapNotNull { checksum.matchEntire(it.trim()) }
        .firstOrNull { it.groupValues[2] == fileName }
        ?.groupValues?.get(1)?.lowercase()
}
