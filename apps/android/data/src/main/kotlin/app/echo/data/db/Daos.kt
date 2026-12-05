package app.echo.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface HistoryDao {
    @Upsert suspend fun upsertListen(entry: ListenHistoryEntity)
    @Upsert suspend fun upsertRead(entry: ReadHistoryEntity)
    @Upsert suspend fun upsertWatch(entry: WatchHistoryEntity)

    @Query("SELECT * FROM history_listen ORDER BY updatedAt DESC")
    fun listen(): Flow<List<ListenHistoryEntity>>

    @Query("SELECT * FROM history_listen WHERE finished = 0 ORDER BY updatedAt DESC LIMIT :limit")
    fun continueListening(limit: Int = 20): Flow<List<ListenHistoryEntity>>

    @Query("SELECT * FROM history_listen WHERE workId = :workId")
    fun listenFor(workId: String): Flow<ListenHistoryEntity?>

    @Query("SELECT * FROM history_read ORDER BY updatedAt DESC")
    fun read(): Flow<List<ReadHistoryEntity>>

    @Query("SELECT * FROM history_read WHERE finished = 0 ORDER BY updatedAt DESC LIMIT :limit")
    fun continueReading(limit: Int = 20): Flow<List<ReadHistoryEntity>>

    @Query("SELECT * FROM history_read WHERE galleryId = :galleryId")
    fun readFor(galleryId: String): Flow<ReadHistoryEntity?>

    @Query("SELECT * FROM history_watch WHERE kind = :kind ORDER BY updatedAt DESC")
    fun watch(kind: WatchKind): Flow<List<WatchHistoryEntity>>

    @Query("SELECT * FROM history_watch ORDER BY updatedAt DESC")
    fun watchAll(): Flow<List<WatchHistoryEntity>>

    @Query("SELECT * FROM history_watch WHERE finished = 0 ORDER BY updatedAt DESC LIMIT :limit")
    fun continueWatching(limit: Int = 20): Flow<List<WatchHistoryEntity>>

    @Query("DELETE FROM history_listen WHERE workId = :workId") suspend fun removeListen(workId: String)
    @Query("DELETE FROM history_read WHERE galleryId = :galleryId") suspend fun removeRead(galleryId: String)
    @Query("DELETE FROM history_listen") suspend fun clearListen()
    @Query("DELETE FROM history_read") suspend fun clearRead()
    @Query("DELETE FROM history_watch WHERE kind = :kind") suspend fun clearWatch(kind: WatchKind)
    @Query("DELETE FROM history_watch WHERE kind = :kind AND id = :id") suspend fun removeWatch(kind: WatchKind, id: String)
}

/** A playlist with its track count and its first track's cover, for 1.12. */
data class PlaylistSummary(val id: Long, val name: String, val createdAt: Long, val trackCount: Int, val coverUrl: String?)

@Dao
interface PlaylistDao {
    @Insert suspend fun insert(playlist: PlaylistEntity): Long

    @Query("UPDATE playlist SET name = :name WHERE id = :id") suspend fun rename(id: Long, name: String)

    @Query("DELETE FROM playlist WHERE id = :id") suspend fun delete(id: Long)

    @Query(
        "SELECT p.id, p.name, p.createdAt, COUNT(t.position) AS trackCount, " +
            "(SELECT c.coverUrl FROM playlist_track c WHERE c.playlistId = p.id ORDER BY c.position LIMIT 1) AS coverUrl FROM playlist p " +
            "LEFT JOIN playlist_track t ON t.playlistId = p.id GROUP BY p.id ORDER BY p.createdAt",
    )
    fun playlists(): Flow<List<PlaylistSummary>>

    @Query("SELECT * FROM playlist_track WHERE playlistId = :playlistId ORDER BY position")
    fun tracks(playlistId: Long): Flow<List<PlaylistTrackEntity>>

    @Query("SELECT COALESCE(MAX(position) + 1, 0) FROM playlist_track WHERE playlistId = :playlistId")
    suspend fun nextPosition(playlistId: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertTracks(tracks: List<PlaylistTrackEntity>)

    @Query("DELETE FROM playlist_track WHERE playlistId = :playlistId") suspend fun clearTracks(playlistId: Long)

    @Query("SELECT * FROM playlist_track WHERE playlistId = :playlistId ORDER BY position")
    suspend fun tracksOnce(playlistId: Long): List<PlaylistTrackEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM playlist_track WHERE playlistId = :playlistId AND trackId = :trackId)")
    suspend fun hasTrack(playlistId: Long, trackId: String): Boolean

    /** At the end; false when it's already in the playlist. */
    @Transaction
    suspend fun add(playlistId: Long, track: TrackFields): Boolean {
        if (hasTrack(playlistId, track.trackId)) return false
        insertTracks(listOf(PlaylistTrackEntity(playlistId, nextPosition(playlistId), track)))
        return true
    }

    /** 1.7 drag to reorder: move [from] to [to] and renumber 0…n. */
    @Transaction
    suspend fun move(playlistId: Long, from: Int, to: Int) {
        val list = tracksOnce(playlistId).toMutableList()
        if (from !in list.indices || to !in list.indices) return
        list.add(to, list.removeAt(from))
        clearTracks(playlistId)
        insertTracks(list.mapIndexed { i, t -> t.copy(position = i) })
    }

    /** The track at [index] in the list, as the screen counts (stored positions can have gaps). */
    @Transaction
    suspend fun remove(playlistId: Long, index: Int) {
        val list = tracksOnce(playlistId).filterIndexed { i, _ -> i != index }
        clearTracks(playlistId)
        insertTracks(list.mapIndexed { i, t -> t.copy(position = i) })
    }

    @Query("SELECT * FROM liked_work ORDER BY likedAt DESC") fun likedWorks(): Flow<List<LikedWorkEntity>>
    @Query("SELECT EXISTS(SELECT 1 FROM liked_work WHERE workId = :workId)") fun isWorkLiked(workId: String): Flow<Boolean>
    @Upsert suspend fun likeWork(entry: LikedWorkEntity)
    @Query("DELETE FROM liked_work WHERE workId = :workId") suspend fun unlikeWork(workId: String)

    @Query("SELECT * FROM liked_title ORDER BY likedAt DESC") fun likedTitles(): Flow<List<LikedTitleEntity>>
    @Query("SELECT EXISTS(SELECT 1 FROM liked_title WHERE titleId = :titleId)") fun isTitleLiked(titleId: String): Flow<Boolean>
    @Upsert suspend fun likeTitle(entry: LikedTitleEntity)
    @Query("DELETE FROM liked_title WHERE titleId = :titleId") suspend fun unlikeTitle(titleId: String)

    @Query("SELECT * FROM bookmarked_gallery ORDER BY savedAt DESC") fun bookmarks(): Flow<List<BookmarkedGalleryEntity>>
    @Query("SELECT EXISTS(SELECT 1 FROM bookmarked_gallery WHERE galleryId = :galleryId)") fun isBookmarked(galleryId: String): Flow<Boolean>
    @Upsert suspend fun bookmark(entry: BookmarkedGalleryEntity)
    @Query("DELETE FROM bookmarked_gallery WHERE galleryId = :galleryId") suspend fun removeBookmark(galleryId: String)

    @Query("SELECT * FROM followed_artist ORDER BY followedAt DESC") fun followed(): Flow<List<FollowedArtistEntity>>
    @Query("SELECT EXISTS(SELECT 1 FROM followed_artist WHERE artistId = :artistId)") fun isFollowed(artistId: String): Flow<Boolean>
    @Upsert suspend fun follow(entry: FollowedArtistEntity)
    @Query("DELETE FROM followed_artist WHERE artistId = :artistId") suspend fun unfollow(artistId: String)

    @Query("SELECT * FROM liked_track ORDER BY likedAt DESC") fun liked(): Flow<List<LikedTrackEntity>>
    @Query("SELECT EXISTS(SELECT 1 FROM liked_track WHERE trackId = :trackId)") fun isLiked(trackId: String): Flow<Boolean>
    @Upsert suspend fun like(entry: LikedTrackEntity)
    @Query("DELETE FROM liked_track WHERE trackId = :trackId") suspend fun unlike(trackId: String)
}

@Dao
interface QueueDao {
    @Query("SELECT * FROM queue_item ORDER BY position") fun items(): Flow<List<QueueItemEntity>>
    @Query("SELECT * FROM queue_state WHERE id = 0") fun state(): Flow<QueueStateEntity?>
    @Query("DELETE FROM queue_item") suspend fun clearItems()
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertItems(items: List<QueueItemEntity>)
    @Upsert suspend fun saveState(state: QueueStateEntity)

    @Query("SELECT * FROM queue_item ORDER BY position") suspend fun itemsOnce(): List<QueueItemEntity>
    @Query("SELECT * FROM queue_state WHERE id = 0") suspend fun stateOnce(): QueueStateEntity?
    @Query("DELETE FROM queue_state") suspend fun clearState()
    @Query("UPDATE queue_state SET currentIndex = :index, positionMs = :positionMs WHERE id = 0") suspend fun savePlace(index: Int, positionMs: Long)

    @Transaction
    suspend fun clear() {
        clearItems()
        clearState()
    }

    @Transaction
    suspend fun replace(items: List<TrackFields>, state: QueueStateEntity) {
        clearItems()
        insertItems(items.mapIndexed { i, t -> QueueItemEntity(i, t) })
        saveState(state)
    }
}

@Dao
interface ReaderPrefsDao {
    @Query("SELECT * FROM reader_prefs WHERE galleryId = :galleryId") fun forGallery(galleryId: String): Flow<ReaderPrefsEntity?>
    @Upsert suspend fun save(prefs: ReaderPrefsEntity)
    @Query("DELETE FROM reader_prefs WHERE galleryId = :galleryId") suspend fun reset(galleryId: String)
}

@Dao
interface SearchHistoryDao {
    @Query("SELECT * FROM search_history WHERE section = :section ORDER BY searchedAt DESC LIMIT :limit")
    fun recent(section: String, limit: Int = 10): Flow<List<SearchHistoryEntity>>

    @Upsert suspend fun add(entry: SearchHistoryEntity)
    @Query("DELETE FROM search_history WHERE section = :section AND `query` = :query") suspend fun remove(section: String, query: String)
    @Query("DELETE FROM search_history WHERE section = :section") suspend fun clear(section: String)
}

@Dao
interface AskChatDao {
    @Query("SELECT * FROM ask_chat ORDER BY updatedAt DESC")
    fun chats(): Flow<List<AskChatEntity>>

    @Query("SELECT * FROM ask_turn ORDER BY chatId, position")
    fun turns(): Flow<List<AskTurnEntity>>

    @Upsert
    suspend fun upsertChat(chat: AskChatEntity)

    @Insert
    suspend fun insertTurns(turns: List<AskTurnEntity>)

    @Query("DELETE FROM ask_turn WHERE chatId = :chatId")
    suspend fun deleteTurns(chatId: Long)

    /** The chat and all its turns, replacing what was stored. */
    @Transaction
    suspend fun save(chat: AskChatEntity, turns: List<AskTurnEntity>) {
        upsertChat(chat)
        deleteTurns(chat.id)
        insertTurns(turns)
    }

    @Query("DELETE FROM ask_chat WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM ask_chat")
    suspend fun deleteAll()
}
