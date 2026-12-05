package app.echo.source.jasmr

import app.echo.core.html.attrOrNull
import app.echo.core.html.jsNumber
import app.echo.core.html.rawText
import app.echo.core.text.Collation
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.TextNode

// japaneseasmr.com pages (`extension/jasmr/parsers/*`). Field names match the TypeScript results (goldens).

@Serializable
public data class Category(
    val name: String,
    /** Path segment of the category link, still percent-encoded (it is used in the next request). */
    val slug: String,
)

@Serializable
public data class ListingCard(
    val workId: String,
    val title: String,
    /** Circle name from the `[circle]` label. */
    val circle: String?,
    val rjCode: String?,
    val cv: List<String>,
    val cover: String?,
    val categories: List<Category>,
    val date: String?,
)

@Serializable
public data class Listing(
    val cards: List<ListingCard>,
    /** Next page number, or null on the last page. */
    val nextPage: Int?,
)

@Serializable
public data class Chapter(
    val index: Int,
    val title: String,
    /** Chapter start in seconds, from the player's data-value. */
    val start: Double,
)

@Serializable
public data class Post(
    val workId: String,
    val title: String,
    val circle: String?,
    val rjCode: String?,
    val cv: List<String>,
    val cover: String?,
    val categories: List<Category>,
    val date: String?,
    val description: String?,
    /** HLS playlist of the whole work (one file; chapters are offsets into it). */
    val streamUrl: String?,
    val chapters: List<Chapter>,
)

/** One entry on the site's index pages (`/cv/`, `/circles/`, `/tags/`). */
@Serializable
public data class TermEntry(
    /** Path of the entry's listing page, still percent-encoded, e.g. `/tag/yuka-hinata/`. */
    val path: String,
    val name: String,
    /** Number of works the site lists for it. */
    val count: Int,
)

/** A work in the homepage's "Featured Posts" box. The site shows only its cover there. */
@Serializable
public data class FeaturedWork(val workId: String, val cover: String?, val rjCode: String?)

public data class Label(val circle: String?, val rjCode: String?)

public object JasmrParsers {
    /** Work id from a post URL such as `https://japaneseasmr.com/151994/`. */
    public fun workIdFromUrl(url: String): String? = WORK_PATH.find(url)?.groupValues?.get(1)

    /** `[261028][Circle] Title [RJ01746828]` → circle and RJ code. */
    public fun parseLabel(label: String): Label {
        val t = label.trim()
        return Label(LABEL_CIRCLE.find(t)?.groupValues?.get(1), LABEL_RJ.find(t)?.groupValues?.get(1))
    }

    /** Last path segment of a link, left percent-encoded so it can be used in the next request. */
    public fun slugFromHref(href: String): String =
        href.toHttpUrlOrNull()?.encodedPath?.split("/")?.lastOrNull { it.isNotEmpty() }.orEmpty()

    /** The post cards on one listing page (home, category, tag or search pages). */
    public fun parseListing(html: String, currentPage: Int): Listing {
        val doc = Jsoup.parse(html)
        val cards = mutableListOf<ListingCard>()
        for (card in doc.select("li.site-archive-post")) {
            val link = card.selectFirst("h2.entry-title a")
            val workId = workIdFromUrl(link?.attr("href").orEmpty()) ?: continue
            val (circle, rjCode) = parseLabel(card.selectFirst("p strong")?.rawText().orEmpty())
            val cover = card.selectFirst("img")?.attr("data-src").orEmpty().takeIf { it.startsWith("https://") }
            val categories = card.select(".post-meta-span-category a")
                .map { Category(it.rawText().trim(), slugFromHref(it.attr("href"))) }
                .filter { it.slug.isNotEmpty() }
            cards += ListingCard(
                workId = workId,
                title = link?.rawText()?.trim().orEmpty(),
                circle = circle,
                rjCode = rjCode,
                cv = castOf(card.select("p").map { it.rawText().trim() }),
                cover = cover,
                categories = categories,
                date = card.selectFirst("time")?.attrOrNull("datetime"),
            )
        }
        // Pages are numbered without gaps, so a link to any later page means the next one exists.
        val hasLaterPage = doc.select("a[href]").any { a ->
            PAGE_PATH.find(a.attr("href"))?.groupValues?.get(1)?.toIntOrNull()?.let { it > currentPage } == true
        }
        return Listing(cards, if (hasLaterPage && cards.isNotEmpty()) currentPage + 1 else null)
    }

    /** One work page. Missing parts come back as null or empty lists. */
    public fun parsePost(html: String, workId: String): Post {
        val doc = Jsoup.parse(html)
        val title = doc.selectFirst("title")?.rawText()?.trim().orEmpty().replace(SITE_SUFFIX, "").trim()
        val labelText = doc.select(".entry-content p strong, .entry-title + p strong, p strong")
            .map { it.rawText() }.firstOrNull { LABEL_START.containsMatchIn(it) }
        val label = parseLabel(labelText.orEmpty())
        val rjCode = label.rjCode ?: RJ_CODE.find(doc.body().rawText())?.groupValues?.get(1)

        val categories = doc.select(".post-meta-span-category a, a[rel~=category]")
            .map { Category(it.rawText().trim(), slugFromHref(it.attr("href"))) }
            .filter { it.name.isNotEmpty() && it.slug.isNotEmpty() }

        val covers = doc.select("img[data-src]").map { it.attr("data-src") }.filter { it.startsWith("https://") }
        val cover = covers.firstOrNull { "_img_main" in it } ?: covers.firstOrNull()

        // Keep the description's line breaks (<br>, paragraphs): it reads better and translates line by line.
        val node: org.jsoup.nodes.Element? = doc.selectFirst("[itemprop=description]")
        val description = node?.let { d ->
            d.select("br").forEach { it.replaceWith(TextNode("\n")) }
            d.select("p, div, li, h1, h2, h3, h4, h5, h6, tr").forEach { it.appendChild(TextNode("\n")) }
            d.rawText().split("\n").map { it.replace(SPACES, " ").trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        }?.takeIf { it.isNotEmpty() }?.take(MAX_DESCRIPTION)

        val chapters = LinkedHashMap<Int, Chapter>()
        for (a in doc.select("a[data-track-title]")) {
            val index = jsNumber(a.attrOrNull("data-index"))
            val start = jsNumber(a.attrOrNull("data-value"))
            if (index.isNaN() || index != Math.floor(index) || index.isInfinite() || !start.isFinite()) continue
            val i = index.toInt()
            if (i in chapters) continue
            chapters[i] = Chapter(i, a.attr("data-track-title").trim(), start)
        }

        return Post(
            workId = workId,
            title = title,
            circle = label.circle,
            rjCode = rjCode,
            cv = castOf(doc.select("p").map { it.rawText().trim() }),
            cover = cover,
            categories = categories,
            date = doc.selectFirst("time[datetime]")?.attr("datetime"),
            description = description,
            streamUrl = HLS_URL.find(html)?.value,
            chapters = chapters.values.sortedBy { it.index },
        )
    }

    /**
     * Entries of an index page, most works first. Each entry is a link whose `title` is the work count, e.g.
     * `<a href="…/tag/wife/" title="(23)"><span class="tag-groups-label">wife</span></a>`. An entry listed more than
     * once is kept once, with its highest count.
     */
    public fun parseTermIndex(html: String): List<TermEntry> {
        val doc = Jsoup.parse(html)
        val byPath = LinkedHashMap<String, TermEntry>()
        val siteHost = JasmrIds.SITE.toHttpUrl().host
        for (link in doc.select("span.tag-groups-tag > a")) {
            val count = COUNT.matchEntire(link.attr("title").trim())?.groupValues?.get(1)
            val name = link.select(".tag-groups-label").rawText().trim().ifEmpty { link.rawText().trim() }
            val url = JasmrIds.SITE.toHttpUrl().resolve(link.attr("href")) ?: continue
            if (count == null || name.isEmpty() || url.host != siteHost) continue
            val entry = TermEntry(url.encodedPath, name, count.toInt())
            val known = byPath[entry.path]
            if (known == null || known.count < entry.count) byPath[entry.path] = entry
        }
        return byPath.values.sortedWith(compareByDescending<TermEntry> { it.count }.thenComparator { a, b -> Collation.compare(a.name, b.name) })
    }

    /** The works in the homepage's "Featured Posts" box, in order. */
    public fun parseFeatured(html: String): List<FeaturedWork> {
        val doc = Jsoup.parse(html)
        val box = doc.select(".widget").firstOrNull { FEATURED.containsMatchIn(it.select(".widget-title").rawText()) }
            ?: return emptyList()
        val works = mutableListOf<FeaturedWork>()
        for (link in box.select("a[href]")) {
            val workId = workIdFromUrl(link.attr("href")) ?: continue
            if (works.any { it.workId == workId }) continue
            val img = link.selectFirst("img")
            // Images load lazily: the real address is in data-src.
            val cover = img?.attrOrNull("data-src") ?: img?.attrOrNull("src")
            val usable = cover?.takeIf { HTTP.containsMatchIn(it) }
            works += FeaturedWork(workId, usable, usable?.let { RJ.find(it)?.groupValues?.get(1) })
        }
        return works
    }

    /** `CV: a, b` lines → the names. */
    private fun castOf(paragraphs: List<String>): List<String> =
        paragraphs.filter { it.startsWith("CV:") }.flatMap { it.substring(3).split(",") }.map { it.trim() }.filter { it.isNotEmpty() }

    private const val MAX_DESCRIPTION = 4000
    private val WORK_PATH = Regex("/(\\d+)/?(?:[?#].*)?$")
    private val PAGE_PATH = Regex("/page/(\\d+)/?$")
    private val LABEL_CIRCLE = Regex("^\\[\\d+]\\[([^\\]]+)]")
    private val LABEL_RJ = Regex("\\[(RJ\\d+)]\\s*$")
    private val LABEL_START = Regex("^\\s*\\[\\d+]\\[")
    private val RJ_CODE = Regex("RJ Code:\\s*(RJ\\d+)")
    private val SITE_SUFFIX = Regex("\\s*[–-]\\s*Japanese ASMR\\s*$")
    private val HLS_URL = Regex("https://[^\"'\\s<>]+?\\.m3u8")
    private val SPACES = Regex("\\s+")
    private val COUNT = Regex("^\\((\\d+)\\)$")
    private val FEATURED = Regex("Featured Posts", RegexOption.IGNORE_CASE)
    private val HTTP = Regex("^https?:")
    private val RJ = Regex("(RJ\\d+)")
}
