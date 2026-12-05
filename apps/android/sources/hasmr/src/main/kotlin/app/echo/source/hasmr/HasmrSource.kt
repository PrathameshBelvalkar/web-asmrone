package app.echo.source.hasmr

import app.echo.core.Clock
import app.echo.core.Limits
import app.echo.core.SourceError
import app.echo.core.http.EchoHttp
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
import app.echo.core.lyrics.LyricsParser
import app.echo.core.model.music.Lyric
import app.echo.core.model.music.Lyrics
import app.echo.core.model.music.PopularSearch
import app.echo.core.model.music.SettingKeys
import app.echo.core.model.music.Track
import app.echo.core.model.music.WorkList
import app.echo.core.model.music.browseCategory
import app.echo.core.model.music.categoriesShelf
import app.echo.core.model.music.itemShelf
import app.echo.core.model.music.itemsShelf
import app.echo.core.text.encodeURIComponent
import app.echo.core.translation.TitleTranslator
import app.echo.core.translation.TranslationLanguage
import okhttp3.OkHttpClient

/** hentaiasmr.moe pages → Echo albums and tracks (`extension/hasmr/mappers.ts`). */
public object HasmrMappers {
    /** Covers come from the site's own image addresses, which are open (no headers needed). */
    private fun cover(url: String?): ImageHolder? = url?.let { ImageHolder.fromUrl(it) }

    public fun cardToAlbum(card: HasmrCard, title: String): Album = Album(
        id = HasmrIds.workAlbumId(card.slug),
        title = title,
        cover = cover(card.cover),
        artists = emptyList(),
        subtitle = null,
        releaseDate = null,
        duration = card.durationSec?.let { (it * 1000).toLong() },
        extras = mapOf("slug" to card.slug, "originalTitle" to card.title),
        isLikeable = false,
        isRadioSupported = false,
        isFollowable = false,
        isShareable = true,
    )

    /** The circle is the category with the circle's name; the cast is the work's voice actors. */
    public fun workArtists(work: HasmrWork): List<Artist> {
        val circle = work.circle?.lowercase()
        val circleLink = work.categories.firstOrNull { it.name.lowercase() == circle }
        val artists = mutableListOf<Artist>()
        if (circleLink != null && !work.circle.isNullOrEmpty()) {
            artists += Artist(id = HasmrIds.categoryArtistId(circleLink.slug), name = work.circle)
        }
        work.actors.forEach { artists += Artist(id = HasmrIds.actorArtistId(it.slug), name = it.name) }
        return artists
    }

    public fun workToAlbum(work: HasmrWork, slug: String, title: String, originalTitle: String): Album = Album(
        id = HasmrIds.workAlbumId(slug),
        title = title,
        cover = cover(work.cover),
        artists = workArtists(work),
        subtitle = work.voices.takeIf { it.isNotEmpty() }?.joinToString(", "),
        releaseDate = null,
        trackCount = maxOf(1, work.tracks.size).toLong(),
        duration = work.durationSec?.let { (it * 1000).toLong() },
        extras = buildMap {
            put("slug", slug)
            put("originalTitle", originalTitle)
            if (!work.postId.isNullOrEmpty()) put("postId", work.postId)
        },
        isLikeable = false,
        isRadioSupported = false,
        isFollowable = false,
        isShareable = true,
    )

    /** One track per MP3. Each file is a whole track, so no offsets are needed. */
    public fun workToTracks(work: HasmrWork, album: Album, slug: String): List<Track> = work.tracks.map { track ->
        Track(
            id = HasmrIds.trackId(slug, track.number),
            title = track.title ?: "Track ${track.number}",
            cover = album.cover,
            album = album,
            artists = album.artists,
            // The page gives the work's length only: that of its one file, when there is one.
            duration = if (work.tracks.size == 1) album.duration else null,
            streamables = listOf(Streamable.server(HasmrIds.streamId(track.url), 0)),
            isPlayable = Playable.Yes,
            // The subtitles follow the work's one file.
            extras = buildMap {
                put("number", track.number.toString())
                if (work.captions != null && work.tracks.size == 1) put("captions", work.captions)
            },
            isRadioSupported = false,
            isLikeable = false,
            isHideable = false,
        )
    }
}

/**
 * hentaiasmr.moe as an ASMR source, through its public pages (`extension/hasmr/hasmr.extension.ts`). Works are
 * albums, each MP3 is a track, circles and cast are artists. No login, library, playlists, likes or radio.
 */
public class HasmrSource(
    http: OkHttpClient,
    translate: (suspend (List<String>, TranslationLanguage) -> Map<String, String>?)?,
    gapMs: Long = Limits.HASMR_REQUEST_GAP_MS,
    cacheTtlMs: Long = Limits.HASMR_CACHE_TTL_MS,
    clock: Clock = Clock.System,
) : AsmrSource {
    @Volatile private var settings: SourceSettings? = null

    private val client = HasmrClient(
        EchoHttp.source(http, Limits.HASMR_CONNECT_TIMEOUT_MS, Limits.HASMR_RESPONSE_TIMEOUT_MS),
        gapMs,
        cacheTtlMs,
        clock,
    )
    private val translator = TitleTranslator({ settings }, translate ?: { _, _ -> null })

    override fun setSettings(settings: SourceSettings) {
        this.settings = settings
    }

    // feeds: the home screen loads one row per page of its feed, as the user scrolls

    override suspend fun loadHomeFeed(): Feed<Shelf> = Feed.of(
        PagedData.continuous { continuation ->
            val row = continuation ?: "start"
            val next = HOME_ROWS.indexOf(row) + 1
            Page(homeRow(row), HOME_ROWS.getOrNull(next))
        },
    )

    override suspend fun loadSearchFeed(query: String): Feed<Shelf> = listingFeed("/?s=${encodeURIComponent(query)}")

    override suspend fun loadList(list: WorkList): Feed<Shelf>? = when (list) {
        WorkList.TRENDING -> listingFeed("/今週人気の")
        WorkList.POPULAR -> listingFeed("/?filter=popular")
        WorkList.NEW -> listingFeed("/")
        WorkList.RANDOM -> listingFeed("/?filter=random")
        WorkList.RECOMMENDED -> null
    }

    override suspend fun quickSearch(query: String): List<QuickSearchItem> {
        val cards = HasmrParsers.parseListing(client.page("/?s=${encodeURIComponent(query)}"), HasmrIds.SITE).cards
        return cardAlbums(cards.take(QUICK_SEARCH_LIMIT)).map { QuickSearchItem.Media(it, searched = false) }
    }

    // albums and artists

    override suspend fun loadAlbum(album: Album): Album = work(HasmrIds.workSlugOf(album.id)).second

    override suspend fun loadAlbumFeed(album: Album): Feed<Shelf>? {
        val slug = HasmrIds.workSlugOf(album.id)
        val related = HasmrParsers.parseListing(client.page("/$slug.html"), HasmrIds.SITE).cards.filter { it.slug != slug }
        if (related.isEmpty()) return null
        val albums = cardAlbums(related)
        return Feed.of(PagedData.single { listOf(itemsShelf("related", "Related", albums)) })
    }

    override suspend fun loadAlbumTracks(album: Album): Feed<Track> = Feed.of(
        PagedData.single {
            val slug = HasmrIds.workSlugOf(album.id)
            val (work, shown) = work(slug)
            HasmrMappers.workToTracks(work, shown, slug)
        },
    )

    override suspend fun loadArtist(artist: Artist): Artist = artist

    override suspend fun loadArtistFeed(artist: Artist): Feed<Shelf> {
        val actor = HasmrIds.actorArtistId("")
        if (artist.id.startsWith(actor)) return listingFeed("/actor/${artist.id.removePrefix(actor)}")
        val category = HasmrIds.categoryArtistId("")
        if (artist.id.startsWith(category)) return listingFeed("/category/${artist.id.removePrefix(category)}")
        return Feed.of(PagedData.empty())
    }

    // tracks and streams

    override suspend fun loadTrack(track: Track): Track = track

    override suspend fun loadStreamableMedia(streamable: Streamable): StreamMedia {
        val url = HasmrIds.decodeStreamId(streamable.id) ?: throw SourceError.BadRequest("This stream cannot be opened.")
        // The audio host answers the player's own request headers. Nothing is faked beyond that.
        val headers = mapOf("Referer" to "${HasmrIds.SITE}/", "Accept" to "*/*", "User-Agent" to EchoHttp.APP_USER_AGENT)
        return StreamMedia.Server(listOf(StreamSource.Http(NetworkRequest(url, headers), type = SourceType.Progressive)))
    }

    // lyrics: the English subtitles some works have

    override suspend fun searchTrackLyrics(track: Track): Feed<Lyrics> = Feed.of(
        PagedData.single {
            val address = track.extras["captions"] ?: return@single emptyList()
            val lines = LyricsParser.parse(client.captions(address))
            if (lines.isEmpty()) return@single emptyList()
            val english = (settings?.getString(SettingKeys.TRANSLATION_LANGUAGE) ?: "en") == "en"
            val lookup: (String) -> String = if (english) { text -> text } else translator.lookup(lines.map { it.text })
            listOf(Lyrics(track.id, track.title, lyrics = Lyric.Timed(lines.map { it.copy(text = lookup(it.text)) }, fillTimeGaps = true)))
        },
    )

    override suspend fun popularSearches(): List<PopularSearch> {
        val tags = HasmrParsers.parseTagCloud(client.page("/tags")).sortedByDescending { it.weight }.take(QUICK_SEARCH_LIMIT + 2)
        val titles = translate(tags.map { it.name })
        return tags.mapIndexed { i, tag -> PopularSearch(titles[i], tag.name) }
    }

    override fun shareUrl(item: EchoMediaItem): String = "${HasmrIds.SITE}/${HasmrIds.workSlugOf(item.id)}.html"

    // helpers

    /** One row of the home screen. */
    private suspend fun homeRow(row: String): List<Shelf> = when (row) {
        "start" -> {
            val (cards, nextUrl) = HasmrParsers.parseListing(client.page("/"), HasmrIds.SITE)
            val latest = cardAlbums(cards)
            val categories = CATEGORIES.map { (slug, title) -> browseCategory("category:$slug", title, listingFeed("/category/$slug")) }
            listOf(
                itemsShelf("latest", "Latest", latest, if (nextUrl != null) listingFeed("/") else null),
                categoriesShelf("categories", "Categories", categories),
            )
        }
        "weekly" -> listOf(listingRow("weekly", "Popular this week", "/今週人気の"))
        "popular" -> listOf(listingRow("popular", "Popular", "/?filter=popular"))
        "viewed" -> listOf(listingRow("viewed", "Most viewed", "/?filter=most-viewed"))
        "tags" -> {
            val tags = HasmrParsers.parseTagCloud(client.page("/tags")).take(ROW_SIZE)
            val titles = translate(tags.map { it.name })
            val chips = tags.mapIndexed { i, tag -> browseCategory("tag:${tag.slug}", titles[i], listingFeed("/tag/${tag.slug}")) }
            if (chips.isNotEmpty()) listOf(categoriesShelf("tags", "Tags", chips, "Most used first")) else emptyList()
        }
        "actors" -> {
            val actors = HasmrParsers.parseActorList(client.page("/voice-actors")).take(ROW_SIZE)
            val chips = actors.map { browseCategory("actor:${it.slug}", it.name, listingFeed("/actor/${it.slug}")) }
            if (chips.isNotEmpty()) listOf(categoriesShelf("actors", "Voice actors", chips)) else emptyList()
        }
        else -> emptyList()
    }

    /** A row of works from one listing page, with "See all" going through the whole listing. */
    private suspend fun listingRow(id: String, title: String, path: String): Shelf {
        val cards = HasmrParsers.parseListing(client.page(path), HasmrIds.SITE).cards
        return itemsShelf(id, title, cardAlbums(cards), listingFeed(path))
    }

    /** Every work on a listing, page by page, starting at [start] (a site path or full address). */
    private fun listingFeed(start: String): Feed<Shelf> = Feed.of(
        PagedData.continuous { continuation ->
            val address = continuation ?: start
            val (cards, nextUrl) = HasmrParsers.parseListing(client.page(address), HasmrIds.resolve(HasmrIds.SITE, address).toString())
            Page(cardAlbums(cards).map(::itemShelf), nextUrl)
        },
    )

    private suspend fun cardAlbums(cards: List<HasmrCard>): List<Album> {
        val titles = translate(cards.map { it.title })
        return cards.mapIndexed { i, card -> HasmrMappers.cardToAlbum(card, titles[i]) }
    }

    /** Titles in the chosen language, translated in one batch (the site's titles are Japanese). */
    private suspend fun translate(texts: List<String>): List<String> {
        val lookup = translator.lookup(texts)
        return texts.map(lookup)
    }

    private suspend fun work(slug: String): Pair<HasmrWork, Album> {
        val work = HasmrParsers.parseWork(client.page("/$slug.html"), HasmrIds.SITE)
        val original = work.title ?: slug.uppercase()
        val title = translate(listOf(original))[0]
        return work to HasmrMappers.workToAlbum(work, slug, title, original)
    }

    public companion object {
        private const val ROW_SIZE = 40
        private const val QUICK_SEARCH_LIMIT = 8

        /** The site's own categories (its menu), each a listing page. */
        private val CATEGORIES = listOf(
            "otome" to "Otome / 乙女",
            "erovoice" to "Erovoice / エロボイス",
            "english" to "English",
            "chinese" to "Chinese / 中国語",
        )
        private val HOME_ROWS = listOf("start", "weekly", "popular", "viewed", "tags", "actors")
    }
}
