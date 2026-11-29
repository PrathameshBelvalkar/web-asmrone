package app.echo.source.asmrone

import app.echo.core.lyrics.LyricsParser
import app.echo.core.Limits
import app.echo.core.SourceError
import app.echo.core.http.EchoHttp
import app.echo.core.model.music.Album
import app.echo.core.model.music.AlbumFolder
import app.echo.core.model.music.PopularSearch
import app.echo.core.model.music.Artist
import app.echo.core.model.music.AsmrSource
import app.echo.core.model.music.EchoDate
import app.echo.core.model.music.EchoMediaItem
import app.echo.core.model.music.Feed
import app.echo.core.model.music.ImageHolder
import app.echo.core.model.music.Lyric
import app.echo.core.model.music.Lyrics
import app.echo.core.model.music.Page
import app.echo.core.model.music.PagedData
import app.echo.core.model.music.Playable
import app.echo.core.model.music.QuickSearchItem
import app.echo.core.model.music.Shelf
import app.echo.core.model.music.ShelfCategory
import app.echo.core.model.music.ShelfLayout
import app.echo.core.model.music.SourceSettings
import app.echo.core.model.music.StreamMedia
import app.echo.core.model.music.Streamable
import app.echo.core.model.music.Track
import app.echo.core.model.music.WorkList
import app.echo.core.model.music.shelfFeed
import app.echo.core.text.replaceAllLiteralIgnoreCase
import app.echo.core.text.sortedByNatural
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/** asmr.one works and tracks → Echo albums and tracks (`extension/asmrone/mappers`). */
public object AsmrOneMappers {
    /** "yyyy-MM-dd" (or with a time) → a date with the current time of day, as the Kotlin `Date` does. */
    public fun parseDate(text: String): EchoDate {
        val m = DATE.find(text.trim()) ?: throw IllegalArgumentException("Invalid date: $text")
        return EchoDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
    }

    public fun createDescription(work: Work): String {
        val tags = work.tags.joinToString(", ") { it.label }
        return "Tags: $tags\n" +
            "Full Title: ${work.title}\n" +
            "Downloads: ${js(work.dl_count)}, Price: ${js(work.price)}, Reviews: ${js(work.review_count)}, " +
            "Rating: ${work.rate_average_2dp}\n"
    }

    public fun workToAlbum(work: Work): Album {
        val stars = work.userRating?.let { "★".repeat(it) + "☆".repeat(5 - it) }.orEmpty()
        return Album(
            id = work.id.toString(),
            title = work.title,
            subtitle = stars.ifEmpty { work.name },
            trackCount = 0,
            isLikeable = true,
            isRadioSupported = true,
            isShareable = true,
            isSaveable = true,
            cover = ImageHolder.fromUrl(work.mainCoverUrl, crop = true),
            artists = work.vas.map { Artist(id = it.id, name = it.name) },
            releaseDate = parseDate(work.release),
            description = createDescription(work),
            isExplicit = work.nsfw,
            // rjCode is the phone's own addition (the work page shows it); Node's albums carry only isLiked.
            extras = mapOf("isLiked" to ((work.userRating ?: 0) > 3).toString(), "rjCode" to work.source_id),
        )
    }

    /** Audio node → track. Duration is seconds in the tree, milliseconds on the track (truncated). */
    public fun audioToTrack(audio: AudioNode, album: Album, folderTitle: String): Track = Track(
        id = audio.hash,
        title = audio.title,
        album = album,
        artists = album.artists,
        cover = album.cover,
        duration = (audio.duration * 1000).toLong(),
        isExplicit = album.isExplicit,
        releaseDate = album.releaseDate,
        isLikeable = true,
        isRadioSupported = true,
        isShareable = true,
        isPlayable = Playable.Yes,
        isSaveable = true,
        streamables = listOf(Streamable.server(audio.mediaStreamUrl, 1, audio.title)),
        extras = buildMap {
            put("folderTitle", folderTitle)
            put("untranslatedTitle", audio.untranslatedTitle)
            put("id", album.id)
            put("isLiked", album.extras["isLiked"] ?: "false")
            // A smaller copy (used for AI subtitles on desktop).
            if (!audio.streamLowQualityUrl.isNullOrEmpty()) put("lowQualityStreamUrl", audio.streamLowQualityUrl)
        },
    )

    /** JavaScript `String(n)`: `1`, not `1.0`. */
    private fun js(n: Double): String = if (n == Math.floor(n) && kotlin.math.abs(n) < 1e21) n.toLong().toString() else n.toString()

    private val DATE = Regex("^(\\d{1,4})-(\\d{1,2})-(\\d{1,2})")
}

/**
 * asmr.one as an ASMR source (`extension/asmrone`): home, search and quick search, works with their folder tree,
 * tracks, streams and lyrics (VTT/LRC from the work's files, translated). Login, the library, server playlists,
 * likes and radio stay with the desktop app.
 */
public class AsmrOneSource(
    http: OkHttpClient,
    translation: AsmrTranslation?,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val onWarning: (String, Throwable) -> Unit = { _, _ -> },
) : AsmrSource {
    @Volatile private var settings: SourceSettings? = null
    private val translate = translation
    private val api = AsmrApiClient(
        EchoHttp.source(http, Limits.ASMR_CONNECT_TIMEOUT_MS, Limits.ASMR_RESPONSE_TIMEOUT_MS),
        { settings },
        translation,
        onWarning,
    )

    override fun setSettings(settings: SourceSettings) {
        this.settings = settings
    }

    // feeds (home.feature.ts)

    override suspend fun loadHomeFeed(): Feed<Shelf> = Feed.of(
        PagedData.single {
            withContext(io) {
                coroutineScope {
                    val showTags = settings?.getStringSet(AsmrApiClient.KEY_SHOW_TAGS).orEmpty().toList()
                    val defaults = DEFAULT_SHELVES.map { async { shelfOrNull { withTimeoutOrNull(SLOW_SHELF_TIMEOUT_MS) { defaultShelf(it) } } } }
                    val tagShelves = showTags.map { async { shelfOrNull { withTimeoutOrNull(SLOW_SHELF_TIMEOUT_MS) { homeTagShelf(it) } } } }
                    val tags = async { shelfOrNull { tagsShelf() } }
                    (defaults + tagShelves + tags).awaitAll().filterNotNull()
                }
            }
        },
    )

    override suspend fun loadPopularForAllAges(): List<Album> =
        api.searchWorks(keyword = ALL_AGES, order = "dl_count").works.filter { it.age_category_string == "general" && !it.nsfw }.map(AsmrOneMappers::workToAlbum)

    override suspend fun loadSearchFeed(query: String): Feed<Shelf> = Feed.of(
        PagedData.continuous { continuation ->
            val last = continuation?.toIntOrNull() ?: 0
            val response = api.searchWorks(last + 1, query)
            Page(response.works.map { Shelf.Item(AsmrOneMappers.workToAlbum(it)) }, if (response.pagination.hasMore) "${last + 1}" else null)
        },
    )

    /** The site's lists (its front page's orders). */
    override suspend fun loadList(list: WorkList): Feed<Shelf> {
        val seed = kotlin.random.Random.nextInt(1, 100)
        return worksFeed({ page ->
            when (list) {
                // What people play now; "Popular" is the most downloaded of all time.
                WorkList.TRENDING -> api.getPopularWorks(page)
                WorkList.POPULAR -> api.getWorks(page, order = "dl_count")
                WorkList.NEW -> api.getWorks(page)
                WorkList.RECOMMENDED -> api.getRecommendedWorks(page)
                WorkList.RANDOM -> api.getWorks(page, order = "random", seed = seed)
            }
        })
    }

    /**
     * Suggestions (search.feature.ts): tags typed in the query become `$tag:name$` tokens, and the last word
     * suggests tag completions. The Kotlin template's spacing is kept.
     */
    override suspend fun quickSearch(query: String): List<QuickSearchItem> {
        val tags = api.getTags()
        val lowered = query.lowercase()
        val used = tags.filter { it.label.lowercase() in lowered }
        val combined = used.joinToString(" ") { "\$tag:${it.label}\$" }
        var without = query.replace(TAG_TOKEN, "")
        used.forEach { without = replaceAllLiteralIgnoreCase(without, it.label, "") }
        without = without.trim()
        val parts = without.split(" ")
        val lastWord = parts.last()
        val newTags = tags.filter { lastWord.lowercase() in it.label.lowercase() }
        if (newTags.isNotEmpty()) without = parts.dropLast(1).joinToString(" ")
        return listOf(QuickSearchItem.Query("$combined $without $lastWord", searched = false)) +
            newTags.map { QuickSearchItem.Query("$combined $without \$tag:${it.label}\$", searched = false) }
    }

    // albums and artists (catalog.feature.ts)

    /** Album details, fetched only when the album has no description yet (as in Kotlin). */
    override suspend fun loadAlbum(album: Album): Album =
        if (album.description != null) album else AsmrOneMappers.workToAlbum(api.getWork(album.id))

    /** Folder shelves of the work, then the optional "Related" shelf. */
    override suspend fun loadAlbumFeed(album: Album): Feed<Shelf> = Feed.of(
        PagedData.single {
            val tree = api.getWorkMediaTree(album.id)
            val folders = tree.children.flatMap { nodeToShelves(it, album) }
            val related = withContext(io) {
                shelfOrNull {
                    withTimeoutOrNull(SLOW_SHELF_TIMEOUT_MS) {
                        Shelf.Items("related", "Related", api.getRelatedWorks(album.id).works.map(AsmrOneMappers::workToAlbum))
                    }
                }
            }
            if (related != null) folders + related else folders
        },
    )

    /** Tracks of the work's main audio folder, in natural title order (2 before 10). Empty when there is none. */
    override suspend fun loadAlbumTracks(album: Album): Feed<Track> = Feed.of(
        PagedData.single {
            val tree = api.getWorkMediaTree(album.id)
            val path = MediaTree.findMainAudioFolder(tree) ?: return@single emptyList()
            val folder = MediaTree.getFolder(tree, path)
            MediaTree.getAllAudioFiles(folder, false).map { AsmrOneMappers.audioToTrack(it, album, folder.title) }.sortedByNatural { it.title }
        },
    )

    override suspend fun loadAlbumFolders(album: Album): List<AlbumFolder> {
        val tree = api.getWorkMediaTree(album.id)
        val main = MediaTree.findMainAudioFolder(tree)?.let { MediaTree.getFolder(tree, it) }
        return MediaTree.audioFolders(tree)
            .sortedByDescending { (_, folder) -> folder === main }
            .map { (path, folder) ->
                val tracks = MediaTree.getAllAudioFiles(folder, false).map { AsmrOneMappers.audioToTrack(it, album, folder.title) }
                AlbumFolder(path, tracks.sortedByNatural { it.title })
            }
    }

    override suspend fun popularSearches(): List<PopularSearch> =
        api.getTags().sortedByDescending { it.count }.take(POPULAR_SEARCHES).map { PopularSearch(it.label, "\$tag:${it.label}\$") }

    override suspend fun loadArtist(artist: Artist): Artist = artist

    override suspend fun loadArtistFeed(artist: Artist): Feed<Shelf> =
        worksFeed({ page -> api.searchWorks(page, "\$va:${artist.name}\$") })

    // tracks and streams

    override suspend fun loadTrack(track: Track): Track = track

    override suspend fun loadStreamableMedia(streamable: Streamable): StreamMedia {
        if (streamable.id == "OPEN_ALBUM") throw SourceError.BadRequest("Open the album below to access the track")
        return StreamMedia.server(streamable.id)
    }

    // lyrics (lyrics.feature.ts): "<title>.vtt", then "<title>.lrc", in the work's files

    override suspend fun searchTrackLyrics(track: Track): Feed<Lyrics> = Feed.of(
        PagedData.single {
            val album = track.album ?: return@single emptyList()
            val untranslated = track.extras["untranslatedTitle"] ?: track.title
            val lyric = getLyrics(album.id, untranslated)
            if (lyric !is Lyric.Timed || lyric.list.isEmpty()) return@single emptyList()
            listOf(Lyrics(untranslated, track.title, lyrics = lyric, extras = mapOf("workId" to album.id)))
        },
    )

    override suspend fun loadLyrics(lyrics: Lyrics): Lyrics {
        val workId = lyrics.extras["workId"] ?: throw SourceError.BadRequest("Expected workId in extras")
        return lyrics.copy(lyrics = getLyrics(workId, lyrics.id))
    }

    /** account.feature.ts `onShare`: the work's page; a track shares its work (`extras.id`). */
    override fun shareUrl(item: EchoMediaItem): String = when {
        item is Album -> "https://asmr.one/work/RJ${item.id}"
        item.extras["id"] != null -> "https://asmr.one/work/RJ${item.extras["id"]}"
        else -> "https://asmr.one"
    }

    // helpers

    private suspend fun getLyrics(workId: String, untranslatedTitle: String): Lyric? {
        val tree = api.getWorkMediaTree(workId)
        val stripped = untranslatedTitle.replace(AUDIO_END, "")
        val file = (MediaTree.findFile(tree, "$untranslatedTitle.vtt") as? TextNode)
            ?: (MediaTree.findFile(tree, "$stripped.lrc") as? TextNode)
            ?: return null
        val lines = LyricsParser.parse(api.getSubtitleFile(file.mediaDownloadUrl))
        return LyricsParser.timed(lines, translate?.list?.invoke(lines.map { it.text }, api.language()))
    }

    private suspend fun defaultShelf(title: String): Shelf {
        val fetch: suspend (Int) -> WorksResponse = { page ->
            when (title) {
                "Popular" -> api.getPopularWorks(page)
                "Recommended" -> api.getRecommendedWorks(page)
                else -> api.getWorks(page)
            }
        }
        val response = fetch(1)
        // "See all" starts at page 2: the shelf already shows page 1 (a deliberate fix over the Kotlin extension).
        val more = if (response.pagination.hasMore) worksFeed(fetch, firstPage = 2) else null
        return Shelf.Items(title.lowercase(), title, response.works.map(AsmrOneMappers::workToAlbum), more = more?.let(::shelfFeed))
    }

    /** A tag shelf on the home page, found by English or raw tag name. */
    private suspend fun homeTagShelf(name: String): Shelf? {
        val tag = api.getTags().firstOrNull { it.i18n.enUs.name == name || it.name == name } ?: return null
        val fetch: suspend (Int) -> WorksResponse = { page -> api.searchWorks(page, "\$tag:${tag.label}\$") }
        val response = fetch(1)
        val more = if (response.pagination.hasMore) worksFeed(fetch, firstPage = 2) else null
        return Shelf.Items("tag_${tag.id}", tag.label, response.works.map(AsmrOneMappers::workToAlbum), more = more?.let(::shelfFeed))
    }

    /** "Tags" grid on the home page: one category per tag, each opening a tag search. */
    private suspend fun tagsShelf(): Shelf = Shelf.Categories(
        "tags",
        "Tags",
        api.getTags().map { tag ->
            ShelfCategory(tag.id.toString(), tag.label, feed = shelfFeed(worksFeed({ page -> api.searchWorks(page, "\$tag:${tag.label}\$") })))
        },
        layout = ShelfLayout.Grid,
    )

    /** Feed of works loaded a page at a time; the continuation holds the last page loaded. */
    private fun worksFeed(fetch: suspend (Int) -> WorksResponse, firstPage: Int = 1): Feed<Shelf> = Feed.of(
        PagedData.continuous { continuation ->
            val last = if (continuation == null) firstPage - 1 else continuation.toIntOrNull() ?: 0
            val response = fetch(last + 1)
            Page(response.works.map { Shelf.Item(AsmrOneMappers.workToAlbum(it)) }, if (response.pagination.hasMore) "${last + 1}" else null)
        },
    )

    /** Folders become categories, audio becomes track items, anything else is dropped. */
    private fun nodeToShelves(node: MediaNode, album: Album): List<Shelf> = when (node) {
        is AudioNode -> listOf(Shelf.Item(AsmrOneMappers.audioToTrack(node, album, node.title)))
        is FolderNode -> {
            val feed = Feed.of(PagedData.single { node.children.flatMap { nodeToShelves(it, album) } })
            listOf(Shelf.Category(node.untranslatedTitle, node.title, feed = shelfFeed(feed)))
        }
        else -> emptyList()
    }

    /** A shelf whose loading fails is logged and skipped. */
    private suspend fun <T> shelfOrNull(task: suspend () -> T?): T? = try {
        task()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onWarning("shelf skipped", e)
        null
    }

    private companion object {
        private const val ALL_AGES = "\$age:general\$"

        const val POPULAR_SEARCHES = 10
        val DEFAULT_SHELVES = listOf("Popular", "Recommended", "All")

        /** Shelves slower than this are left out of the home feed. */
        const val SLOW_SHELF_TIMEOUT_MS = 4_000L
        val TAG_TOKEN = Regex("\\\$tag:.*?\\\$")
        // Node strips only mp3 and wav; works also come as mp4, m4a, flac … next to the same .lrc.
        val AUDIO_END = Regex("\\.(?:mp3|wav|mp4|m4a|flac|ogg|opus)$", RegexOption.IGNORE_CASE)
    }
}
