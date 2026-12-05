package app.echo.services

import app.echo.core.SourceId
import app.echo.core.model.music.Album
import app.echo.core.model.music.AlbumFolder
import app.echo.core.model.music.Artist
import app.echo.core.model.music.AsmrSource
import app.echo.core.model.music.EchoMediaItem
import app.echo.core.model.music.Feed
import app.echo.core.model.music.Lyrics
import app.echo.core.model.music.QuickSearchItem
import app.echo.core.model.music.Shelf
import app.echo.core.model.music.SourceSettings
import app.echo.core.model.music.StreamMedia
import app.echo.core.model.music.Streamable
import app.echo.core.model.music.Track
import app.echo.core.translation.GtxTranslator
import app.echo.core.translation.ListTranslator
import app.echo.core.translation.TranslationLanguage
import app.echo.core.translation.TranslationStore
import app.echo.source.asmrone.AsmrOneSource
import app.echo.source.asmrone.AsmrTranslation
import app.echo.source.hasmr.HasmrSource
import app.echo.source.jasmr.JasmrSource
import app.echo.source.jnet.JnetSource
import okhttp3.OkHttpClient

/**
 * The four ASMR sites behind one [AsmrSource] (`extension/source-router.ts`). A call about one item goes to the
 * source that owns its id: ids of the other sources carry a prefix (`jasmr:`, `jnet:`, `hasmr:`, also on their stream
 * ids), asmr.one owns the rest. Feeds with no id (home, search, quick search) come from the source the caller picks
 * with [forSource]; called directly, they are asmr.one's.
 */
public class AsmrService(
    private val asmr: AsmrSource,
    private val jasmr: AsmrSource,
    private val jnet: AsmrSource,
    private val hasmr: AsmrSource,
) : AsmrSource {
    /** The source for feeds opened by source. Non-ASMR ids get asmr.one. */
    public fun forSource(source: SourceId): AsmrSource = when (source) {
        SourceId.JASMR -> jasmr
        SourceId.JNET -> jnet
        SourceId.HASMR -> hasmr
        else -> asmr
    }

    /** The source that owns [id]. */
    public fun byId(id: String): AsmrSource = when {
        id.startsWith(JASMR_PREFIX) -> jasmr
        id.startsWith(JNET_PREFIX) -> jnet
        id.startsWith(HASMR_PREFIX) -> hasmr
        else -> asmr
    }

    /** One settings store for every source (the translation language is shared). */
    override fun setSettings(settings: SourceSettings) {
        listOf(asmr, jasmr, jnet, hasmr).forEach { it.setSettings(settings) }
    }

    override suspend fun loadHomeFeed(): Feed<Shelf> = asmr.loadHomeFeed()
    override suspend fun loadSearchFeed(query: String): Feed<Shelf> = asmr.loadSearchFeed(query)
    override suspend fun quickSearch(query: String): List<QuickSearchItem> = asmr.quickSearch(query)

    override suspend fun loadAlbum(album: Album): Album = byId(album.id).loadAlbum(album)
    override suspend fun loadAlbumFeed(album: Album): Feed<Shelf>? = byId(album.id).loadAlbumFeed(album)
    override suspend fun loadAlbumTracks(album: Album): Feed<Track>? = byId(album.id).loadAlbumTracks(album)
    override suspend fun loadAlbumFolders(album: Album): List<AlbumFolder>? = byId(album.id).loadAlbumFolders(album)
    override suspend fun loadArtist(artist: Artist): Artist = byId(artist.id).loadArtist(artist)
    override suspend fun loadArtistFeed(artist: Artist): Feed<Shelf> = byId(artist.id).loadArtistFeed(artist)
    override suspend fun loadTrack(track: Track): Track = byId(track.id).loadTrack(track)
    override suspend fun loadStreamableMedia(streamable: Streamable): StreamMedia = byId(streamable.id).loadStreamableMedia(streamable)
    override suspend fun searchTrackLyrics(track: Track): Feed<Lyrics> = byId(track.id).searchTrackLyrics(track)
    override suspend fun loadLyrics(lyrics: Lyrics): Lyrics = byId(lyrics.id).loadLyrics(lyrics)
    override fun shareUrl(item: EchoMediaItem): String = byId(item.id).shareUrl(item)

    public companion object {
        public const val JASMR_PREFIX: String = "jasmr:"
        public const val JNET_PREFIX: String = "jnet:"
        public const val HASMR_PREFIX: String = "hasmr:"

        /**
         * The four real sources on the shared [http] client, with one shared translator (one cache for every
         * source; [store] keeps translations across restarts). [onWarning] receives the failures Node logs.
         */
        public fun create(
            http: OkHttpClient,
            store: TranslationStore? = null,
            onWarning: (String, Throwable) -> Unit = { _, _ -> },
        ): AsmrService {
            val gtx = GtxTranslator(http)
            val list = ListTranslator(gtx::translate, { onWarning("translation failed", it) }, store)
            // One title at a time (asmr.one's work page): from the store when known, else Google, then stored.
            val text: suspend (String, TranslationLanguage) -> String = { title, language ->
                store?.get(language.code, title) ?: gtx.translate(title, language).also { store?.putAll(language.code, mapOf(title to it)) }
            }
            return AsmrService(
                asmr = AsmrOneSource(http, AsmrTranslation(text, list::translate), onWarning = onWarning),
                jasmr = JasmrSource(http, list::translate, onWarning = onWarning),
                jnet = JnetSource(http, list::translate),
                hasmr = HasmrSource(http, list::translate),
            )
        }
    }
}
