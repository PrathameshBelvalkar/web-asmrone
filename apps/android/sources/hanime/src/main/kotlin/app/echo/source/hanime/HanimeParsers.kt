package app.echo.source.hanime

import app.echo.core.html.rawText
import app.echo.core.model.EchoJson
import app.echo.core.model.hanime.HanimeDetails
import app.echo.core.model.hanime.HanimeStoryboard
import app.echo.core.model.hanime.HanimeTagArt
import app.echo.core.text.JsText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.util.Locale

/** hanime.tv's pages (`extension/hanime/parsers.ts`): a title's page and the Browse page. */
public object HanimeParsers {
    private fun image(url: String?): String? = url?.takeIf { it.startsWith(HanimeConstants.IMAGE_PREFIX) }

    /** A section's content, found by its `h2` heading. */
    private fun section(doc: Document, heading: String): Element? {
        val h2 = doc.select("h2").firstOrNull { JsText.trim(it.rawText()) == heading } ?: return null
        val parent: Element? = h2.closest("section")
        return parent
    }

    private val DURATION = Regex("\"duration\"\\s*:\\s*\"PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?\"")
    private val BADGE = Regex(
        "^(?:(?:U|F)?HD|SD|4K)${JsText.WORD_END}|^\\d{3,4}p$|^\\d+ min$|^(?:Sub|Dub) [A-Z]{2}$",
        RegexOption.IGNORE_CASE,
    )

    /**
     * A title's page (`/videos/hentai/{slug}`): the storyboard the Preview frames come from (in the player's props),
     * the length (JSON-LD), the badges (`FHD 1080p`, `23 min`, `Sub EN`), the other names and the synopsis. Any part
     * the page lacks is left empty.
     */
    public fun parseTitlePage(html: String): HanimeDetails {
        val doc = Jsoup.parse(html)
        var storyboard: HanimeStoryboard? = null
        for (el in doc.select("astro-island[props]")) {
            if (storyboard != null) break
            val props = try {
                EchoJson.parseToJsonElement(el.attr("props")) as? JsonObject
            } catch (e: Exception) {
                null // Props that aren't JSON belong to some other component.
            } ?: continue
            val url = image((second(props["storyboard_url"]) as? JsonPrimitive)?.takeIf { it.isString }?.content)
            val columns = number(second(props["storyboard_columns"]))
            val rows = number(second(props["storyboard_rows"]))
            val tiles = number(second(props["storyboard_tile_count"]))
            if (url != null && columns > 0 && rows > 0 && tiles > 0 && tiles <= columns * rows) {
                storyboard = HanimeStoryboard(url, columns.toInt(), rows.toInt(), tiles.toInt())
            }
        }

        var durationSec: Int? = null
        for (el in doc.select("script[type=application/ld+json]")) {
            val match = DURATION.find(el.rawText())
            if (match != null && durationSec == null) {
                fun part(i: Int) = match.groupValues[i].ifEmpty { "0" }.toInt()
                durationSec = part(1) * 3600 + part(2) * 60 + part(3)
            }
        }

        val badges = doc.select("span.badge")
            .map { JsText.collapse(it.rawText()) }
            .filter { BADGE.containsMatchIn(it) }
            .distinct()

        val altNames = section(doc, "Alternate Names")?.select("h3")
            ?.map { JsText.collapse(it.rawText()) }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        val synopsis = section(doc, "Synopsis")?.select("p")
            ?.map { JsText.collapse(it.rawText()) }
            ?.filter { it.isNotEmpty() && it != "Show More" }
            .orEmpty()

        return HanimeDetails(durationSec, badges, altNames, synopsis, storyboard)
    }

    /** `props.x?.[1]`: astro sends each prop as `[type, value]`. */
    private fun second(e: JsonElement?): JsonElement? = (e as? JsonArray)?.getOrNull(1)

    /** `Number(value)`: NaN unless it's a number or a numeric string. */
    private fun number(e: JsonElement?): Double {
        val p = e as? JsonPrimitive ?: return Double.NaN
        return if (p.isString) JsText.trim(p.content).let { if (it.isEmpty()) 0.0 else it.toDoubleOrNull() ?: Double.NaN } else p.doubleOrNull ?: Double.NaN
    }

    private val CSS_URL = Regex("url\\(['\"]?([^'\")]+)['\"]?\\)")

    /** The Browse page's tag cards: a one-line description and a tall picture, by tag name (lower case). */
    public fun parseBrowseTags(html: String): Map<String, HanimeTagArt> {
        val doc = Jsoup.parse(html)
        val out = LinkedHashMap<String, HanimeTagArt>()
        for (card in doc.select("a[href^=/browse/tags/]")) {
            val title = JsText.trim(card.select(".tile-title").rawText()).lowercase(Locale.ROOT)
            if (title.isEmpty() || title in out) continue
            val icon: Element? = card.selectFirst(".tile-icon")
            val style = icon?.attr("style").orEmpty()
            val art = CSS_URL.find(style)?.groupValues?.get(1)
            out[title] = HanimeTagArt(JsText.collapse(card.select(".tile-description").rawText()), image(art))
        }
        return out
    }
}
