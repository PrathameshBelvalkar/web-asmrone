package app.echo.source.hanime

import app.echo.core.html.rawText
import app.echo.core.model.hanime.HanimeCensorship
import app.echo.core.model.hanime.HanimeRecord
import app.echo.core.model.hanime.HanimeRef
import app.echo.core.text.JsText
import org.jsoup.Jsoup
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The catalog's titles as the app keeps them (`extension/hanime/mappers.ts`). */
public object HanimeMappers {
    /** JavaScript's `Date.toISOString()`: always with milliseconds and `Z`. */
    private val ISO: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).withZone(ZoneOffset.UTC)

    public fun isoOfMillis(ms: Long): String = ISO.format(Instant.ofEpochMilli(ms))

    private fun iso(unix: Long): String = isoOfMillis(unix * 1000)

    /** Only the site's own image host is passed on; anything else becomes an empty string. */
    private fun image(url: String): String = if (url.startsWith(HanimeConstants.IMAGE_PREFIX)) url else ""

    /** True when a content rule keeps the title out of the app ([HanimeConstants.BLOCKED_SERIES], blocked tags). */
    public fun isBlockedTitle(raw: RawTitle): Boolean =
        HanimeConstants.BLOCKED_SERIES.containsMatchIn(raw.name) ||
            HanimeConstants.BLOCKED_SERIES.containsMatchIn(raw.searchTitles) ||
            raw.tags.any(HanimeConstants::isBlockedTag)

    public fun toRecord(raw: RawTitle): HanimeRecord {
        val name = JsText.trim(raw.name)
        val studio = JsText.trim(raw.brand).ifEmpty { "Unknown" }
        return HanimeRecord(
            id = raw.id,
            slug = raw.slug.lowercase(Locale.ROOT),
            name = name,
            altTitles = altTitles(raw.searchTitles, name),
            searchText = raw.searchTitles,
            description = paragraphs(raw.description),
            poster = image(raw.posterUrl),
            cover = image(raw.coverUrl),
            studio = HanimeRef(HanimeConstants.slugify(studio).ifEmpty { "studio-${raw.brandId}" }, studio),
            tags = raw.tags.map { JsText.trim(it).lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct(),
            releasedAt = iso(raw.releasedAtUnix),
            uploadedAt = iso(raw.createdAtUnix),
            views = raw.views,
            likes = raw.likes,
            dislikes = raw.dislikes,
            downloads = raw.downloads,
        )
    }

    private val BR = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
    private val BLANK_LINES = Regex("\\n{2,}")

    /** The description's HTML as plain text paragraphs. */
    public fun paragraphs(html: String): List<String> {
        if (JsText.trim(html).isEmpty()) return emptyList()
        // HTML parsers turn CR LF and lone CR into LF before anything else (cheerio does; Jsoup doesn't).
        val text = html.replace("\r\n", "\n").replace('\r', '\n').replace(BR, "\n")
        val doc = Jsoup.parse("<div id=\"d\">$text</div>")
        val root = doc.getElementById("d") ?: return emptyList()
        val ps = root.select("p")
        val blocks = if (ps.isNotEmpty()) ps.map { it.rawText() } else listOf(root.rawText())
        return blocks
            .flatMap { it.split(BLANK_LINES) }
            .map(JsText::collapse)
            .filter { it.isNotEmpty() }
    }

    private enum class Script { LATIN, KANA, HAN, HANGUL, CYRILLIC, OTHER }

    private val HANGUL = Regex("[\\uac00-\\ud7af]")
    private val KANA = Regex("[\\u3040-\\u30fa\\u30fc-\\u30ff]")
    private val HAN_CHARS = Regex("[\\u4e00-\\u9fff]")
    private val CYRILLIC = Regex("[\\u0400-\\u04ff]")
    private val LATIN = Regex("[a-z]", RegexOption.IGNORE_CASE)

    private fun scriptOf(token: String): Script? = when {
        // Hangul first: Korean titles borrow the katakana middle dot (・).
        HANGUL.containsMatchIn(token) -> Script.HANGUL
        KANA.containsMatchIn(token) -> Script.KANA
        HAN_CHARS.containsMatchIn(token) -> Script.HAN
        CYRILLIC.containsMatchIn(token) -> Script.CYRILLIC
        LATIN.containsMatchIn(token) -> Script.LATIN
        else -> null
    }

    private class Run(var script: Script, val words: MutableList<String>)

    private fun isJapanese(s: Script) = s == Script.KANA || s == Script.HAN

    /**
     * `search_titles` is every title the site has, in several languages, joined by spaces. The runs in other scripts
     * are pulled out as alternative titles (`ヤバい! -復讐・闇サイト-`, `위험해! -복수・암흑 Site-`). Latin runs mix Romaji and
     * English with no separator, so they stay in search only. One Latin word or number between two words of the same
     * script belongs to that run.
     */
    public fun altTitles(searchTitles: String, name: String): List<String> {
        val tokens = JsText.splitSpaces(searchTitles).filter { it.isNotEmpty() }
        val runs = mutableListOf<Run>()
        var pending = mutableListOf<String>()
        for (token in tokens) {
            val script = scriptOf(token) ?: Script.OTHER
            val last = runs.lastOrNull()
            if (script == Script.LATIN || script == Script.OTHER) {
                when {
                    last != null && last.script != Script.LATIN -> pending.add(token)
                    last?.script == Script.LATIN -> last.words.add(token)
                    else -> runs.add(Run(Script.LATIN, mutableListOf(token)))
                }
                continue
            }
            // Japanese titles mix kana and kanji: treat both as one script. Only one Latin word or number may sit
            // inside a run; more means an English title came between.
            val joins = pending.size <= 1
            if (last != null && joins && (last.script == script || (isJapanese(last.script) && isJapanese(script)))) {
                last.words.addAll(pending)
                last.words.add(token)
                if (script == Script.KANA) last.script = Script.KANA
            } else {
                if (last != null && pending.isNotEmpty() && last.script != Script.LATIN) runs.add(Run(Script.LATIN, pending))
                runs.add(Run(script, mutableListOf(token)))
            }
            pending = mutableListOf()
        }
        val seen = mutableSetOf(name.lowercase(Locale.ROOT))
        val out = mutableListOf<String>()
        for (run in runs) {
            if (run.script == Script.LATIN) continue
            val text = run.words.joinToString(" ")
            if (!seen.add(text.lowercase(Locale.ROOT))) continue
            out.add(text)
        }
        return out
    }

    /** `censored` / `uncensored` from the tags; null when the site says neither. */
    public fun censorshipOf(tags: List<String>): HanimeCensorship? = when {
        "uncensored" in tags -> HanimeCensorship.UNCENSORED
        "censored" in tags -> HanimeCensorship.CENSORED
        else -> null
    }

    public data class SeriesOf(val key: String, val name: String, val episode: Int?)

    private val EPISODE = Regex(
        "^(.*?)[${JsText.SPACE_CLASS}:–-]*(?:(?:episode|ep\\.?|vol\\.?|part)${JsText.SPACE}*)?(\\d{1,3})$",
        RegexOption.IGNORE_CASE,
    )

    /**
     * The series a title belongs to, from its name: `Ane Koi 2` → `ane koi`, episode 2. The site has no series field.
     * A name without a trailing number is a series of one.
     */
    public fun seriesOf(name: String): SeriesOf {
        val trimmed = JsText.trim(name)
        val match = EPISODE.find(trimmed)
        val base = match?.groupValues?.get(1)?.let(JsText::trim)
        if (match != null && !base.isNullOrEmpty()) {
            return SeriesOf(base.lowercase(Locale.ROOT), base, match.groupValues[2].toInt())
        }
        return SeriesOf(trimmed.lowercase(Locale.ROOT), trimmed, null)
    }
}
