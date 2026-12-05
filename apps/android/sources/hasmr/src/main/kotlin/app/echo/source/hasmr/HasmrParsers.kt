package app.echo.source.hasmr

import app.echo.core.text.Collation
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import org.jsoup.Jsoup

// hentaiasmr.moe pages (`extension/hasmr/parsers/*`). Field names match the TypeScript results, so they compare
// with the goldens.

/** A text link on a page: its last path segment (still percent-encoded) and what it says. */
@Serializable
public data class NamedLink(val slug: String, val name: String)

/** A tag with the tag cloud's font size: the site's own popularity weight (the cloud shows no counts). */
@Serializable
public data class WeightedTag(val slug: String, val name: String, val weight: Double)

@Serializable
public data class HasmrCard(
    /** Work slug, lowercase (`rj01742594`, `rj01433986-<title>` percent-encoded). The work's address is `/<slug>.html`. */
    val slug: String,
    val title: String,
    val cover: String?,
    val views: Long?,
    /** Length in seconds, from the card's clock. */
    val durationSec: Double?,
)

@Serializable
public data class HasmrListing(
    val cards: List<HasmrCard>,
    /** Full address of the next listing page on the site, or null on the last page. */
    val nextUrl: String?,
)

@Serializable
public data class HasmrTrack(
    /** Place in the player's list, starting at 1. */
    val number: Int,
    /** The audio file's address on one of the allowed servers. */
    val url: String,
    /** The player's name for it, or null when it's only "Track 3". */
    val title: String? = null,
)

@Serializable
public data class HasmrWork(
    /** The site's numeric post id (the folder of the work's MP3s). */
    val postId: String?,
    /** The Japanese title, without the RJ code and the site name. */
    val title: String?,
    val cover: String?,
    val circle: String?,
    val voices: List<String>,
    val categories: List<NamedLink>,
    val tags: List<NamedLink>,
    val actors: List<NamedLink>,
    val durationSec: Double?,
    val tracks: List<HasmrTrack>,
    /** Address of the work's subtitles (WebVTT, English); null when it has none. */
    val captions: String? = null,
)

public object HasmrParsers {
    private val ALLOWED_IMAGE_HOSTS = setOf("hentaiasmr.moe", "blogger.googleusercontent.com")

    /** Cover addresses from the site or its image host only. Anything else is dropped. */
    public fun imageUrl(value: String?, base: String): String? {
        if (value.isNullOrEmpty()) return null
        val url = HasmrIds.resolve(base, value) ?: return null
        return if (url.scheme == "https" && url.host in ALLOWED_IMAGE_HOSTS) url.toString() else null
    }

    /** The last path segment of a site link, or null when it isn't a link on the site. */
    public fun slugOf(href: String?, base: String, section: String): String? {
        if (href.isNullOrEmpty()) return null
        val url = HasmrIds.resolve(base, href) ?: return null
        if (url.host != "hentaiasmr.moe" || !url.encodedPath.startsWith("/$section/")) return null
        val slug = url.encodedPath.split("/").filter { it.isNotEmpty() }.lastOrNull()
        return slug?.takeIf { it != section }
    }

    /** "864", "1K", "2.5K" → a number, or null. */
    public fun parseCount(text: String?): Long? {
        if (text.isNullOrEmpty()) return null
        val match = COUNT.matchEntire(text.trim()) ?: return null
        val value = match.groupValues[1].toDoubleOrNull() ?: return null
        val scale = when (match.groupValues[2].uppercase()) {
            "K" -> 1000
            "M" -> 1_000_000
            else -> 1
        }
        return Math.floor(value * scale + 0.5).toLong()
    }

    /** "01:27:01" or "12:05" → seconds, or null. */
    public fun parseClock(text: String?): Double? {
        if (text.isNullOrEmpty()) return null
        val parts = text.trim().split(":").map { p -> p.trim().let { if (it.isEmpty()) 0.0 else it.toDoubleOrNull() } }
        if (parts.size < 2 || parts.size > 3 || parts.any { it == null || !it.isFinite() || it < 0 }) return null
        return parts.fold(0.0) { total, part -> total * 60 + part!! }
    }

    /** An ISO 8601 duration like `PT01H27M01S` or `P0DT0H16M53S` → seconds, or null. */
    public fun parseIsoDuration(text: String?): Double? {
        val m = ISO_DURATION.matchEntire(text ?: "") ?: return null
        val (d, h, min, s) = m.destructured
        if (h.isEmpty() && min.isEmpty() && s.isEmpty()) return null
        return (d.toDoubleOrNull() ?: 0.0) * 86400 + (h.toDoubleOrNull() ?: 0.0) * 3600 +
            (min.toDoubleOrNull() ?: 0.0) * 60 + (s.toDoubleOrNull() ?: 0.0)
    }

    /**
     * The works on a listing page (`article.loop-video` cards) and the link to the next page. Only the cards are
     * read, so links in the page's chrome (menus, ads, the hidden trap page) are never followed.
     */
    public fun parseListing(html: String, pageUrl: String): HasmrListing {
        val doc = Jsoup.parse(html)
        val cards = mutableListOf<HasmrCard>()
        val seen = mutableSetOf<String>()
        for (card in doc.select("article.loop-video")) {
            val link = card.selectFirst("a[href]")
            val path = HasmrIds.resolve(HasmrIds.SITE, link?.attr("href").orEmpty())?.encodedPath ?: continue
            val match = WORK_HREF.find(path) ?: continue
            val slug = match.groupValues[1].lowercase()
            if (!seen.add(slug)) continue
            val img = card.selectFirst("img")
            val alt = img?.attr("alt").orEmpty()
            // Since 2026-11 link titles start with the code: "RJ01433986 – Title".
            val title = link?.attr("title").orEmpty().replace(RJ_REPEATED, "").trim().ifEmpty { alt.replace(ALT_PREFIX, "").trim() }
                .ifEmpty { (CODE.find(slug)?.value ?: slug).uppercase() }
            cards += HasmrCard(
                slug = slug,
                title = title,
                cover = imageUrl(img?.attrOrNull("data-src") ?: img?.attrOrNull("src"), HasmrIds.SITE),
                // The eye icon has no text, so the count is the whole text.
                views = parseCount(card.select(".views").text()),
                durationSec = parseClock(card.select(".duration").text()),
            )
        }
        val next = doc.selectFirst("link[rel=next]")?.attrOrNull("href")
        return HasmrListing(cards, next?.let { HasmrIds.resolve(pageUrl, it) }?.let { nextPage(it, pageUrl) })
    }

    /**
     * The page after [current]. For a search or an order (`?s=`, `?filter=`) the page's own rel="next" is wrong: it
     * drops the filter (the next page of Latest) or names another address for the search. Those pages' own buttons go
     * to `/page/N?…` instead.
     */
    private fun nextPage(next: HttpUrl, current: String): String {
        val here = HasmrIds.resolve(HasmrIds.SITE, current)
        val number = PAGE_NUMBER.find(next.encodedPath)?.groupValues?.get(1)
        val filtered = here != null && (here.queryParameter("s") != null || here.queryParameter("filter") != null)
        if (number == null || !filtered) return next.toString()
        return "${HasmrIds.SITE}/page/$number?${here?.encodedQuery}"
    }

    private val PAGE_NUMBER = Regex("/page/(\\d+)/?$")

    /**
     * The tags on `/tags`, most used first: pills with a count since 2026-11 (the popular ones are listed twice), a tag
     * cloud with font sizes before.
     */
    public fun parseTagCloud(html: String): List<WeightedTag> {
        val doc = Jsoup.parse(html)
        val bySlug = LinkedHashMap<String, WeightedTag>()
        for (link in doc.select("a.tag-cloud-link")) {
            val slug = slugOf(link.attr("href"), HasmrIds.SITE, "tag")
            val name = link.text().replace(SPACES, " ").trim()
            if (slug == null || name.isEmpty()) continue
            val size = FONT_SIZE.find(link.attr("style"))?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
            val known = bySlug[slug]
            if (known == null || known.weight < size) bySlug[slug] = WeightedTag(slug, name, size)
        }
        for (link in doc.select("a.nt-pill")) {
            val slug = slugOf(link.attr("href"), HasmrIds.SITE, "tag") ?: continue
            val name = link.selectFirst(".nt-name")?.text().orEmpty().replace(SPACES, " ").trim()
            if (name.isEmpty() || slug in bySlug) continue
            val count = link.selectFirst(".nt-count")?.text().orEmpty().filter { it in '0'..'9' }
            bySlug[slug] = WeightedTag(slug, name, count.toDoubleOrNull() ?: 0.0)
        }
        return bySlug.values.sortedWith(compareByDescending<WeightedTag> { it.weight }.thenComparator { a, b -> Collation.compare(a.name, b.name) })
    }

    /** The voice-actor list on `/voice-actors`, in the site's order. */
    public fun parseActorList(html: String): List<NamedLink> {
        val doc = Jsoup.parse(html)
        val seen = mutableSetOf<String>()
        val actors = mutableListOf<NamedLink>()
        for (link in doc.select("a[href]")) {
            val slug = slugOf(link.attr("href"), HasmrIds.SITE, "actor")
            val name = link.text().replace(SPACES, " ").trim()
            if (slug == null || name.isEmpty() || name == "?" || slug in seen) continue
            seen += slug
            actors += NamedLink(slug, name)
        }
        return actors
    }

    /**
     * One work page. Only the work's own metadata is read: the header text, its tag and category labels, and its
     * cast. Related works on the page are ignored, and so is every link to another host (the embedded ad videos).
     */
    public fun parseWork(html: String, pageUrl: String): HasmrWork {
        val doc = Jsoup.parse(html)
        val description = doc.selectFirst("meta[name=twitter:description]")?.attr("content").orEmpty()
        val circle = CIRCLE.find(description)?.groupValues?.get(1)?.trim()
        val voices = (VOICE.find(description)?.groupValues?.get(1) ?: "").split("/").map { it.trim() }.filter { it.isNotEmpty() }

        val tracks = mutableListOf<HasmrTrack>()
        for (match in PLAYER_FILE.findAll(html)) {
            val url = HasmrIds.audioUrl(match.groupValues[1].replace("\\/", "/")) ?: continue
            if (tracks.any { it.url == url }) continue
            val name = Jsoup.parse(match.groupValues[2]).body().wholeText().trim()
            tracks += HasmrTrack(tracks.size + 1, url, name.takeUnless { it.isEmpty() || NUMBERED.matches(it) })
        }
        val postId = tracks.firstOrNull()?.let { POST_FOLDER.find(it.url)?.groupValues?.get(1) }

        val categories = mutableListOf<NamedLink>()
        val tags = mutableListOf<NamedLink>()
        for (link in doc.select("div.tags a.label")) {
            val href = link.attr("href")
            val name = link.text().trim()
            val category = slugOf(href, HasmrIds.SITE, "category")
            val tag = slugOf(href, HasmrIds.SITE, "tag")
            if (category != null && name.isNotEmpty()) {
                categories += NamedLink(category, name)
            } else if (tag != null && name.isNotEmpty()) {
                tags += NamedLink(tag, name)
            }
        }

        val actors = doc.select("#video-actors a[href]").mapNotNull { link ->
            val slug = slugOf(link.attr("href"), HasmrIds.SITE, "actor")
            val name = link.text().trim()
            if (slug != null && name.isNotEmpty()) NamedLink(slug, name) else null
        }

        val rawTitle = doc.selectFirst("title")?.text().orEmpty()
        // Since 2026-11 the code is repeated: "[RJ01433986] RJ01433986 – Title".
        val title = rawTitle.replace(SITE_SUFFIX, "").replace(RJ_PREFIX, "").replace(RJ_REPEATED, "").trim()
        val ogImage = doc.selectFirst("meta[itemprop=thumbnailUrl]")?.attrOrNull("content")
            ?: doc.selectFirst("meta[property=og:image]")?.attrOrNull("content")
        val postFromAttr = doc.selectFirst("article[data-post-id]")?.attr("data-post-id")

        return HasmrWork(
            postId = postId ?: postFromAttr,
            title = title.ifEmpty { null },
            cover = imageUrl(ogImage, pageUrl),
            circle = circle,
            voices = voices,
            categories = categories,
            tags = tags,
            actors = actors,
            durationSec = parseIsoDuration(doc.selectFirst("meta[itemprop=duration]")?.attr("content")),
            tracks = tracks,
            captions = CAPTIONS.find(html)?.value,
        )
    }

    /** cheerio's `attr()`: null when the attribute is missing (jsoup gives ""). */
    private fun org.jsoup.nodes.Element.attrOrNull(name: String): String? = if (hasAttr(name)) attr(name) else null

    private val COUNT = Regex("^([\\d.]+)\\s*([KkMm]?)$")
    private val ISO_DURATION = Regex("^P(?:(\\d+)D)?T(?:(\\d+(?:\\.\\d+)?)H)?(?:(\\d+(?:\\.\\d+)?)M)?(?:(\\d+(?:\\.\\d+)?)S)?$")

    /**
     * A work's address: `/rj01742594.html`, or since 2026-11 `/rj01433986-<title>.html`. The whole name is the work's
     * id: `/rj305210.html` and `/rj305210-<title>.html` are different posts. `/video-…` items (anime videos) are left out.
     */
    private val WORK_HREF = Regex("/(rj\\d+(?:-[^/]*)?)\\.html$", RegexOption.IGNORE_CASE)
    private val CODE = Regex("^rj\\d+")
    private val ALT_PREFIX = Regex("^\\[RJ\\d+]\\s*-?\\s*", RegexOption.IGNORE_CASE)
    /** JavaScript's \\s: also the no-break and the Japanese full-width space. */
    private val SPACES = Regex("[\\s\\u00a0\\u3000\\ufeff]+")
    private val FONT_SIZE = Regex("font-size:\\s*([\\d.]+)px")
    private val CIRCLE = Regex("Circle\\s*:\\s*(.+?)\\s*Release\\s*:")
    private val VOICE = Regex("Voice\\s*:\\s*(.+?)\\s*Age Ratings\\s*:")
    /**
     * The page's player lists the work's audio: `jwplayer("player").setup({ file: "…" })`, or one `playlist.push({
     * file: "…", image: "…", title: "…" })` per track. (Subtitles and ads are `file:` entries too; audioUrl drops those.)
     */
    private val PLAYER_FILE = Regex("\\bfile:\\s*\"([^\"]+)\"(?:,\\s*image:\\s*\"[^\"]*\",\\s*title:\\s*\"([^\"]*)\")?")
    /** English subtitles, on the site's own servers (the page's "caption"). */
    private val CAPTIONS = Regex("https://[a-z0-9-]+\\.hentaiasmr\\.moe/subs/[a-z-]+/[A-Za-z0-9._-]+\\.vtt")
    private val NUMBERED = Regex("^Track \\d+$", RegexOption.IGNORE_CASE)
    private val POST_FOLDER = Regex("/mf/(\\d+)/")
    private val SITE_SUFFIX = Regex("\\s+-\\s+Hentai ASMR\\s*$", RegexOption.IGNORE_CASE)
    private val RJ_PREFIX = Regex("^\\[RJ\\d+]\\s*", RegexOption.IGNORE_CASE)
    private val RJ_REPEATED = Regex("^RJ\\d+\\s*[–-]\\s*", RegexOption.IGNORE_CASE)
}
