package app.echo.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.echo.data.db.EchoDatabase
import app.echo.data.model.Artist
import app.echo.data.model.ArtistKind
import app.echo.data.model.Gallery
import app.echo.data.model.Section
import app.echo.data.repository.PlaySource
import app.echo.data.repository.QueueStore
import app.echo.data.repository.SavedQueue
import app.echo.data.model.Track
import app.echo.data.repository.RoomLibraryRepository
import app.echo.data.repository.RoomPlaylistRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Room migrations on a real database file: a v1 database is built from the committed schema (`schemas/…/1.json`),
 * filled, then opened by the current Room, which runs the migrations and fails if the result differs from the
 * current schema in any table, column or index.
 */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val file: File = context.getDatabasePath("migration-test.db").also { it.parentFile?.mkdirs(); it.delete() }
    private var room: EchoDatabase? = null

    @After fun close() {
        room?.close()
        context.deleteDatabase(file.name)
    }

    /** Creates the database as version [version] of the exported schema left it. */
    private fun createAt(version: Int, fill: SQLiteDatabase.() -> Unit) {
        val schema = JSONObject(File("schemas/app.echo.data.db.EchoDatabase/$version.json").readText()).getJSONObject("database")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i)
                val table = e.getString("tableName")
                db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = e.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.fill()
            db.version = version
        }
    }

    private fun openCurrent(): EchoDatabase =
        Room.databaseBuilder(context, EchoDatabase::class.java, file.absolutePath)
            .addMigrations(*EchoDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
            .also { room = it }

    @Test
    fun `1 to 2 keeps every saved track and adds empty chapter offsets`() = runTest {
        createAt(1) {
            execSQL("INSERT INTO playlist (id, name, privacy, createdAt) VALUES (1, 'Sleep', 'PRIVATE', 10)")
            execSQL(
                "INSERT INTO playlist_track (playlistId, position, trackId, workId, sourceId, title, artist, coverUrl, durationMs) " +
                    "VALUES (1, 0, 't1', 'w1', 'asmrone', 'Opening', 'Circle Aoi', NULL, 1000)",
            )
            execSQL(
                "INSERT INTO liked_track (trackId, likedAt, t_trackId, t_workId, t_sourceId, t_title, t_artist, t_coverUrl, t_durationMs) " +
                    "VALUES ('t2', 20, 't2', 'w2', 'jasmr', 'Rain', 'Studio', NULL, 2000)",
            )
            execSQL(
                "INSERT INTO queue_item (position, trackId, workId, sourceId, title, artist, coverUrl, durationMs) " +
                    "VALUES (0, 't3', 'w3', 'jnet', 'Tapping', 'Circle', NULL, 3000)",
            )
            execSQL(
                "INSERT INTO history_listen (workId, sourceId, trackId, workTitle, trackTitle, artist, coverUrl, positionMs, durationMs, updatedAt, finished) " +
                    "VALUES ('w4', 'asmrone', 't4', 'Work', 'Goodnight', 'Circle', NULL, 500, 4000, 30, 0)",
            )
        }

        val db = openCurrent() // runs MIGRATION_1_2, then Room checks the schema
        val playlists = RoomPlaylistRepository(db) { 0 }
        val library = RoomLibraryRepository(db) { 0 }

        val inPlaylist = playlists.tracks(1).first().single()
        assertEquals(Track("t1", "w1", "asmrone", "Opening", "Circle Aoi", null, 1000), inPlaylist)
        assertNull(inPlaylist.startMs)
        assertEquals(Track("t2", "w2", "jasmr", "Rain", "Studio", null, 2000), playlists.liked.first().single())
        assertEquals(Track("t4", "w4", "asmrone", "Goodnight", "Circle", null, 4000), library.continueIn(Section.ASMR).first().single().track)
        db.openHelper.readableDatabase.query("SELECT trackId, startMs, endMs FROM queue_item").use {
            it.moveToFirst()
            assertEquals("t3", it.getString(0))
            assertEquals(true, it.isNull(1) && it.isNull(2))
        }
    }

    @Test
    fun `2 to 3 leaves a track that was added twice in once, and the rest can be reordered and removed`() = runTest {
        createAt(2) {
            execSQL("INSERT INTO playlist (id, name, privacy, createdAt) VALUES (7, 'Milf', 'PRIVATE', 10), (8, 'Other', 'PUBLIC', 11)")
            listOf("7, 0, 'a'", "7, 1, 'a'", "7, 2, 'b'", "7, 3, 'a'", "7, 4, 'c'", "8, 0, 'a'").forEach {
                execSQL("INSERT INTO playlist_track (playlistId, position, trackId, workId, sourceId, title, artist, durationMs) VALUES ($it, 'w', 'asmrone', 't', 'A', 1000)")
            }
        }
        val playlists = RoomPlaylistRepository(openCurrent()) { 0 }
        assertEquals(listOf("a", "b", "c"), playlists.tracks(7).first().map { it.id })
        assertEquals(listOf("a"), playlists.tracks(8).first().map { it.id })
        playlists.remove(7, position = 1) // the second row on screen
        assertEquals(listOf("a", "c"), playlists.tracks(7).first().map { it.id })
        playlists.move(7, 0, 1)
        assertEquals(listOf("c", "a"), playlists.tracks(7).first().map { it.id })
    }

    @Test
    fun `3 to 4 keeps the saved queue, and adds followed artists`() = runTest {
        createAt(3) {
            execSQL("INSERT INTO queue_item (position, trackId, workId, sourceId, title, artist, durationMs) VALUES (0, 'a', 'w', 'asmrone', 't', 'A', 1000)")
            execSQL("INSERT INTO queue_state (id, currentIndex, positionMs, playingFrom) VALUES (0, 0, 500, 'Work')")
        }
        val db = openCurrent()
        val queue = QueueStore(db)
        assertEquals(SavedQueue(listOf(Track("a", "w", "asmrone", "t", "A", null, 1000)), 0, 500, "Work", PlaySource.WORK), queue.load())
        queue.save(SavedQueue(listOf(Track("b", "w", "asmrone", "t", "A", null, 1000)), 0, 10, "Mix", PlaySource.PLAYLIST))
        queue.savePlace(0, 99)
        assertEquals(99L, queue.load()?.positionMs)
        assertEquals(PlaySource.PLAYLIST, queue.load()?.source)
        queue.clear()
        assertNull(queue.load())
        val playlists = RoomPlaylistRepository(db) { 0 }
        val artist = Artist("circle:X", "X", 0, kind = ArtistKind.CIRCLE)
        playlists.setFollowing(artist, true)
        assertEquals(listOf(artist), playlists.following.first())
        assertEquals(true, playlists.isFollowing("circle:X").first())
        playlists.setFollowing(artist, false)
        assertEquals(emptyList<Artist>(), playlists.following.first())
    }

    @Test
    fun `4 to 5 adds gallery bookmarks`() = runTest {
        createAt(4) {}
        var now = 0L
        val library = RoomLibraryRepository(openCurrent()) { ++now }
        val first = Gallery("1", "One", "Artist", 20, "EN", coverUrl = "https://x/1.jpg")
        val second = Gallery("2", "Two", null, 5, "")
        library.setBookmarked(first, true)
        library.setBookmarked(second, true)
        assertEquals(listOf(second, first), library.bookmarks.first().map { it.copy(coverFallbacks = emptyList()) })
        assertEquals(true, library.isBookmarked("1").first())
        library.setBookmarked(first, false)
        assertEquals(listOf(second), library.bookmarks.first())
        assertEquals(false, library.isBookmarked("1").first())
    }

    @Test
    fun `5 to 6 adds liked Hentai titles`() = runTest {
        createAt(5) {}
        var now = 0L
        val library = RoomLibraryRepository(openCurrent()) { ++now }
        val first = app.echo.data.model.HentaiTitle("ane-koi-1", "Ane Koi 1", "Studio", 2014, views = 0, coverUrl = "https://x/c.jpg", posterUrl = "https://x/p.jpg")
        val second = app.echo.data.model.HentaiTitle("ane-koi-2", "Ane Koi 2", "Studio", 2015, views = 0)
        library.setTitleLiked(first, true)
        library.setTitleLiked(second, true)
        assertEquals(listOf(second, first), library.likedTitles.first())
        assertEquals(true, library.isTitleLiked("ane-koi-1").first())
        library.setTitleLiked(first, false)
        assertEquals(listOf(second), library.likedTitles.first())
        assertEquals(false, library.isTitleLiked("ane-koi-1").first())
    }

    @Test
    fun `6 to 7 adds Ask Nekohub chats, saved whole and deleted with their turns`() = runTest {
        createAt(6) {}
        val chats = app.echo.data.repository.RoomAskChatRepository(openCurrent())
        val chat = app.echo.data.repository.StoredAskChat(
            id = 7, title = "rain", sections = listOf("ASMR"), note = null, updatedAt = 1,
            turns = listOf(app.echo.data.repository.StoredAskTurn("rain", "{}"), app.echo.data.repository.StoredAskTurn("only binaural", "{}")),
        )
        chats.save(chat)
        assertEquals(listOf(chat), chats.chats.first())
        chats.save(chat.copy(turns = chat.turns.take(1), updatedAt = 2))
        assertEquals(1, chats.chats.first().single().turns.size)
        chats.delete(7)
        assertEquals(emptyList<Any>(), chats.chats.first())
    }

    @Test
    fun `a chapter keeps its offsets in a playlist and in liked tracks`() = runTest {
        val db = openCurrent()
        val playlists = RoomPlaylistRepository(db) { 0 }
        val chapter = Track("jasmr:151994#2", "jasmr:151994", "jasmr", "Part 2", "Circle", null, 60_000, startMs = 120_000, endMs = 180_000)
        val id = playlists.create("Chapters")
        playlists.add(id, chapter)
        playlists.setLiked(chapter, true)
        assertEquals(chapter, playlists.tracks(id).first().single())
        assertEquals(chapter, playlists.liked.first().single())
    }
}
