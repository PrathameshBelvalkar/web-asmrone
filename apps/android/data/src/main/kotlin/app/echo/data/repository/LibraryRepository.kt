package app.echo.data.repository

import app.echo.source.threehentai.ThreehentaiMappers
import app.echo.data.db.BookmarkedGalleryEntity
import app.echo.data.db.LikedTitleEntity
import app.echo.data.db.FollowedArtistEntity
import app.echo.data.db.QueueStateEntity
import app.echo.data.model.Artist
import app.echo.data.model.ArtistKind
import app.echo.data.model.HentaiTitle
import app.echo.data.model.Movie
import app.echo.data.db.EchoDatabase
import app.echo.data.db.LikedTrackEntity
import app.echo.data.db.LikedWorkEntity
import app.echo.data.db.ListenHistoryEntity
import app.echo.data.db.PlaylistEntity
import app.echo.data.db.ReadHistoryEntity
import app.echo.data.db.SearchHistoryEntity
import app.echo.data.db.TrackFields
import app.echo.data.db.WatchHistoryEntity
import app.echo.data.db.WatchKind
import app.echo.data.model.ContinueItem
import app.echo.data.model.Gallery
import app.echo.data.model.Sources
import app.echo.data.model.Playlist
import app.echo.data.model.Section
import app.echo.data.model.Track
import app.echo.data.model.Work
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * History and "continue" lists across sections (0.2 Library, 0.3 History, the Continue shelves, 3.12, H.9),
 * plus search history. Backed by Room.
 */
interface LibraryRepository {
    /** Unfinished items of every section, newest first (0.2 "Continue"). */
    val continueAll: Flow<List<ContinueItem>>
    fun continueIn(section: Section): Flow<List<ContinueItem>>
    fun history(section: Section): Flow<List<ContinueItem>>

    suspend fun clearHistory(section: Section)
    /** Removes one row from [section]'s history (the X on a 0.3 row). */
    suspend fun removeHistory(section: Section, id: String)

    /** Records the page a gallery is on (2.7 turns, 2.10 when finished). */
    suspend fun saveReadProgress(gallery: Gallery, page: Int, finished: Boolean)

    /**
     * Records the track a work is on and where in it (relative to a chapter's start). [workTitle] is what the Continue
     * cards show; null when the caller doesn't know it (a queue of several works): the one already stored stays.
     * [finished] when the work's last track is done.
     */
    suspend fun saveListenProgress(track: Track, workTitle: String?, positionMs: Long, durationMs: Long, finished: Boolean)

    /** Where [track] was left, or null when its work is finished or was last on another track. */
    suspend fun listenPosition(track: Track): Long?

    /** Records where a JAV movie is (3.7 Theater); 3.12 and 0.2 read it back. */
    suspend fun saveWatchProgress(movie: Movie, positionMs: Long, durationMs: Long, finished: Boolean)

    /** Records where a Hentai episode is (H.11 Theater); H.9, H.7 and 0.2 read it back. */
    suspend fun saveEpisodeProgress(title: HentaiTitle, episode: Int, positionMs: Long, durationMs: Long, finished: Boolean)

    /** Hentai titles liked on H.7, newest first (H.9 Liked). */
    val likedTitles: Flow<List<HentaiTitle>>
    fun isTitleLiked(titleId: String): Flow<Boolean>
    suspend fun setTitleLiked(title: HentaiTitle, liked: Boolean)

    /** Galleries bookmarked on 2.5, newest first. */
    val bookmarks: Flow<List<Gallery>>
    fun isBookmarked(galleryId: String): Flow<Boolean>
    suspend fun setBookmarked(gallery: Gallery, bookmarked: Boolean)

    fun recentSearches(section: Section): Flow<List<String>>
    suspend fun addSearch(section: Section, query: String)
    suspend fun removeSearch(section: Section, query: String)
}

/** The queue as it was left: shown paused when the app opens again. */
data class SavedQueue(val tracks: List<Track>, val index: Int, val positionMs: Long, val playingFrom: String, val source: PlaySource)

/** Where the player keeps its queue between runs. */
class QueueStore(private val db: EchoDatabase) {
    suspend fun load(): SavedQueue? {
        val state = db.queue().stateOnce() ?: return null
        val tracks = db.queue().itemsOnce().map { it.track.toTrack() }
        if (state.currentIndex !in tracks.indices) return null
        val source = PlaySource.entries.firstOrNull { it.name == state.playSource } ?: PlaySource.WORK
        return SavedQueue(tracks, state.currentIndex, state.positionMs, state.playingFrom, source)
    }

    suspend fun save(queue: SavedQueue) = db.queue().replace(
        queue.tracks.map { it.toFields() },
        QueueStateEntity(currentIndex = queue.index, positionMs = queue.positionMs, playingFrom = queue.playingFrom, playSource = queue.source.name),
    )

    suspend fun savePlace(index: Int, positionMs: Long) = db.queue().savePlace(index, positionMs)
    suspend fun clear() = db.queue().clear()
}

/** Playlists and liked tracks (1.7, 1.12, P.1). */
interface PlaylistRepository {
    val playlists: Flow<List<Playlist>>
    val liked: Flow<List<Track>>
    /** 1.12 Favourites: liked works. */
    val likedWorks: Flow<List<Work>>
    fun tracks(playlistId: Long): Flow<List<Track>>
    fun isLiked(trackId: String): Flow<Boolean>
    fun isWorkLiked(workId: String): Flow<Boolean>
    /** 1.12 Following: artists followed on 1.6, newest first. */
    val following: Flow<List<Artist>>
    fun isFollowing(artistId: String): Flow<Boolean>
    suspend fun setFollowing(artist: Artist, following: Boolean)

    suspend fun create(name: String): Long
    suspend fun rename(id: Long, name: String)
    suspend fun delete(id: Long)
    /** False when the playlist already has the track: a track is in a playlist once. */
    suspend fun add(playlistId: Long, track: Track): Boolean
    suspend fun move(playlistId: Long, from: Int, to: Int)
    suspend fun remove(playlistId: Long, position: Int)
    suspend fun setLiked(track: Track, liked: Boolean)
    suspend fun setWorkLiked(work: Work, liked: Boolean)
}

class RoomLibraryRepository(private val db: EchoDatabase, private val now: () -> Long = System::currentTimeMillis) : LibraryRepository {
    private val h = db.history()

    override val continueAll: Flow<List<ContinueItem>> =
        combine(h.continueListening(), h.continueReading(), h.continueWatching()) { l, r, w ->
            (l.map { it.toItem() } + r.map { it.toItem() } + w.map { it.toItem() }).sortedByDescending { it.updatedAt }
        }

    override fun continueIn(section: Section): Flow<List<ContinueItem>> = when (section) {
        Section.ASMR -> h.continueListening().map { list -> list.map { it.toItem() } }
        Section.MANGA -> h.continueReading().map { list -> list.map { it.toItem() } }
        Section.JAV, Section.HENTAI -> h.continueWatching().map { list -> list.filter { it.kind == section.kind }.map { it.toItem() } }
    }

    override fun history(section: Section): Flow<List<ContinueItem>> = when (section) {
        Section.ASMR -> h.listen().map { list -> list.map { it.toItem() } }
        Section.MANGA -> h.read().map { list -> list.map { it.toItem() } }
        Section.JAV, Section.HENTAI -> h.watch(section.kind).map { list -> list.map { it.toItem() } }
    }

    override suspend fun clearHistory(section: Section) = when (section) {
        Section.ASMR -> h.clearListen()
        Section.MANGA -> h.clearRead()
        Section.JAV, Section.HENTAI -> h.clearWatch(section.kind)
    }

    override suspend fun saveListenProgress(track: Track, workTitle: String?, positionMs: Long, durationMs: Long, finished: Boolean) {
        val title = workTitle ?: h.listenFor(track.workId).first()?.workTitle ?: track.title
        h.upsertListen(
            ListenHistoryEntity(
                workId = track.workId, sourceId = track.sourceId, trackId = track.id, workTitle = title,
                trackTitle = track.title, artist = track.artist, coverUrl = track.coverUrl, positionMs = positionMs,
                durationMs = durationMs, updatedAt = now(), finished = finished,
                startMs = track.startMs, endMs = track.endMs,
            ),
        )
    }

    override suspend fun listenPosition(track: Track): Long? =
        h.listenFor(track.workId).first()?.takeIf { it.trackId == track.id && !it.finished }?.positionMs

    override suspend fun saveWatchProgress(movie: Movie, positionMs: Long, durationMs: Long, finished: Boolean) {
        h.upsertWatch(
            WatchHistoryEntity(
                kind = WatchKind.JAV, id = movie.id, code = movie.code, title = movie.title, studio = movie.studio,
                coverUrl = movie.coverUrl, episode = null, positionMs = positionMs, durationMs = durationMs,
                updatedAt = now(), finished = finished,
            ),
        )
    }

    override suspend fun saveEpisodeProgress(title: HentaiTitle, episode: Int, positionMs: Long, durationMs: Long, finished: Boolean) {
        h.upsertWatch(
            WatchHistoryEntity(
                kind = WatchKind.HENTAI, id = title.id, code = null, title = title.title, studio = title.studio,
                // H.9 rows are 16:9: the landscape poster when the source has one.
                coverUrl = title.posterUrl ?: title.coverUrl, episode = episode, positionMs = positionMs, durationMs = durationMs,
                updatedAt = now(), finished = finished,
            ),
        )
    }

    override suspend fun saveReadProgress(gallery: Gallery, page: Int, finished: Boolean) {
        h.upsertRead(
            ReadHistoryEntity(
                galleryId = gallery.id, sourceId = Sources.threeHentai.id, title = gallery.title, artist = gallery.artist,
                coverUrl = gallery.coverUrl, page = page, pageCount = gallery.pageCount, updatedAt = now(), finished = finished,
            ),
        )
    }

    override val likedTitles: Flow<List<HentaiTitle>> = db.playlists().likedTitles().map { list ->
        list.map { HentaiTitle(it.titleId, it.title, it.studio, it.year, views = 0, coverUrl = it.coverUrl, posterUrl = it.posterUrl) }
    }
    override fun isTitleLiked(titleId: String): Flow<Boolean> = db.playlists().isTitleLiked(titleId)
    override suspend fun setTitleLiked(title: HentaiTitle, liked: Boolean) {
        if (!liked) return db.playlists().unlikeTitle(title.id)
        db.playlists().likeTitle(
            LikedTitleEntity(title.id, Sources.hanime.id, title.title, title.studio, title.year, title.coverUrl, title.posterUrl, now()),
        )
    }

    override val bookmarks: Flow<List<Gallery>> = db.playlists().bookmarks().map { list ->
        list.map {
            Gallery(
                it.galleryId, it.title, it.artist, it.pageCount, it.language, coverUrl = it.coverUrl,
                coverFallbacks = it.coverUrl?.let(ThreehentaiMappers::savedCoverFallbacks).orEmpty(),
            )
        }
    }
    override fun isBookmarked(galleryId: String): Flow<Boolean> = db.playlists().isBookmarked(galleryId)
    override suspend fun setBookmarked(gallery: Gallery, bookmarked: Boolean) {
        if (!bookmarked) return db.playlists().removeBookmark(gallery.id)
        db.playlists().bookmark(
            BookmarkedGalleryEntity(
                gallery.id, Sources.threeHentai.id, gallery.title, gallery.artist, gallery.coverUrl, gallery.pageCount, gallery.language, now(),
            ),
        )
    }

    override suspend fun removeHistory(section: Section, id: String) = when (section) {
        Section.ASMR -> h.removeListen(id)
        Section.MANGA -> h.removeRead(id)
        Section.JAV, Section.HENTAI -> h.removeWatch(section.kind, id)
    }

    override fun recentSearches(section: Section): Flow<List<String>> =
        db.searchHistory().recent(section.name).map { list -> list.map { it.query } }

    override suspend fun addSearch(section: Section, query: String) {
        if (query.isNotBlank()) db.searchHistory().add(SearchHistoryEntity(section.name, query.trim(), now()))
    }

    override suspend fun removeSearch(section: Section, query: String) = db.searchHistory().remove(section.name, query)

    private val Section.kind get() = if (this == Section.HENTAI) WatchKind.HENTAI else WatchKind.JAV
}

class RoomPlaylistRepository(private val db: EchoDatabase, private val now: () -> Long = System::currentTimeMillis) : PlaylistRepository {
    private val dao = db.playlists()

    override val playlists: Flow<List<Playlist>> = dao.playlists().map { list ->
        list.map { Playlist(it.id, it.name, it.trackCount, it.coverUrl) }
    }
    override val liked: Flow<List<Track>> = dao.liked().map { list -> list.map { it.track.toTrack() } }
    override val likedWorks: Flow<List<Work>> = dao.likedWorks().map { list ->
        list.map { Work(id = it.workId, title = it.title, circle = it.circle, coverUrl = it.coverUrl) }
    }
    override fun tracks(playlistId: Long): Flow<List<Track>> = dao.tracks(playlistId).map { list -> list.map { it.track.toTrack() } }
    override fun isLiked(trackId: String): Flow<Boolean> = dao.isLiked(trackId)
    override fun isWorkLiked(workId: String): Flow<Boolean> = dao.isWorkLiked(workId)
    override val following: Flow<List<Artist>> = dao.followed().map { list ->
        list.map { Artist(it.artistId, it.name, 0, it.imageUrl, if (it.circle) ArtistKind.CIRCLE else ArtistKind.VOICE_ACTOR) }
    }
    override fun isFollowing(artistId: String): Flow<Boolean> = dao.isFollowed(artistId)
    override suspend fun setFollowing(artist: Artist, following: Boolean) {
        if (following) dao.follow(FollowedArtistEntity(artist.id, artist.name, artist.kind == ArtistKind.CIRCLE, artist.imageUrl, now())) else dao.unfollow(artist.id)
    }

    override suspend fun create(name: String): Long = dao.insert(PlaylistEntity(name = name, createdAt = now()))
    override suspend fun rename(id: Long, name: String) = dao.rename(id, name)
    override suspend fun delete(id: Long) = dao.delete(id)
    override suspend fun add(playlistId: Long, track: Track) = dao.add(playlistId, track.toFields())
    override suspend fun move(playlistId: Long, from: Int, to: Int) = dao.move(playlistId, from, to)
    override suspend fun remove(playlistId: Long, position: Int) = dao.remove(playlistId, position)
    override suspend fun setWorkLiked(work: Work, liked: Boolean) {
        if (liked) dao.likeWork(LikedWorkEntity(work.id, work.title, work.circle, work.coverUrl, now())) else dao.unlikeWork(work.id)
    }

    override suspend fun setLiked(track: Track, liked: Boolean) {
        if (liked) dao.like(LikedTrackEntity(track.id, track.toFields(), now())) else dao.unlike(track.id)
    }
}

private fun ListenHistoryEntity.toItem() = ContinueItem(
    section = Section.ASMR, id = workId, title = workTitle, subtitle = listOf(trackTitle, artist).filter { it.isNotEmpty() }.joinToString(" · "), coverUrl = coverUrl,
    positionMs = positionMs, durationMs = durationMs, updatedAt = updatedAt, finished = finished,
    track = Track(trackId, workId, sourceId, trackTitle, artist, coverUrl, durationMs, startMs, endMs),
)

private fun ReadHistoryEntity.toItem() = ContinueItem(
    section = Section.MANGA, id = galleryId, title = title, subtitle = artist, coverUrl = coverUrl, coverFallbacks = coverUrl?.let(ThreehentaiMappers::savedCoverFallbacks).orEmpty(),
    page = page, pageCount = pageCount, updatedAt = updatedAt, finished = finished,
)

private fun WatchHistoryEntity.toItem() = ContinueItem(
    section = if (kind == WatchKind.HENTAI) Section.HENTAI else Section.JAV, id = id, title = title, code = code,
    subtitle = studio, coverUrl = coverUrl, positionMs = positionMs, durationMs = durationMs, updatedAt = updatedAt, finished = finished,
    episode = episode,
)

internal fun TrackFields.toTrack() = Track(trackId, workId, sourceId, title, artist, coverUrl, durationMs, startMs, endMs)
internal fun Track.toFields() = TrackFields(id, workId, sourceId, title, artist, coverUrl, durationMs, startMs, endMs)
