package app.echo.core.model.music

import app.echo.core.SourceError

/**
 * One ASMR site as the app uses it: the part of Node's `MusicExtension` (`models/extension.ts`) the phone needs.
 * Login, the library, server playlists, likes and radio are not offered on the phone (docs/android/coding.md);
 * anything a source doesn't have throws [SourceError.NotSupported], like Node's `NotSupportedException` (501).
 */
public interface AsmrSource {
    /** The most popular works marked for all ages; empty when the source doesn't mark them. Shown before anyone's age is known. */
    public suspend fun loadPopularForAllAges(): List<Album> = emptyList()

    /** The user's choices (translation language, mirror …). Called before the first load and when they change. */
    public fun setSettings(settings: SourceSettings) {}

    // feeds
    public suspend fun loadHomeFeed(): Feed<Shelf>
    public suspend fun loadSearchFeed(query: String): Feed<Shelf>

    /** One of the site's lists, one item per work, page by page. Null when the site has no such list. */
    public suspend fun loadList(list: WorkList): Feed<Shelf>? = null
    public suspend fun quickSearch(query: String): List<QuickSearchItem>

    /** What people search for: the site's most used tags. */
    public suspend fun popularSearches(): List<PopularSearch> = emptyList()

    // albums (works) and artists (circles, voice actors)
    public suspend fun loadAlbum(album: Album): Album
    public suspend fun loadAlbumFeed(album: Album): Feed<Shelf>?
    public suspend fun loadAlbumTracks(album: Album): Feed<Track>?
    /** Every folder of a work that has audio, the main one first; null when the site's works have no folders. */
    public suspend fun loadAlbumFolders(album: Album): List<AlbumFolder>? = null
    public suspend fun loadArtist(artist: Artist): Artist
    public suspend fun loadArtistFeed(artist: Artist): Feed<Shelf>

    // tracks and streams
    public suspend fun loadTrack(track: Track): Track
    public suspend fun loadStreamableMedia(streamable: Streamable): StreamMedia

    // lyrics
    public suspend fun searchTrackLyrics(track: Track): Feed<Lyrics> = Feed.of(PagedData.empty())
    public suspend fun loadLyrics(lyrics: Lyrics): Lyrics = throw SourceError.NotSupported("lyrics")

    /** The item's page on the site, for Share. */
    public fun shareUrl(item: EchoMediaItem): String
}

/** A folder of a work ("MP3 / no SE") and the audio directly in it. */
public data class AlbumFolder(val title: String, val tracks: List<Track>)

/** A search to offer: what to show, and what to search for. */
public data class PopularSearch(val label: String, val query: String)

/** A site's ways of listing its works (the phone's own addition: Node only has each source's home feed). */
public enum class WorkList { TRENDING, POPULAR, NEW, RECOMMENDED, RANDOM }

// Shelf builders shared by the sources that list works (`extension/common/shelves.ts`).

/** One item as a shelf (feeds list one item per shelf). */
public fun itemShelf(media: Album): Shelf = Shelf.Item(media)

/** A row of items, optionally with a "See all" feed. */
public fun itemsShelf(id: String, title: String, list: List<Album>, more: Feed<Shelf>? = null): Shelf =
    Shelf.Items(id, title, list, subtitle = null, layout = ShelfLayout.Linear, more = more?.let(::shelfFeed))

/** A row of category chips, each opening its own feed. */
public fun categoriesShelf(id: String, title: String, list: List<ShelfCategory>, subtitle: String? = null): Shelf =
    Shelf.Categories(id, title, list, subtitle = subtitle, layout = ShelfLayout.Linear)

public fun browseCategory(id: String, title: String, feed: Feed<Shelf>, subtitle: String? = null): ShelfCategory =
    ShelfCategory(id, title, feed = shelfFeed(feed), subtitle = subtitle)

/**
 * A [Feed] as a [ShelfFeed] (page 1 = the first page). Pages are walked by continuation, so a page is the one
 * after the previous page loaded.
 */
public fun shelfFeed(feed: Feed<Shelf>): ShelfFeed = FeedPager(feed)

/** The [Feed] behind a [ShelfFeed] made by [shelfFeed], to walk it with continuations. */
public val ShelfFeed.feed: Feed<Shelf>? get() = (this as? FeedPager)?.feed

private class FeedPager(val feed: Feed<Shelf>) : ShelfFeed {
    private val continuations = mutableMapOf<Int, String?>(1 to null)

    override suspend fun load(page: Int): ShelfPage {
        val paged = feed.pagedDataOfFirst()
        // Walk forward from the last known page to the one asked for.
        var known = (continuations.keys.filter { it <= page }.maxOrNull() ?: 1)
        var result = paged.loadPage(continuations[known])
        while (known < page) {
            val next = result.continuation ?: return ShelfPage(emptyList(), hasMore = false)
            known++
            continuations[known] = next
            result = paged.loadPage(next)
        }
        continuations[page + 1] = result.continuation
        return ShelfPage(result.data, hasMore = result.continuation != null)
    }
}
