package app.echo.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** `echo.db` (design.md §9.3). Bump [version] and add a migration for every schema change. */
@Database(
    entities = [
        ListenHistoryEntity::class, ReadHistoryEntity::class, WatchHistoryEntity::class,
        PlaylistEntity::class, PlaylistTrackEntity::class, LikedTrackEntity::class, LikedWorkEntity::class,
        QueueItemEntity::class, QueueStateEntity::class, FollowedArtistEntity::class, BookmarkedGalleryEntity::class, LikedTitleEntity::class, ReaderPrefsEntity::class, SearchHistoryEntity::class,
        AskChatEntity::class, AskTurnEntity::class,
    ],
    version = 7,
    exportSchema = true,
)
abstract class EchoDatabase : RoomDatabase() {
    abstract fun history(): HistoryDao
    abstract fun playlists(): PlaylistDao
    abstract fun queue(): QueueDao
    abstract fun readerPrefs(): ReaderPrefsDao
    abstract fun searchHistory(): SearchHistoryDao
    abstract fun askChats(): AskChatDao

    companion object {
        fun create(context: Context): EchoDatabase =
            Room.databaseBuilder(context.applicationContext, EchoDatabase::class.java, "echo.db")
                .addMigrations(*MIGRATIONS)
                .build()

        /**
         * v2: a saved track keeps its chapter offsets (`startMs`, `endMs`; null for a whole file), in every table that
         * stores tracks (playlists, liked, queue, listen history). Existing rows get null: whole-file tracks.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf(
                    "playlist_track" to "", "queue_item" to "", "history_listen" to "", "liked_track" to "t_",
                ).forEach { (table, prefix) ->
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `${prefix}startMs` INTEGER")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `${prefix}endMs` INTEGER")
                }
            }
        }

        /** v3: a track is in a playlist once. Of a track added twice, the first place is kept. */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "DELETE FROM `playlist_track` WHERE EXISTS (SELECT 1 FROM `playlist_track` f WHERE f.playlistId = `playlist_track`.playlistId " +
                        "AND f.trackId = `playlist_track`.trackId AND f.position < `playlist_track`.position)",
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_playlist_track_playlistId_trackId` ON `playlist_track` (`playlistId`, `trackId`)",
                )
            }
        }

        /** v4: followed artists (1.6), and where the saved queue came from. */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `followed_artist` (`artistId` TEXT NOT NULL, `name` TEXT NOT NULL, `circle` INTEGER NOT NULL, " +
                        "`imageUrl` TEXT, `followedAt` INTEGER NOT NULL, PRIMARY KEY(`artistId`))",
                )
                db.execSQL("ALTER TABLE `queue_state` ADD COLUMN `playSource` TEXT NOT NULL DEFAULT 'WORK'")
            }
        }

        /** v5: bookmarked galleries (2.5). */
        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bookmarked_gallery` (`galleryId` TEXT NOT NULL, `sourceId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                        "`artist` TEXT, `coverUrl` TEXT, `pageCount` INTEGER NOT NULL, `language` TEXT NOT NULL, `savedAt` INTEGER NOT NULL, PRIMARY KEY(`galleryId`))",
                )
            }
        }

        /** v6: liked Hentai titles (H.7 like, H.9 Liked). */
        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `liked_title` (`titleId` TEXT NOT NULL, `sourceId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                        "`studio` TEXT NOT NULL, `year` INTEGER NOT NULL, `coverUrl` TEXT, `posterUrl` TEXT, `likedAt` INTEGER NOT NULL, PRIMARY KEY(`titleId`))",
                )
            }
        }

        /** v7: Ask Nekohub chats (AI.7), each turn's answer as a JSON snapshot. */
        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ask_chat` (`id` INTEGER NOT NULL, `title` TEXT NOT NULL, `sections` TEXT NOT NULL, " +
                        "`note` TEXT, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ask_turn` (`chatId` INTEGER NOT NULL, `position` INTEGER NOT NULL, `question` TEXT NOT NULL, " +
                        "`answer` TEXT NOT NULL, PRIMARY KEY(`chatId`, `position`), FOREIGN KEY(`chatId`) REFERENCES `ask_chat`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
            }
        }

        /** Every migration, oldest first. */
        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)

        /** For tests and previews. */
        fun inMemory(context: Context): EchoDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, EchoDatabase::class.java).allowMainThreadQueries().build()
    }
}
