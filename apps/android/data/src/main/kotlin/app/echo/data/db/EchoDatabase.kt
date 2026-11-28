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
        QueueItemEntity::class, QueueStateEntity::class, ReaderPrefsEntity::class, SearchHistoryEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class EchoDatabase : RoomDatabase() {
    abstract fun history(): HistoryDao
    abstract fun playlists(): PlaylistDao
    abstract fun queue(): QueueDao
    abstract fun readerPrefs(): ReaderPrefsDao
    abstract fun searchHistory(): SearchHistoryDao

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

        /** Every migration, oldest first. */
        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2)

        /** For tests and previews. */
        fun inMemory(context: Context): EchoDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, EchoDatabase::class.java).allowMainThreadQueries().build()
    }
}
