package app.echo.core.hls

import app.echo.core.hls.Hls.Playlist
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HlsTest {
    // Ported from tests/unit/hls.test.ts › HLS playlist detection.
    @Test
    fun `recognises playlists by content type or by m3u8 path`() {
        assertTrue(Hls.isPlaylist("https://v.example.test/RJ1.m3u8", "application/vnd.apple.mpegurl"))
        assertTrue(Hls.isPlaylist("https://x.test/a.m3u8?token=1", null))
        assertTrue(Hls.isPlaylist("https://x.test/A.M3U8", null))
        assertFalse(Hls.isPlaylist("https://x.test/a.ts", "video/mp2t"))
        assertFalse(Hls.isPlaylist("https://x.test/a.mp4?f=.m3u8", null)) // the path decides, not the query
    }

    // Ported from tests/unit/jasmr-parsers.test.ts (readPlaylist).
    @Test
    fun `adds up a media playlist and points to the first variant of a master playlist`() {
        assertEquals(
            Playlist.Media(19.989),
            Hls.read("#EXTM3U\n#EXTINF:10.005333,\na.ts\n#EXTINF:9.984,\nb.ts\n", "https://x/p.m3u8"),
        )
        assertEquals(
            Playlist.Master("https://x/a/low/index.m3u8"),
            Hls.read("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nlow/index.m3u8\n", "https://x/a/p.m3u8"),
        )
        assertNull(Hls.read("not a playlist", "https://x/p.m3u8"))
    }

    @Test
    fun `reads CRLF playlists, absolute variants, and a master with no variant line`() {
        assertEquals(Playlist.Media(12.5), Hls.read("#EXTM3U\r\n#EXTINF:12.5,\r\nseg.ts\r\n", "https://x/p.m3u8"))
        assertEquals(
            Playlist.Master("https://cdn.test/v/hi.m3u8"),
            Hls.read("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=9\n\n# note\nhttps://cdn.test/v/hi.m3u8\n", "https://x/p.m3u8"),
        )
        assertNull(Hls.read("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=9\n", "https://x/p.m3u8"))
    }

    @Test
    fun `rounds the sum to the millisecond`() {
        val text = "#EXTM3U\n" + "#EXTINF:0.1,\ns.ts\n".repeat(3)
        assertEquals(Playlist.Media(0.3), Hls.read(text, "https://x/p.m3u8")) // 0.30000000000000004 without it
    }
}
