package app.echo.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/* Room tables, design.md §9.3. Times are epoch millis. */

/** A track listened to (one row per work: the last track played). */
@Entity(tableName = "history_listen")
data class ListenHistoryEntity(
    @PrimaryKey val workId: String,
    val sourceId: String,
    val trackId: String,
    val workTitle: String,
    val trackTitle: String,
    val artist: String,
    val coverUrl: String?,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val finished: Boolean,
    /** The track's chapter in one long file (jasmr, jnet), so Continue resumes in the right place. Since v2. */
    val startMs: Long? = null,
    val endMs: Long? = null,
)

/** A gallery read. */
@Entity(tableName = "history_read")
data class ReadHistoryEntity(
    @PrimaryKey val galleryId: String,
    val sourceId: String,
    val title: String,
    val artist: String?,
    val coverUrl: String?,
    val page: Int,
    val pageCount: Int,
    val updatedAt: Long,
    val finished: Boolean,
)

enum class WatchKind { JAV, HENTAI }

/** A movie (JAV) or episode (Hentai) watched. */
@Entity(tableName = "history_watch", primaryKeys = ["kind", "id"])
data class WatchHistoryEntity(
    val kind: WatchKind,
    val id: String,
    val code: String?,
    val title: String,
    val studio: String?,
    val coverUrl: String?,
    val episode: Int?,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val finished: Boolean,
)

enum class PlaylistPrivacy { PRIVATE, PUBLIC }

@Entity(tableName = "playlist")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Not used any more (playlists are only ever on this device); kept so the table stays as it is. */
    val privacy: PlaylistPrivacy = PlaylistPrivacy.PRIVATE,
    val createdAt: Long,
)

/** The track fields stored wherever a track is saved (playlist, liked, queue). */
data class TrackFields(
    val trackId: String,
    val workId: String,
    val sourceId: String,
    val title: String,
    val artist: String,
    val coverUrl: String?,
    val durationMs: Long,
    /** A chapter inside one long file (jasmr, jnet): where it starts and ends in that file. Since v2. */
    val startMs: Long? = null,
    val endMs: Long? = null,
)

@Entity(
    tableName = "playlist_track",
    primaryKeys = ["playlistId", "position"],
    foreignKeys = [ForeignKey(PlaylistEntity::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE)],
    // A track is in a playlist once.
    indices = [Index("playlistId"), Index("playlistId", "trackId", unique = true)],
)
data class PlaylistTrackEntity(
    val playlistId: Long,
    val position: Int,
    @androidx.room.Embedded val track: TrackFields,
)

@Entity(tableName = "liked_track")
data class LikedTrackEntity(
    @PrimaryKey val trackId: String,
    @androidx.room.Embedded(prefix = "t_") val track: TrackFields,
    val likedAt: Long,
)

@Entity(tableName = "queue_item")
data class QueueItemEntity(
    @PrimaryKey val position: Int,
    @androidx.room.Embedded val track: TrackFields,
)

/** Single row (id = 0): where playback is in the queue. */
@Entity(tableName = "queue_state")
data class QueueStateEntity(
    @PrimaryKey val id: Int = 0,
    val currentIndex: Int,
    val positionMs: Long,
    val playingFrom: String,
    /** PlaySource: "PLAYING FROM WORK". */
    @androidx.room.ColumnInfo(defaultValue = "WORK") val playSource: String = "WORK",
)

/** A gallery bookmarked on 2.5. */
@Entity(tableName = "bookmarked_gallery")
data class BookmarkedGalleryEntity(
    @PrimaryKey val galleryId: String,
    val sourceId: String,
    val title: String,
    val artist: String?,
    val coverUrl: String?,
    val pageCount: Int,
    val language: String,
    val savedAt: Long,
)

/** An artist followed on 1.6. */
@Entity(tableName = "followed_artist")
data class FollowedArtistEntity(@PrimaryKey val artistId: String, val name: String, val circle: Boolean, val imageUrl: String?, val followedAt: Long)

/** A liked work (1.5 like toggle). */
@Entity(tableName = "liked_work")
data class LikedWorkEntity(
    @PrimaryKey val workId: String,
    val title: String,
    val circle: String,
    val coverUrl: String?,
    val likedAt: Long,
)

/** A Hentai title liked on H.7 (H.9 Liked). */
@Entity(tableName = "liked_title")
data class LikedTitleEntity(
    @PrimaryKey val titleId: String,
    val sourceId: String,
    val title: String,
    val studio: String,
    val year: Int,
    val coverUrl: String?,
    val posterUrl: String?,
    val likedAt: Long,
)

/** 2.8 "For this gallery" overrides of the reader defaults. Null = use the default. */
@Entity(tableName = "reader_prefs")
data class ReaderPrefsEntity(
    @PrimaryKey val galleryId: String,
    val mode: String?,
    val tapZones: String?,
    val scaleType: String?,
    val cropBorders: Boolean?,
    val dualPage: Boolean?,
)

@Entity(tableName = "search_history", primaryKeys = ["section", "query"])
data class SearchHistoryEntity(
    val section: String,
    val query: String,
    val searchedAt: Long,
)

/** An Ask Nekohub chat (AI.7). [sections] is a comma list of section names; [id] is the app's chat id. */
@Entity(tableName = "ask_chat")
data class AskChatEntity(
    @PrimaryKey val id: Long,
    val title: String,
    val sections: String,
    val note: String?,
    val updatedAt: Long,
)

/** One question and its answer (a JSON snapshot written and read by `:app`). */
@Entity(
    tableName = "ask_turn",
    primaryKeys = ["chatId", "position"],
    foreignKeys = [ForeignKey(entity = AskChatEntity::class, parentColumns = ["id"], childColumns = ["chatId"], onDelete = ForeignKey.CASCADE)],
)
data class AskTurnEntity(
    val chatId: Long,
    val position: Int,
    val question: String,
    val answer: String,
)
