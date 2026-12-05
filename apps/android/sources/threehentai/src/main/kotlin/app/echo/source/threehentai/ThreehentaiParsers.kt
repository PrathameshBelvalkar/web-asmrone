package app.echo.source.threehentai

import app.echo.core.model.manga.MangaCard
import app.echo.core.model.manga.MangaGallery
import app.echo.core.model.manga.MangaIndex
import app.echo.core.model.manga.MangaList
import app.echo.core.model.manga.MangaPage
import app.echo.core.model.manga.MangaTag
import app.echo.core.model.manga.MangaTagKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import kotlin.math.roundToLong

/** 3hentai.to pages (`extension/threehentai/parsers/{common,listing,gallery,index-page}.ts`). */
public object ThreehentaiParsers {
    private val SITE = ThreehentaiClient.SITE.toHttpUrl()

    // common

    /** As Node reads a page: what is inside `<noscript>` (the same images again) isn't there. */
    private fun parse(html: String): Document = Jsoup.parse(html).also { it.select("noscript").remove() }

    /** Image addresses on the site's media host only. Anything else is dropped. */
    internal fun mediaUrl(value: String?): String? {
        if (value.isNullOrEmpty()) return null
        val url = SITE.resolve(value) ?: return null
        return url.toString().takeIf { url.scheme == "https" && url.host == ThreehentaiMappers.MEDIA_HOST }
    }

    /** "864", "21K", "1.2M" → a number, or null. */
    public fun parseQty(text: String?): Int? {
        val match = QTY.matchEntire(text?.trim().orEmpty()) ?: return null
        val base = match.groupValues[1].toDoubleOrNull() ?: return null
        val unit = when (match.groupValues[2].lowercase()) {
            "k" -> 1_000
            "m" -> 1_000_000
            else -> 1
        }
        return (base * unit).roundToLong().toInt()
    }

    /** The kind and slug of a tag link (`/tag/big-breasts/`), or null for any other link. */
    public fun tagLinkOf(href: String?): Pair<MangaTagKind, String>? {
        if (href.isNullOrEmpty()) return null
        val url: HttpUrl = SITE.resolve(href) ?: return null
        if (url.scheme != SITE.scheme || url.host != SITE.host || url.port != SITE.port) return null
        val parts = url.encodedPath.split('/').filter { it.isNotEmpty() }
        if (parts.size != 2) return null
        val kind = MangaTagKind.fromId(parts[0]) ?: return null
        return kind to parts[1]
    }

    /** The highest `page=` number in the page's pagination links, or null when there are none. */
    private fun lastPageOf(doc: Document): Int? = doc.select(".pagination a[href], nav a[href]")
        .mapNotNull { PAGE_PARAM.find(it.attr("href"))?.groupValues?.get(1)?.toIntOrNull() }
        .maxOrNull()

    private fun hasNextPage(doc: Document, page: Int): Boolean =
        doc.selectFirst("a[rel=next]") != null || (lastPageOf(doc) ?: 0) > page

    /** cheerio's `attr()`: null when the attribute is missing (jsoup gives ""). */
    private fun Element.attrOrNull(name: String): String? = if (hasAttr(name)) attr(name) else null

    /** cheerio's `.text()`: every text inside, spaces kept, then trimmed as `trim()` does. */
    private fun Element.rawText(): String = wholeText().trim()

    // listings

    /**
     * The gallery cards on a listing page (Browse, search, tag, artist and the other lists). Browse also has a short
     * "popular at the moment" strip above the newest list; only the last list on the page is read, so each page holds
     * one run of the listing.
     */
    public fun parseListing(html: String, page: Int): MangaList {
        val doc = parse(html)
        val cards = doc.select(".listing-container").lastOrNull()?.select("div.doujin") ?: doc.select("div.doujin")
        val items = mutableListOf<MangaCard>()
        val seen = mutableSetOf<String>()
        for (card in cards) {
            val link = card.selectFirst("a.cover[href]") ?: continue
            val id = GALLERY_HREF.matchEntire(SITE.resolve(link.attr("href"))?.encodedPath.orEmpty())?.groupValues?.get(1) ?: continue
            if (!seen.add(id)) continue
            val img = link.selectFirst("img")
            val cover = mediaUrl(img?.attrOrNull("data-src") ?: img?.attrOrNull("src")) ?: continue
            val title = card.selectFirst(".title")
            items += MangaCard(
                id = id,
                title = title?.rawText().orEmpty().ifEmpty { img?.attr("alt")?.trim().orEmpty() }.ifEmpty { "#$id" },
                language = FLAG.find(title?.attr("class").orEmpty())?.groupValues?.get(1),
                cover = cover,
                coverFallbacks = fallbacksOf(img?.attrOrNull("data-fallbacks")).filter { it != cover },
                aspect = PADDING.find(link.attr("style"))?.groupValues?.get(1)?.toDoubleOrNull()?.let { it / 100 },
                tagIds = card.attr("data-tags").split(SPACES).mapNotNull { part -> part.takeIf { DIGITS.matches(it) }?.toIntOrNull() },
            )
        }
        // A tag, artist or other single-name list names itself in the heading, with its gallery count.
        val heading = doc.selectFirst("h1 a.name[href]")
        val tag = tagLinkOf(heading?.attr("href"))?.let { (kind, slug) ->
            MangaTag(kind, slug, heading?.rawText().orEmpty().ifEmpty { slug }, parseQty(heading?.attrOrNull("data-qty")), null)
        }
        return MangaList(tag, items, page, lastPageOf(doc), hasNextPage(doc, page))
    }

    private fun fallbacksOf(raw: String?): List<String> {
        if (raw.isNullOrEmpty()) return emptyList()
        val list = parseJson(raw) as? JsonArray ?: return emptyList()
        return list.mapNotNull { v -> (v as? JsonPrimitive)?.takeIf { it.isString }?.let { mediaUrl(it.content) } }.distinct()
    }

    // galleries

    /**
     * A gallery from its reader page (`/d/{id}/{page}/`). The page embeds the whole gallery as JSON, so one request
     * gives every page's address and size. Returns null when the JSON isn't there or isn't what it should be.
     */
    public fun parseReaderPage(html: String): MangaGallery? {
        val g = readerJson(html) ?: return null
        val mediaId = g.scalar("media_id") ?: return null
        val id = g.scalar("id") ?: return null
        if (!DIGITS.matches(mediaId)) return null
        val titles = g["title"] as? JsonObject ?: return null
        val images = g["images"] as? JsonObject ?: return null
        val pageList = images["pages"] as? JsonArray ?: return null
        val pages = pageList.mapIndexed { i, element ->
            val p = element as? JsonObject ?: return null
            val ext = ThreehentaiMappers.extOf(p.text("t") ?: return null)
            MangaPage(i + 1, ThreehentaiMappers.pageUrl(mediaId, i + 1, ext), ThreehentaiMappers.thumbUrl(mediaId, i + 1, ext), p.int("w"), p.int("h"))
        }
        val tags = (g["tags"] as? JsonArray).orEmpty().mapNotNull { element ->
            val t = element as? JsonObject ?: return null
            val tagId = t.int("id") ?: return null
            val name = t.text("name") ?: return null
            val link = tagLinkOf(t.text("url"))
            val kind = link?.first ?: MangaTagKind.fromId(t.text("type").orEmpty()) ?: return@mapNotNull null
            MangaTag(kind, link?.second ?: name.lowercase().replace(SPACES, "-"), name, t.int("books_count"), tagId)
        }
        val cover = ThreehentaiMappers.coverUrl(
            mediaId,
            ThreehentaiMappers.extOf((images["cover"] as? JsonObject)?.text("t") ?: (pageList.firstOrNull() as? JsonObject)?.text("t")),
        )
        return MangaGallery(
            id = id,
            title = titles.trimmed("english") ?: titles.trimmed("pretty") ?: "#$id",
            titleJapanese = titles.trimmed("japanese"),
            prettyTitle = titles.trimmed("pretty"),
            cover = cover,
            coverFallbacks = ThreehentaiMappers.coverFallbacks(mediaId, cover, pages.firstOrNull()),
            pages = pages,
            tags = tags,
            uploadedAt = ThreehentaiMappers.isoFromUnix((g["upload_date"] as? JsonPrimitive)?.doubleOrNull),
            scanlator = g.trimmed("scanlator"),
        )
    }

    /** Finds `gallery: {...}` inside the `N.reader(` call (by matching braces, outside strings) and parses it. */
    private fun readerJson(html: String): JsonObject? {
        val call = html.indexOf("N.reader(")
        if (call < 0) return null
        val key = html.indexOf("gallery:", call)
        if (key < 0) return null
        val start = html.indexOf('{', key)
        if (start < 0) return null
        var depth = 0
        var inString = false
        var i = start
        while (i < html.length) {
            val ch = html[i]
            if (inString) {
                if (ch == '\\') i++ else if (ch == '"') inString = false
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> if (--depth == 0) return parseJson(html.substring(start, i + 1)) as? JsonObject
                }
            }
            i++
        }
        return null
    }

    /**
     * Fallback: a gallery from its info page (`/d/{id}/`), for when the reader JSON can't be read. Page addresses come
     * from the thumbnails (`{n}t.{ext}` → `{n}.{ext}`). Tag ids aren't on this page, so the content rules match these
     * tags by name.
     */
    public fun parseGalleryPage(html: String, id: String): MangaGallery? {
        val doc = parse(html)
        val info = doc.selectFirst("#main-info") ?: return null
        val tags = mutableListOf<MangaTag>()
        var uploadedAt: String? = null
        for (box in info.select(".tag-container")) {
            val label = (box.childNodes().firstOrNull()?.let { (it as? TextNode)?.wholeText ?: (it as? Element)?.wholeText() })
                .orEmpty().trim().removeSuffix(":").lowercase()
            if (label == "uploaded") uploadedAt = box.selectFirst("time")?.attrOrNull("datetime")
            val kind = GROUP_KIND[label] ?: continue
            for (a in box.select("a.name[href]")) {
                val link = tagLinkOf(a.attr("href")) ?: continue
                tags += MangaTag(kind, link.second, a.rawText(), parseQty(a.attrOrNull("data-qty")), null)
            }
        }
        val pages = doc.select("#thumbnail-gallery img").mapIndexedNotNull { i, img ->
            val thumb = mediaUrl(img.attrOrNull("data-src") ?: img.attrOrNull("src")) ?: return@mapIndexedNotNull null
            MangaPage(
                n = i + 1,
                url = thumb.replace(THUMB_FILE, "/$1.$2"),
                thumb = thumb,
                width = img.attr("width").toDoubleOrNull()?.toInt()?.takeIf { it > 0 },
                height = img.attr("height").toDoubleOrNull()?.toInt()?.takeIf { it > 0 },
            )
        }
        val cover = mediaUrl(doc.selectFirst("meta[property=og:image]")?.attrOrNull("content")) ?: pages.firstOrNull()?.thumb ?: return null
        return MangaGallery(
            id = id,
            title = info.selectFirst("h1")?.rawText().orEmpty().ifEmpty { "#$id" },
            titleJapanese = info.selectFirst(".middle-title")?.rawText()?.ifEmpty { null },
            prettyTitle = null,
            cover = cover,
            coverFallbacks = listOfNotNull(pages.firstOrNull()?.thumb, pages.firstOrNull()?.url).distinct().filter { it.isNotEmpty() && it != cover },
            pages = pages,
            tags = tags,
            uploadedAt = uploadedAt,
            scanlator = null,
        )
    }

    // A–Z indexes

    /** The names on an A–Z index page (`/tags/`, `/artists/`, …), with their gallery counts, each once. */
    public fun parseIndexPage(html: String, page: Int): MangaIndex {
        val doc = parse(html)
        val items = LinkedHashMap<Pair<MangaTagKind, String>, MangaTag>()
        for (a in doc.select("a.name[href]")) {
            val link = tagLinkOf(a.attr("href")) ?: continue
            if (link in items) continue
            items[link] = MangaTag(link.first, link.second, a.rawText().ifEmpty { link.second }, parseQty(a.attrOrNull("data-qty")), null)
        }
        return MangaIndex(items.values.toList(), page, lastPageOf(doc))
    }

    // JSON

    private fun parseJson(text: String): JsonElement? = try {
        Json.parseToJsonElement(text)
    } catch (e: kotlinx.serialization.SerializationException) {
        null
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.trimmed(key: String): String? = text(key)?.trim()?.ifEmpty { null }
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toInt()

    /** A string or a number, as text. */
    private fun JsonObject.scalar(key: String): String? = (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content

    private val QTY = Regex("^([\\d.]+)\\s*([KkMm]?)$")
    private val PAGE_PARAM = Regex("[?&]page=(\\d+)")
    private val GALLERY_HREF = Regex("^/d/(\\d+)/?$")
    private val FLAG = Regex("\\bflag-([a-z]{2,3})\\b")
    private val PADDING = Regex("padding:\\s*0\\s+0\\s+([\\d.]+)%")
    private val SPACES = Regex("\\s+")
    private val DIGITS = Regex("^\\d+$")
    private val THUMB_FILE = Regex("/(\\d+)t\\.([a-z]+)$")
    private val GROUP_KIND = mapOf(
        "tags" to MangaTagKind.TAG, "artists" to MangaTagKind.ARTIST, "characters" to MangaTagKind.CHARACTER,
        "parodies" to MangaTagKind.PARODY, "groups" to MangaTagKind.GROUP, "languages" to MangaTagKind.LANGUAGE,
        "categories" to MangaTagKind.CATEGORY,
    )
}
