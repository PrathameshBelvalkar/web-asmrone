package app.echo.core.model

import app.echo.core.model.jav.JavIdolCard
import app.echo.core.model.jav.JavRankedEntry
import app.echo.core.model.music.Album
import app.echo.core.model.music.Artist
import app.echo.core.model.music.EchoDate
import app.echo.core.model.music.EchoMediaItem
import app.echo.core.model.music.ImageHolder
import app.echo.core.model.music.Playable
import app.echo.core.model.music.Shelf
import app.echo.core.model.music.Streamable
import app.echo.core.model.music.StreamRequest
import app.echo.core.model.music.Track
import app.echo.core.model.music.durationString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Calendar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ModelJsonTest {
    private fun encode(value: EchoMediaItem): JsonObject = EchoJson.encodeToJsonElement(EchoMediaItem.serializer(), value).jsonObject

    @Test
    fun `defaults are the TypeScript factories' defaults`() {
        val cover = ImageHolder.fromUrl("https://img/c.jpg")
        val album = Album(id = "a", title = "A", cover = cover)
        assertEquals(cover, album.background) // background = cover
        assertEquals(true, album.isSaveable)
        assertEquals(false, album.isFollowable)
        val track = Track(id = "t", title = "T")
        assertEquals(Playable.Yes, track.isPlayable)
        assertEquals(true, track.isLikeable)
        assertEquals(true, track.isHideable)
        assertEquals(true, Artist(id = "r", name = "R").isFollowable)
    }

    @Test
    fun `every media item carries its kind, nested ones too`() {
        val track = Track(id = "t", title = "T", album = Album(id = "a", title = "A"), artists = listOf(Artist(id = "r", name = "R")))
        val json = encode(track)
        assertEquals("Track", json["kind"]?.jsonPrimitive?.content)
        assertEquals("Album", json["album"]!!.jsonObject["kind"]?.jsonPrimitive?.content)
        assertEquals("Yes", json["isPlayable"]!!.jsonObject["kind"]?.jsonPrimitive?.content)
        val decoded = EchoJson.decodeFromJsonElement(EchoMediaItem.serializer(), json)
        assertEquals(track, decoded)
        assertFailsWith<Exception> {
            EchoJson.decodeFromString(EchoMediaItem.serializer(), """{"kind":"Podcast","id":"x"}""")
        }
    }

    @Test
    fun `image holders and shelves use the TypeScript tags`() {
        val image = EchoJson.encodeToJsonElement(ImageHolder.serializer(), ImageHolder.fromUrl("https://i/x.jpg")).jsonObject
        assertEquals("NetworkRequest", image["kind"]?.jsonPrimitive?.content)
        assertEquals("GET", image["request"]!!.jsonObject["method"]?.jsonPrimitive?.content)
        val shelf = Shelf.Items(id = "s", title = "S", list = listOf(Album(id = "a", title = "A")))
        val json = EchoJson.encodeToJsonElement(Shelf.serializer(), shelf).jsonObject
        assertEquals("Items", json["shelfKind"]?.jsonPrimitive?.content)
        assertNull(json["more"]) // a loader, not data
        assertEquals(shelf, EchoJson.decodeFromJsonElement(Shelf.serializer(), json))
    }

    @Test
    fun `ranked entries are tagged by type, like the TypeScript union`() {
        val entry: JavRankedEntry = JavRankedEntry.Idol(1, JavIdolCard("yua-mikami", "Yua Mikami", null, 30))
        val json = Json.parseToJsonElement(EchoJson.encodeToString(JavRankedEntry.serializer(), entry)).jsonObject
        assertEquals(setOf("type", "rank", "idol"), json.keys)
        assertEquals("idol", json["type"]?.jsonPrimitive?.content)
    }

    @Test
    fun `stream requests and server streamables`() {
        val chapter = StreamRequest("https://x/a.m4a", startMs = 60_000, endMs = 120_000)
        assertEquals(StreamRequest.Type.PROGRESSIVE, chapter.type)
        assertEquals(chapter, EchoJson.decodeFromString(StreamRequest.serializer(), EchoJson.encodeToString(StreamRequest.serializer(), chapter)))
        val s = Streamable.server("id", 0)
        assertEquals(listOf(s), Track(id = "t", title = "T", streamables = listOf(s)).servers)
    }

    @Test
    fun `subtitles and durations match the Kotlin extension API`() {
        assertEquals("01:05", durationString(65_000))
        assertEquals("01:00:00", durationString(3_600_000))
        val artists = listOf(Artist(id = "1", name = "A"), Artist(id = "2", name = "B"))
        assertEquals("01:05 • A, B", Track(id = "t", title = "T", duration = 65_000, artists = artists).subtitleWithOutE)
        assertEquals("🅴 A, B", Track(id = "t", title = "T", artists = artists, isExplicit = true).subtitleWithE)
        assertNull(Track(id = "t", title = "T").subtitleWithOutE)
        assertEquals("A, B", Album(id = "a", title = "A", artists = artists).subtitleWithOutE)
    }

    @Test
    fun `dates keep the current time of day, as the Kotlin Date does`() {
        val now = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 28, 13, 45, 10) }
        val date = Calendar.getInstance().apply { timeInMillis = EchoDate.of(2024, 1, 2, now).epochTimeMs }
        assertEquals(listOf(2024, Calendar.JANUARY, 2, 13, 45), listOf(Calendar.YEAR, Calendar.MONTH, Calendar.DAY_OF_MONTH, Calendar.HOUR_OF_DAY, Calendar.MINUTE).map(date::get))
    }
}
