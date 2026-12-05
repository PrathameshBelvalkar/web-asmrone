package app.echo.source.jasmr

import app.echo.core.Clock
import app.echo.core.Limits
import app.echo.core.SourceError
import app.echo.core.cache.LruCache
import app.echo.core.hls.Hls
import app.echo.core.http.EchoHttp
import app.echo.core.http.get
import app.echo.core.model.music.Album
import app.echo.core.model.music.Artist
import app.echo.core.model.music.AsmrSource
import app.echo.core.model.music.EchoMediaItem
import app.echo.core.model.music.Feed
import app.echo.core.model.music.ImageHolder
import app.echo.core.model.music.NetworkRequest
import app.echo.core.model.music.Page
import app.echo.core.model.music.PagedData
import app.echo.core.model.music.Playable
import app.echo.core.model.music.QuickSearchItem
import app.echo.core.model.music.Shelf
import app.echo.core.model.music.SourceSettings
import app.echo.core.model.music.SourceType
import app.echo.core.model.music.StreamMedia
import app.echo.core.model.music.StreamSource
import app.echo.core.model.music.Streamable
import app.echo.core.model.music.Track
import app.echo.core.model.music.browseCategory
import app.echo.core.model.music.categoriesShelf
import app.echo.core.model.music.itemShelf
import app.echo.core.model.music.itemsShelf
import app.echo.core.translation.TitleTranslator
import app.echo.core.translation.TranslationLanguage
import app.echo.core.translation.descriptionLines
import app.echo.core.translation.translateDescription
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import kotlin.math.roundToLong

/** japaneseasmr.com pages → Echo albums and tracks (`extension/jasmr/mappers.ts`). */
public object JasmrMappers {
    /** Covers are only served to the site's own Referer, so every cover request carries it. */
    private fun coverImage(url: String?): ImageHolder? = url?.let { ImageHolder.fromUrl(it, mapOf("Referer" to JasmrIds.REFERER)) }

    /** The circle is the category whose name matches the circle label. */
    private fun circleArtists(circle: String?, categories: List<Category>): List<Artist> {
        if (circle == null) return emptyList()
        val match = categories.firstOrNull { it.name.lowercase() == circle.lowercase() } ?: return emptyList()
        return listOf(Artist(id = JasmrIds.artistId(match.slug), name = circle))
    }

    private fun rjExtras(rjCode: String?) = if (rjCode == null) emptyMap() else mapOf("rjCode" to rjCode)

    public fun cardToAlbum(card: ListingCard): Album = Album(
        id = JasmrIds.workAlbumId(card.workId),
        title = card.title,
        cover = coverImage(card.cover),
        artists = circleArtists(card.circle, card.categories),
        subtitle = card.cv.takeIf { it.isNotEmpty() }?.joinToString(", "),
        releaseDate = null,
        extras = rjExtras(card.rjCode),
        isLikeable = false,
        isRadioSupported = false,
        isFollowable = false,
        isShareable = true,
    )

    /** A featured work: the site shows only its cover, so the title is one already known, else the RJ code. */
    public fun featuredToAlbum(work: FeaturedWork, known: Album?): Album = Album(
        id = JasmrIds.workAlbumId(work.workId),
        title = known?.title ?: work.rjCode ?: "Work ${work.workId}",
        cover = coverImage(work.cover) ?: known?.cover,
        artists = known?.artists ?: emptyList(),
        subtitle = known?.subtitle,
        releaseDate = null,
        extras = rjExtras(work.rjCode),
        isLikeable = false,
        isRadioSupported = false,
        isFollowable = false,
        isShareable = true,
    )

    /** [totalSec] is the length of the work's stream when known (from its playlist). Durations are in ms. */
    public fun postToAlbum(post: Post, totalSec: Double? = null): Album = Album(
        id = JasmrIds.workAlbumId(post.workId),
        title = post.title,
        cover = coverImage(post.cover),
        artists = circleArtists(post.circle, post.categories),
        subtitle = post.cv.takeIf { it.isNotEmpty() }?.joinToString(", "),
        description = post.description,
        trackCount = maxOf(1, post.chapters.size).toLong(),
        duration = totalSec?.takeIf { it > 0 }?.let { ms(it) },
        extras = rjExtras(post.rjCode),
        isLikeable = false,
        isRadioSupported = false,
        isFollowable = false,
        isShareable = true,
    )

    /**
     * Chapters as tracks, each playing from its start offset in the work's one stream. `extras.start`/`end` are in
     * seconds; the last chapter's end, and length, come from [totalSec] when known. A work without a chapter list is
     * one track for the whole stream.
     */
    public fun postToTracks(post: Post, album: Album, totalSec: Double? = null): List<Track> {
        val streamables = post.streamUrl?.let { listOf(Streamable.server(JasmrIds.streamId(it), 0)) }.orEmpty()
        val playable = if (post.streamUrl == null) Playable.No("No stream was found for this work") else Playable.Yes

        fun track(id: String, title: String, duration: Long?, extras: Map<String, String>) = Track(
            id = id, title = title, cover = album.cover, album = album, artists = album.artists, duration = duration,
            streamables = streamables, isPlayable = playable, extras = extras,
            isRadioSupported = false, isLikeable = false, isHideable = false,
        )

        if (post.chapters.isEmpty()) {
            return listOf(
                track(
                    JasmrIds.chapterTrackId(post.workId, 0), post.title, totalSec?.takeIf { it > 0 }?.let { ms(it) },
                    mapOf("start" to "0", "chapter" to "0"),
                ),
            )
        }
        return post.chapters.mapIndexed { i, chapter ->
            val next = post.chapters.getOrNull(i + 1)
            val end = next?.start ?: totalSec?.takeIf { it > chapter.start }
            val extras = buildMap {
                put("start", jsNumberText(chapter.start))
                put("chapter", chapter.index.toString())
                if (end != null) put("end", jsNumberText(end))
            }
            track(JasmrIds.chapterTrackId(post.workId, chapter.index), chapter.title, end?.let { ms(it - chapter.start) }, extras)
        }
    }

    /** `Math.round(seconds * 1000)`. */
    private fun ms(seconds: Double): Long = Math.floor(seconds * 1000 + 0.5).toLong()

    /** JavaScript `String(n)`: `544`, not `544.0`. */
    internal fun jsNumberText(n: Double): String = if (n == Math.floor(n) && kotlin.math.abs(n) < 1e21) n.roundToLong().toString() else n.toString()
}

/** The album with its title translated; the original stays in `extras.originalTitle` (used by search). */
internal fun Album.retitled(t: (String) -> String): Album {
    val translated = t(title)
    return if (translated == title) this else copy(title = translated, extras = extras + ("originalTitle" to title))
}

internal fun Track.retitled(t: (String) -> String): Track {
    val translated = t(title)
    return if (translated == title) this else copy(title = translated, extras = extras + ("originalTitle" to title))
}

/**
 * japaneseasmr.com as an ASMR source (`extension/jasmr/jasmr.extension.ts`). Works are albums, chapters are tracks,
 * circles are artists. Search doesn't use the site's search page (it sits behind a bot check): it matches the works
 * this source has already seen on listing pages.
 */
public class JasmrSource(
    http: OkHttpClient,
    translate: (suspend (List<String>, TranslationLanguage) -> Map<String, String>?)?,
    crawlDelayMs: Long = Limits.JASMR_CRAWL_DELAY_MS,
    cacheTtlMs: Long = Limits.JASMR_CACHE_TTL_MS,
    clock: Clock = Clock.System,
    private val onWarning: (String, Throwable) -> Unit = { _, _ -> },
) : AsmrSource {
    private val http = EchoHttp.source(http, Limits.JASMR_CONNECT_TIMEOUT_MS, Limits.JASMR_RESPONSE_TIMEOUT_MS)
    private val client = JasmrClient(this.http, crawlDelayMs, cacheTtlMs, clock)
    @Volatile private var settings: SourceSettings? = null
    private val translator = TitleTranslator({ settings }, translate ?: { _, _ -> null })

    /** Works seen on listing pages and loaded work pages, for search. Oldest dropped past [SEEN_LIMIT]. */
    private val seen = LinkedHashMap<String, Album>()

    /** Stream length in seconds per playlist URL. Failures are not kept, so they are retried. */
    private val streamSeconds = LruCache<String, Double>(500)

    override fun setSettings(settings: SourceSettings) {
        this.settings = settings
    }

    // feeds

    /** Like the site's front page; further pages add the top voice actors, circles and tags. */
    override suspend fun loadHomeFeed(): Feed<Shelf> = Feed.of(
        PagedData.continuous { continuation ->
            if (continuation == null) {
                Page(frontPageShelves(), INDEX_ROWS.firstOrNull()?.id)
            } else {
                val at = INDEX_ROWS.indexOfFirst { it.id == continuation }
                val row = INDEX_ROWS.getOrNull(at)
                if (row == null) {
                    Page(emptyList(), null)
                } else {
                    Page(listOfNotNull(indexShelf(row)), INDEX_ROWS.getOrNull(at + 1)?.id)
                }
            }
        },
    )

    override suspend fun loadSearchFeed(query: String): Feed<Shelf> = Feed.of(
        PagedData.single {
            // Load the first listing so there is something to match, then filter what is known.
            listing("/", 1)
            matching(query).map { itemShelf(it) }
        },
    )

    override suspend fun quickSearch(query: String): List<QuickSearchItem> =
        matching(query).take(QUICK_SEARCH_LIMIT).map { QuickSearchItem.Media(it, searched = false) }

    // albums and artists

    override suspend fun loadAlbum(album: Album): Album {
        val post = post(JasmrIds.workIdOf(album.id))
        val full = JasmrMappers.postToAlbum(post, streamLength(post.streamUrl))
        val t = translator.lookup(listOf(full.title) + descriptionLines(full.description))
        val translated = full.retitled(t).copy(description = translateDescription(full.description, t))
        see(translated)
        return translated
    }

    override suspend fun loadAlbumFeed(album: Album): Feed<Shelf>? = null

    override suspend fun loadAlbumTracks(album: Album): Feed<Track> = Feed.of(
        PagedData.single {
            val post = post(JasmrIds.workIdOf(album.id))
            val total = streamLength(post.streamUrl)
            val work = JasmrMappers.postToAlbum(post, total)
            val tracks = JasmrMappers.postToTracks(post, work, total)
            // One request for the work title and every chapter title.
            val t = translator.lookup(listOf(work.title) + tracks.map { it.title })
            val translatedWork = work.retitled(t)
            tracks.map { it.retitled(t).copy(album = translatedWork) }
        },
    )

    override suspend fun loadArtist(artist: Artist): Artist = artist

    override suspend fun loadArtistFeed(artist: Artist): Feed<Shelf> {
        val slug = JasmrIds.parseArtistId(artist.id) ?: return Feed.of(PagedData.empty())
        return listingFeed("/category/$slug/")
    }

    // tracks and streams

    override suspend fun loadTrack(track: Track): Track = track

    override suspend fun loadStreamableMedia(streamable: Streamable): StreamMedia {
        val url = JasmrIds.decodeStreamId(streamable.id) ?: throw SourceError.BadRequest("This stream cannot be opened.")
        return StreamMedia.Server(
            listOf(StreamSource.Http(NetworkRequest(url, mapOf("Referer" to JasmrIds.REFERER)), type = SourceType.HLS)),
        )
    }

    override fun shareUrl(item: EchoMediaItem): String = "${JasmrIds.SITE}/${JasmrIds.workIdOf(item.id)}/"

    // helpers

    private data class BrowseEntry(val id: String, val title: String, val path: String)

    private data class IndexRow(val id: String, val title: String, val path: String)

    /** A listing as a feed of single-item shelves, one page at a time. */
    private fun listingFeed(base: String, firstPage: Int = 1): Feed<Shelf> = Feed.of(
        PagedData.continuous { continuation ->
            val page = continuation?.toIntOrNull() ?: firstPage
            val listing = listing(base, page)
            Page(rememberAll(listing.cards).map(::itemShelf), listing.nextPage?.toString())
        },
    )

    /**
     * Length of a work's stream in seconds, from its HLS playlist (the site doesn't list it): the last chapter's
     * duration and the work's total. Null when the playlist can't be read.
     */
    private suspend fun streamLength(url: String?): Double? {
        if (url == null) return null
        streamSeconds[url]?.let { return it }
        var seconds: Double? = null
        try {
            var target: String = url
            var hop = 0
            while (hop < 2 && seconds == null) {
                hop++
                val httpUrl = target.toHttpUrlOrNull() ?: break
                val res = http.get(httpUrl, mapOf("Referer" to JasmrIds.REFERER, "User-Agent" to JasmrIds.USER_AGENT))
                if (res.status != 200) break
                when (val read = Hls.read(res.body, target)) {
                    null -> break
                    is Hls.Playlist.Media -> seconds = read.seconds
                    is Hls.Playlist.Master -> target = read.variant
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onWarning("could not read the stream length of $url", e)
        }
        seconds?.let { streamSeconds[url] = it }
        return seconds
    }

    private suspend fun frontPageShelves(): List<Shelf> {
        val html = client.page("/")
        val first = JasmrParsers.parseListing(html, 1)
        val latest = rememberAll(first.cards)
        val featured = JasmrParsers.parseFeatured(html).map { work ->
            JasmrMappers.featuredToAlbum(work, synchronized(seen) { seen[JasmrIds.workAlbumId(work.workId)] })
        }
        val more = if (first.nextPage == null) null else listingFeed("/", 2)
        fun browse(entries: List<BrowseEntry>) = entries.map { browseCategory(it.id, it.title, listingFeed(it.path)) }
        return buildList {
            if (featured.isNotEmpty()) add(itemsShelf("featured", "Featured", featured))
            add(itemsShelf("latest", "Latest", latest, more))
            add(categoriesShelf("ratings", "Ratings", browse(RATINGS)))
            add(categoriesShelf("genres", "Genres", browse(GENRES)))
        }
    }

    /** A row of the most-used entries on one index page; null when the page can't be loaded. */
    private suspend fun indexShelf(row: IndexRow): Shelf? {
        val entries = try {
            JasmrParsers.parseTermIndex(client.page(row.path, INDEX_CACHE_MS))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A missing row should not break the home screen.
            onWarning("japaneseasmr index page ${row.path} failed", e)
            return null
        }
        val top = entries.filter { row.id != "tags" || !GENERIC_TAG.matches(it.name) }.take(INDEX_ROW_SIZE)
        if (top.isEmpty()) return null
        val list = top.map { browseCategory("${row.id}:${it.path}", it.name, listingFeed(it.path), "${it.count}") }
        return categoriesShelf(row.id, row.title, list, "By number of works")
    }

    private suspend fun listing(base: String, page: Int): Listing =
        JasmrParsers.parseListing(client.page(if (page == 1) base else "${base}page/$page/"), page)

    private suspend fun post(workId: String): Post = JasmrParsers.parsePost(client.page("/$workId/"), workId)

    /** Albums for listing cards, titles translated in one request, remembered for search. */
    private suspend fun rememberAll(cards: List<ListingCard>): List<Album> {
        val albums = cards.map(JasmrMappers::cardToAlbum)
        val t = translator.lookup(albums.map { it.title })
        return albums.map { it.retitled(t).also(::see) }
    }

    private fun see(album: Album) = synchronized(seen) {
        seen.remove(album.id)
        seen[album.id] = album
        if (seen.size > SEEN_LIMIT) seen.remove(seen.keys.first())
    }

    private fun matching(query: String): List<Album> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        // Most recently seen first.
        return synchronized(seen) { seen.values.reversed() }.filter { album ->
            listOf(album.title, album.extras["originalTitle"].orEmpty(), album.subtitle.orEmpty(), album.extras["rjCode"].orEmpty())
                .joinToString(" ").lowercase().contains(q)
        }
    }

    private companion object {
        /** Ratings and genres from the site's menu; each opens that category or tag listing. */
        val RATINGS = listOf(
            BrowseEntry("rating-sfw", "SFW / 全年齢", "/category/rating/sfw/"),
            BrowseEntry("rating-r15", "R-15", "/category/rating/r-15/"),
            BrowseEntry("rating-nsfw", "NSFW / R18", "/category/rating/maniax/"),
            BrowseEntry("rating-r18g", "R-18G / グロ", "/category/rating/extreme/"),
        )
        val GENRES = listOf(
            BrowseEntry("yuri", "Yuri / 百合", "/tag/yuri-girls-love/"),
            BrowseEntry("otokonoko", "Otoko no ko / 男の娘", "/category/otokonoko/"),
            BrowseEntry("futanari", "Futanari / フタナリ", "/category/futanari/"),
        )

        /**
         * Rows from the site's index pages, ranked by how many works each entry has, one per page of the home feed.
         * The site's own "Popular" and "Comments" sorts are not used: robots.txt disallows them.
         */
        val INDEX_ROWS = listOf(
            IndexRow("cv", "Top voice actors", "/cv/"),
            IndexRow("circles", "Top circles", "/circles/"),
            IndexRow("tags", "Top tags", "/tags/"),
        )
        const val INDEX_ROW_SIZE = 40

        /** Index pages are large and change slowly. */
        const val INDEX_CACHE_MS = 12 * 60 * 60_000L

        /** Tags on nearly every work, which say nothing when browsing. */
        val GENERIC_TAG = Regex("^(18禁|ASMR|\\d{4})$", RegexOption.IGNORE_CASE)
        const val SEEN_LIMIT = 3000
        const val QUICK_SEARCH_LIMIT = 8
    }
}
