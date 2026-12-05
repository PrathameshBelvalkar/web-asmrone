package app.echo.data.remote

import app.echo.core.Section
import app.echo.core.SourceId
import app.echo.core.text.encodeURIComponent
import app.echo.data.model.Sources
import app.echo.data.model.Work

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

    /** The ASMR source for feeds: [lastSourceId] when it is an ASMR source that is offered, else asmr.one. */
    fun active(lastSourceId: String): SourceId =
        SourceId.fromId(lastSourceId)?.takeIf { it.section == Section.ASMR && Sources.hidden.none { h -> h.id == it.id } } ?: SourceId.ASMRONE

    /** A work's page on its site (Share, Open on …). */
    fun workUrl(work: Work): String = when (ownerOf(work.id)) {
        SourceId.HASMR -> "https://hentaiasmr.moe/${work.id.removePrefix("hasmr:")}.html"
        SourceId.JNET -> "https://www.jasmr.net/search?q=${encodeURIComponent(work.id.removePrefix("jnet:"))}"
        SourceId.JASMR -> "https://japaneseasmr.com/${work.id.removePrefix("jasmr:")}/"
        else -> "https://asmr.one/work/${work.code ?: work.id}"
    }

    /** An artist's page on its site; null when the site has none. */
    fun artistUrl(id: String, name: String): String? = when (ownerOf(id)) {
        SourceId.HASMR -> when {
            id.startsWith("hasmr:actor:") -> "https://hentaiasmr.moe/actor/${id.removePrefix("hasmr:actor:")}"
            else -> "https://hentaiasmr.moe/category/${id.removePrefix("hasmr:cat:")}"
        }
        SourceId.JNET -> "https://www.jasmr.net/search?q=${encodeURIComponent(name)}"
        SourceId.JASMR -> null
        else -> "https://asmr.one/works?keyword=${encodeURIComponent(name)}"
    }

    /** The site's name for "Open on …". */
    fun siteOf(id: String): String = when (ownerOf(id)) {
        SourceId.HASMR -> "hentaiasmr.moe"
        SourceId.JNET -> "jasmr.net"
        SourceId.JASMR -> "japaneseasmr.com"
        else -> "asmr.one"
    }
}
