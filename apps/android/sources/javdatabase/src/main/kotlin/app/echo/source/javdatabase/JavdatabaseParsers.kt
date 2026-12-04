package app.echo.source.javdatabase

import app.echo.core.html.rawText
import app.echo.core.model.jav.JavGenreGroup
import app.echo.core.model.jav.JavIdol
import app.echo.core.model.jav.JavIdolCard
import app.echo.core.model.jav.JavKind
import app.echo.core.model.jav.JavList
import app.echo.core.model.jav.JavMovie
import app.echo.core.model.jav.JavMovieCard
import app.echo.core.model.jav.JavMovieList
import app.echo.core.model.jav.JavNewsItem
import app.echo.core.model.jav.JavNewsPost
import app.echo.core.model.jav.JavRankedEntry
import app.echo.core.model.jav.JavRef
import app.echo.core.model.jav.JavSample
import app.echo.core.text.JsText
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node

/**
 * javdatabase.com pages (`extension/javdatabase/parsers/{common,cards,details,news}.ts`). Written to give exactly what
 * the cheerio parsers give, checked by the shared goldens. Where cheerio and jsoup differ: `find` never includes the
 * element itself ([find]), and `.text()` keeps every text as written ([rawText]) before [clean] collapses it.
 */
public object JavdatabaseParsers {
    private const val SITE = JavdatabaseConstants.SITE
    private val SITE_URL = SITE.toHttpUrl()

    // common -------------------------------------------------------------------------------------------------------

    /** Collapses runs of whitespace and trims. */
    public fun clean(text: String?): String = JsText.collapse(text.orEmpty())

    /**
     * An image address as https, or null. Covers of uncensored movies are on each studio's own host
     * (`en.caribbeancom.com`, …), so any https host is accepted.
     */
    public fun httpsUrl(value: String?): String? {
        if (value.isNullOrEmpty()) return null
        val url = SITE_URL.resolve(JsText.trim(value)) ?: return null
        return if (url.scheme == "https") url.toString() else null
    }

    /** The path segments of a link on the site, or null for any other link. */
    private fun siteSegments(href: String?): List<String>? {
        if (href.isNullOrEmpty()) return null
        val url = SITE_URL.resolve(href) ?: return null
        if (url.scheme != SITE_URL.scheme || url.host != SITE_URL.host || url.port != SITE_URL.port) return null
        return url.encodedPath.split('/').filter { it.isNotEmpty() }
    }

    /** `/movies/savr-1268/` → censored `savr-1268`; null for list pages and other links. */
    public fun movieLinkOf(href: String?): Pair<JavKind, String>? {
        val parts = siteSegments(href) ?: return null
        if (parts.size != 2 || parts[1] == "page") return null
        return when (parts[0]) {
            "movies" -> JavKind.CENSORED to parts[1]
            "uncensored" -> JavKind.UNCENSORED to parts[1]
            else -> null
        }
    }

    /** `/idols/aoi-aosaka/` → `aoi-aosaka`; null for the idol list and other links. */
    public fun idolSlugOf(href: String?): String? {
        val parts = siteSegments(href) ?: return null
        if (parts.size != 2 || parts[0] != "idols" || parts[1] == "page") return null
        return parts[1]
    }

    /** `/genres/creampie/` with section `genres` → `creampie`. Any section when [section] is null. */
    public fun refSlugOf(href: String?, section: String?): String? {
        val parts = siteSegments(href) ?: return null
        if (parts.size != 2) return null
        if (section != null && parts[0] != section) return null
        return parts[1]
    }

    /** The named links in [scope] (at its top level or inside it) that point to `/{section}/{slug}/`. */
    private fun refsIn(scope: List<Node>, section: String?): List<JavRef> {
        val refs = mutableListOf<JavRef>()
        val seen = HashSet<String>()
        for (a in linksIn(scope, "a[href]")) {
            val slug = refSlugOf(a.attr("href"), section) ?: continue
            if (!seen.add(slug)) continue
            refs += JavRef(slug, clean(a.rawText()).ifEmpty { slug })
        }
        return refs
    }

    /** cheerio's `scope.filter(css).add(scope.find(css))`: the matches among and inside the nodes, in page order. */
    private fun linksIn(scope: List<Node>, css: String): List<Element> =
        scope.filterIsInstance<Element>().flatMap { it.select(css) }.distinctBy { System.identityHashCode(it) }

    private val DATE = Regex("${JsText.WORD_START}([0-9]{4}-[0-9]{2}-[0-9]{2})${JsText.WORD_END}")
    private val DIGITS = Regex("[0-9]+")

    /** The first `YYYY-MM-DD` in a text, or null. */
    public fun dateIn(text: String): String? = DATE.find(text)?.groupValues?.get(1)

    /** The first whole number in a text, or null. */
    public fun numberIn(text: String): Int? = DIGITS.find(text)?.value?.toBigInteger()?.toInt()

    /** The page's main column. The sidebar and footer never hold catalogue cards. */
    private fun mainOf(doc: Document): Element = doc.selectFirst("main") ?: doc

    private val PAGE_LINK = Regex("/page/([0-9]+)/|[?&](?:paged|ipage|_paged)=([0-9]+)")

    /** The highest page number in the page's pagination links (`/page/N/`, `?paged=N`, `?ipage=N`), or null. */
    private fun lastPageOf(doc: Document): Int? = doc.select(".pagination a[href]")
        .mapNotNull { a -> PAGE_LINK.find(a.attr("href"))?.let { (it.groupValues[1].ifEmpty { it.groupValues[2] }).toIntOrNull() } }
        .maxOrNull()

    private fun hasNextPage(doc: Document, page: Int): Boolean = (lastPageOf(doc) ?: return false) > page

    /** cheerio's `find`: matches inside the element, never the element itself. */
    private fun Element.find(css: String): List<Element> = select(css).filter { it !== this }

    private fun Element.attrOrNull(name: String): String? = if (hasAttr(name)) attr(name) else null

    private fun List<Node>.rawText(): String = joinToString("") { it.rawText() }

    private val LABEL_END = Regex(":$")
    private val DASH_EDGES = Regex("^[-${JsText.SPACE_CLASS}]+|[-${JsText.SPACE_CLASS}]+$")

    /**
     * The `<b>Label:</b> value` pairs inside [scope], keyed by the label without its colon. The value is either the
     * rest of the `<b>`'s paragraph (movie pages), the next table cell (uncensored movie pages), or the text up to the
     * next label or line break (idol profiles).
     */
    private fun labelledValues(scope: Element?): Map<String, List<Node>> {
        val values = LinkedHashMap<String, List<Node>>()
        scope ?: return values
        for (b in scope.find("b")) {
            val label = JsText.trim(clean(b.rawText()).replace(LABEL_END, ""))
            if (label.isEmpty() || label in values) continue
            val parent: Element? = b.parent()
            if (parent != null && parent.tagName() == "td") {
                val next: Element? = parent.nextElementSibling()
                values[label] = listOfNotNull(next?.takeIf { it.tagName() == "td" })
                continue
            }
            val nodes = mutableListOf<Node>()
            var node = b.nextSibling()
            while (node != null) {
                if (node is Element && node.tagName() in setOf("b", "br", "p")) break
                nodes += node
                node = node.nextSibling()
            }
            values[label] = nodes
        }
        return values
    }

    /** The value of a label as text, with the `-` separators and `?` (unknown) removed; null when empty. */
    private fun labelText(values: Map<String, List<Node>>, label: String): String? {
        val value = values[label] ?: return null
        val text = clean(value.rawText()).replace(DASH_EDGES, "")
        return if (text.isEmpty() || text == "?") null else text
    }

    /** The text of each link in a label's value. */
    private fun labelLinks(values: Map<String, List<Node>>, label: String): List<String> {
        val value = values[label] ?: return emptyList()
        return linksIn(value, "a").map { clean(it.rawText()) }.filter { it.isNotEmpty() }
    }

    // cards --------------------------------------------------------------------------------------------------------

    /**
     * The movie cards inside [scope]. Sponsored cards have the same shape but link off-site, so a card counts only
     * when its links lead to a movie page on the site.
     */
    private fun movieCardsIn(scope: Element?): List<JavMovieCard> {
        scope ?: return emptyList()
        val items = mutableListOf<JavMovieCard>()
        val seen = HashSet<String>()
        for (card in scope.find(".card")) {
            val thumb = card.find(".movie-cover-thumb").firstOrNull() ?: continue
            val head = card.find("p.display-6 a[href]").firstOrNull()
            val (kind, slug) = movieLinkOf(head?.attr("href")) ?: continue
            if (!seen.add("${kind.id}:$slug")) continue
            val footer = card.find(".mt-auto").firstOrNull()
            val headText = clean(head?.rawText())
            val footerTitle = clean(footer?.find("a.cut-text")?.firstOrNull()?.rawText())
            // Censored cards show the DVD ID on top and the title below; uncensored ones have no DVD ID and show the
            // title on top.
            val dvdId = if (kind == JavKind.CENSORED && headText.isNotEmpty()) headText else null
            items += JavMovieCard(
                slug = slug,
                kind = kind,
                dvdId = dvdId,
                title = footerTitle.ifEmpty { headText.ifEmpty { slug } },
                releaseDate = dateIn(footer?.rawText().orEmpty()),
                upcoming = false,
                cover = httpsUrl(thumb.find("img").firstOrNull()?.attrOrNull("src")),
                studio = refsIn(listOf(card), "studios").firstOrNull(),
            )
        }
        return items
    }

    /** The idol cards inside [scope]. */
    private fun idolCardsIn(scope: Element?): List<JavIdolCard> {
        scope ?: return emptyList()
        val items = mutableListOf<JavIdolCard>()
        val seen = HashSet<String>()
        for (card in scope.find(".card")) {
            val thumb = card.find(".idol-thumb").firstOrNull() ?: continue
            val head = card.find("p.display-6 a[href]").firstOrNull()
            val slug = idolSlugOf(head?.attr("href")) ?: continue
            if (!seen.add(slug)) continue
            val age = card.find(".idol-info a").firstOrNull()
            items += JavIdolCard(
                slug = slug,
                name = clean(head?.rawText()).ifEmpty { slug },
                photo = httpsUrl(thumb.find("img").firstOrNull()?.attrOrNull("src")),
                age = age?.let { numberIn(it.rawText()) },
            )
        }
        return items
    }

    private val JAV_VIDEOS = Regex("${JsText.SPACE}+JAV Videos$", RegexOption.IGNORE_CASE)

    /** A movie list: Movies, Uncensored, a genre, studio or director, or movie search. */
    public fun parseMovieList(html: String, page: Int): JavMovieList {
        val doc = Jsoup.parse(html)
        val heading = clean(doc.selectFirst("h1.entry-title")?.rawText()).replace(JAV_VIDEOS, "")
        return JavMovieList(
            items = movieCardsIn(mainOf(doc)),
            page = page,
            lastPage = lastPageOf(doc),
            hasMore = hasNextPage(doc, page),
            heading = heading.ifEmpty { null },
        )
    }

    /** An idol list: Idols (with any filter) or idol search. */
    public fun parseIdolList(html: String, page: Int): JavList<JavIdolCard> {
        val doc = Jsoup.parse(html)
        return JavList(idolCardsIn(mainOf(doc)), page, lastPageOf(doc), hasNextPage(doc, page))
    }

    // details ------------------------------------------------------------------------------------------------------

    /** The block of cards that follows the `h4` whose text contains [title], or null. */
    private fun sectionAfter(scope: Element, title: String): Element? {
        val heading = scope.find("h4").firstOrNull { title in clean(it.rawText()) } ?: return null
        return heading.nextElementSiblings().firstOrNull { it.hasClass("row") } ?: heading.parent()
    }

    /** A movie page (`/movies/{slug}/` or `/uncensored/{slug}/`). */
    public fun parseMoviePage(html: String, kind: JavKind, slug: String): JavMovie {
        val doc = Jsoup.parse(html)
        val main = mainOf(doc)
        val info = labelledValues(main)
        fun refs(label: String, section: String?): List<JavRef> = info[label]?.let { refsIn(it, section) }.orEmpty()
        fun ref(label: String, section: String?): JavRef? = refs(label, section).firstOrNull()
        val h1 = clean(doc.selectFirst("h1")?.rawText())
        val dvdId = labelText(info, "DVD ID")
        val titleFromH1 = if (dvdId != null && h1.startsWith("$dvdId - ")) h1.substring(dvdId.length + 3) else h1
        val cast = idolCardsIn(sectionAfter(main, "Actress/Idols"))
        val coverFull = httpsUrl(doc.selectFirst("#poster-container img")?.attrOrNull("src"))
            ?: httpsUrl(doc.selectFirst("video[poster]")?.attrOrNull("poster"))
        val samples = main.find(".image-gallery-section a[data-image-src]").mapNotNull { a ->
            val full = httpsUrl(a.attrOrNull("data-image-src"))
            val thumb = httpsUrl(a.find("img").firstOrNull()?.attrOrNull("src")) ?: full
            if (full != null && thumb != null) JavSample(thumb, full) else null
        }
        val runtime = labelText(info, "Runtime")
        return JavMovie(
            slug = slug,
            kind = kind,
            dvdId = dvdId,
            title = labelText(info, "Title") ?: titleFromH1.ifEmpty { slug },
            releaseDate = dateIn(labelText(info, "Release Date").orEmpty()),
            upcoming = false,
            cover = httpsUrl(main.find("img[src*=\"/covers/thumb/\"]").firstOrNull()?.attrOrNull("src")) ?: coverFull,
            studio = ref("Studio", "studios"),
            contentId = labelText(info, "Content ID"),
            coverFull = coverFull,
            runtimeMin = runtime?.let(::numberIn),
            series = ref("JAV Series", null) ?: ref("Series", null),
            director = ref("Director", "directors"),
            genres = refs("Genre(s)", "genres"),
            // Cards with photos when the page has them; otherwise the names in the info block.
            idols = cast.ifEmpty { refs("Idol(s)/Actress(es)", "idols").map { JavIdolCard(it.slug, it.name, null, null) } },
            samples = samples,
            // Censored pages hide the player behind a Trailer button; uncensored pages show it in place.
            trailer = httpsUrl(main.find("video#jav-player source[src]").firstOrNull()?.attrOrNull("src")),
            similar = movieCardsIn(sectionAfter(main, "Similar")),
        )
    }

    private val JAV_PROFILE = Regex("${JsText.SPACE}+-${JsText.SPACE}+JAV Profile$", RegexOption.IGNORE_CASE)
    private val CENSORED_COUNT = Regex("Censored JAV Movies \\(([0-9]+)\\)")
    private val UNCENSORED_COUNT = Regex("Uncensored JAV Movies \\(([0-9]+)\\)")
    private val SUGGEST = Regex("^suggest", RegexOption.IGNORE_CASE)

    /** An idol page (`/idols/{slug}/?ipage=N`). */
    public fun parseIdolPage(html: String, slug: String, page: Int): JavIdol {
        val doc = Jsoup.parse(html)
        val main = mainOf(doc)
        val h1 = main.find("h1.idol-name").firstOrNull()
        val profile = labelledValues(h1?.parent())
        val counts = clean(main.find("h4").joinToString("") { it.rawText() })
        val photoFull = httpsUrl(main.find("img[src*=\"/idolimages/full/\"]").firstOrNull()?.attrOrNull("src"))
        val height = labelText(profile, "Height")
        val debutAge = labelText(profile, "Debut Age")
        val age = labelText(profile, "Age")
        val afterBio: Element? = main.find("#Biography").firstOrNull()?.nextElementSibling()
        val bio = clean(afterBio?.takeIf { it.tagName() == "div" }?.rawText())
        val related = idolCardsIn(sectionAfter(main, "Related Idols"))
        // The idol's movies are every movie card on the page; Related Idols holds only idol cards.
        return JavIdol(
            slug = slug,
            name = clean(h1?.rawText()).replace(JAV_PROFILE, "").ifEmpty { slug },
            photo = photoFull?.replaceFirst("/idolimages/full/", "/idolimages/thumb/"),
            age = age?.let(::numberIn),
            photoFull = photoFull,
            nameJapanese = labelText(profile, "JP"),
            altNames = labelText(profile, "Alt").orEmpty().split(',').map(JsText::trim).filter { it.isNotEmpty() },
            dob = labelText(profile, "DOB"),
            debut = labelText(profile, "Debut"),
            debutAge = debutAge?.let(::numberIn),
            birthplace = labelText(profile, "Birthplace"),
            sign = labelText(profile, "Sign"),
            blood = labelText(profile, "Blood"),
            measurements = labelText(profile, "Measurements"),
            cup = labelText(profile, "Cup"),
            heightCm = height?.let(::numberIn),
            shoeSize = labelText(profile, "Shoe Size"),
            hairLength = labelLinks(profile, "Hair Length(s)"),
            hairColor = labelLinks(profile, "Hair Color(s)"),
            tags = labelLinks(profile, "Tags").filterNot { SUGGEST.containsMatchIn(it) },
            bio = bio.ifEmpty { null },
            censoredCount = numberIn(CENSORED_COUNT.find(counts)?.groupValues?.get(1).orEmpty()),
            uncensoredCount = numberIn(UNCENSORED_COUNT.find(counts)?.groupValues?.get(1).orEmpty()),
            movies = JavList(movieCardsIn(main), page, lastPageOf(doc), hasNextPage(doc, page)),
            related = related.filter { it.slug != slug },
        )
    }

    /** The genres page: one group per heading, each with its genre links. */
    public fun parseGenresPage(html: String): List<JavGenreGroup> {
        val doc = Jsoup.parse(html)
        return mainOf(doc).find("h2.wp-block-heading").mapNotNull { h2 ->
            val until = h2.nextElementSiblings().takeWhile { it.tagName() != "h2" }
            val genres = refsIn(until, "genres")
            if (genres.isEmpty()) null else JavGenreGroup(clean(h2.rawText()), genres)
        }
    }

    // news ---------------------------------------------------------------------------------------------------------

    private val POST_PATH = Regex("^/?([0-9]{4})/([0-9]{2})/([0-9]{2})/([a-z0-9][a-z0-9%._-]*)/?$", RegexOption.IGNORE_CASE)
    private val ELLIPSIS = Regex("${JsText.SPACE}*\\[(?:…|&hellip;|\\.\\.\\.)\\]$")

    /** `https://…/2026/11/13/slug/` → `2026/11/13/slug`, or null for any other address. */
    public fun newsPathOf(href: String?): String? {
        if (href.isNullOrEmpty()) return null
        val url = SITE_URL.resolve(href) ?: return null
        if (url.scheme != SITE_URL.scheme || url.host != SITE_URL.host || url.port != SITE_URL.port) return null
        val m = POST_PATH.matchEntire(url.encodedPath) ?: return null
        return "${m.groupValues[1]}/${m.groupValues[2]}/${m.groupValues[3]}/${m.groupValues[4]}"
    }

    private fun dateOfPath(path: String): String = path.take(10).replace('/', '-')

    /** A page of the blog or of one blog category. */
    public fun parseNewsList(html: String, page: Int): JavList<JavNewsItem> {
        val doc = Jsoup.parse(html)
        val items = mutableListOf<JavNewsItem>()
        val seen = HashSet<String>()
        for (h2 in mainOf(doc).find("h2.blog-post-title")) {
            val path = newsPathOf(h2.closest("a")?.attrOrNull("href")) ?: continue
            if (!seen.add(path)) continue
            val card = h2.closest(".card")
            val summary = clean(card?.find("p.card-text a.text-body")?.firstOrNull()?.rawText()).replace(ELLIPSIS, "…")
            items += JavNewsItem(
                path = path,
                url = "$SITE/$path/",
                title = clean(h2.rawText()),
                date = dateOfPath(path),
                categories = refsIn(card?.find(".category-badge").orEmpty(), "category"),
                summary = summary,
                image = httpsUrl(card?.find("img.wp-post-image")?.firstOrNull()?.attrOrNull("src")),
            )
        }
        return JavList(items, page, lastPageOf(doc), hasNextPage(doc, page))
    }

    /** A blog post: its title, first paragraph, and the ranked list of the weekly posts. */
    public fun parseNewsPost(html: String, path: String): JavNewsPost {
        val doc = Jsoup.parse(html)
        val main = mainOf(doc)
        val content = main.find(".entry-content").firstOrNull()
        val ranked = mutableListOf<JavRankedEntry>()
        content?.find(".list-group-item")?.forEachIndexed { index, item ->
            val head = item.find("h5 a[href]").firstOrNull()
            val href = head?.attr("href")
            val rank = numberIn(clean(item.children().firstOrNull { it.tagName() == "div" }?.rawText())) ?: (index + 1)
            val image = httpsUrl(item.find("img").firstOrNull()?.attrOrNull("src"))
            val info = labelledValues(item)
            val movie = movieLinkOf(href)
            if (movie != null) {
                val (kind, slug) = movie
                val dvdId = if (kind == JavKind.CENSORED) clean(head?.rawText()).ifEmpty { null } else null
                ranked += JavRankedEntry.Movie(
                    rank,
                    JavMovieCard(
                        slug = slug,
                        kind = kind,
                        dvdId = dvdId,
                        title = labelText(info, "Title") ?: dvdId ?: slug,
                        releaseDate = null,
                        upcoming = false,
                        cover = image,
                        studio = refsIn(listOf(item), "studios").firstOrNull(),
                    ),
                )
                return@forEachIndexed
            }
            val idol = idolSlugOf(href) ?: return@forEachIndexed
            val age = labelText(info, "Age")
            ranked += JavRankedEntry.Idol(rank, JavIdolCard(idol, clean(head?.rawText()).ifEmpty { idol }, image, age?.let(::numberIn)))
        }
        return JavNewsPost(
            path = path,
            url = "$SITE/$path/",
            title = clean(main.find("h1").firstOrNull()?.rawText()),
            date = dateOfPath(path),
            intro = clean(content?.children()?.firstOrNull { it.tagName() == "p" }?.rawText()),
            ranked = ranked,
        )
    }
}
