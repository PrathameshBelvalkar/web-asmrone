package app.echo.data.remote

import app.echo.core.Section
import app.echo.core.SourceId

/**
 * Which ASMR source a call goes to (`extension/source-router.ts`):
 *
 * - Calls about one item (work, track, artist, lyrics, stream) go to the source that owns its id. Ids of the other
 *   sources carry a prefix (`jasmr:`, `jnet:`, `hasmr:`); asmr.one owns every id without one.
 * - Feeds with no id (home, search, suggestions, feed) go to the source picked last in 0.1 Source switcher.
 */
object AsmrRouting {
    /** Id prefix of each non-asmr.one source, as in Node's constants. */
    val PREFIXES: Map<SourceId, String> = mapOf(
        SourceId.JASMR to "jasmr:",
        SourceId.JNET to "jnet:",
        SourceId.HASMR to "hasmr:",
    )

    /** The source that owns [id]. */
    fun ownerOf(id: String): SourceId =
        PREFIXES.entries.firstOrNull { (_, prefix) -> id.startsWith(prefix) }?.key ?: SourceId.ASMRONE

    /** The ASMR source for feeds: [lastSourceId] when it is an ASMR source, else asmr.one. */
    fun active(lastSourceId: String): SourceId =
        SourceId.fromId(lastSourceId)?.takeIf { it.section == Section.ASMR } ?: SourceId.ASMRONE
}
