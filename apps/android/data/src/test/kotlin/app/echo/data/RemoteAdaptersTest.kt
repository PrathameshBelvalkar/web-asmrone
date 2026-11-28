package app.echo.data

import app.cash.turbine.test
import app.echo.core.SourceError
import app.echo.core.SourceId
import app.echo.data.model.AiSubtitleSettings
import app.echo.data.model.AsmrSettings
import app.echo.data.model.CatalogMode
import app.echo.data.model.JavSettings
import app.echo.data.model.Paged
import app.echo.data.model.PlaybackSettings
import app.echo.data.model.ReaderSettings
import app.echo.data.model.Settings
import app.echo.data.model.ThemeSettings
import app.echo.data.model.UpdateSettings
import app.echo.data.remote.AsmrRouting
import app.echo.data.remote.RemoteAsmrRepository
import app.echo.data.remote.sourceLoad
import app.echo.data.repository.ErrorKind
import app.echo.data.repository.Load
import app.echo.data.repository.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The real catalogue's adapters: scraper results and failures become the screens' Load states. */
class RemoteAdaptersTest {
    private suspend fun <T> stateOf(block: suspend () -> T?): Load<T> {
        var last: Load<T> = Load.Loading
        sourceLoad(block = block).test {
            assertEquals(Load.Loading, awaitItem())
            last = awaitItem()
            awaitComplete()
        }
        return last
    }

    @Test
    fun `every source error maps to its screen state`() = runTest {
        val cases = mapOf(
            SourceError.Offline(java.net.SocketTimeoutException("timeout")) to ErrorKind.OFFLINE,
            SourceError.NotFound() to ErrorKind.NOT_FOUND,
            SourceError.BadRequest("not part of the catalogue") to ErrorKind.NOT_FOUND,
            SourceError.Blocked() to ErrorKind.BLOCKED,
            SourceError.Busy("3hentai.to is limiting requests") to ErrorKind.BUSY,
            SourceError.Upstream(502, "bad gateway") to ErrorKind.BUSY,
            SourceError.NoVideo() to ErrorKind.NO_VIDEO,
            SourceError.NotSupported("lyrics") to ErrorKind.UNSUPPORTED,
        )
        cases.forEach { (error, kind) -> assertEquals(error::class.simpleName, Load.Error(kind), stateOf<String> { throw error }) }
    }

    @Test
    fun `results become content, nothing becomes empty`() = runTest {
        assertEquals(Load.Content("work"), stateOf { "work" })
        assertEquals(Load.Empty, stateOf<String> { null })
        assertEquals(Load.Empty, stateOf { emptyList<String>() })
        assertEquals(Load.Empty, stateOf { Paged(emptyList<String>(), page = 3, hasMore = false) })
        assertEquals(Load.Content(listOf(1)), stateOf { listOf(1) })
    }

    @Test
    fun `an unexpected failure shows as busy and is reported`() = runTest {
        val reported = mutableListOf<Throwable>()
        val bug = IllegalStateException("parser no longer understands the page")
        sourceLoad<String>(onUnexpected = { reported += it }) { throw bug }.test {
            awaitItem()
            assertEquals(Load.Error(ErrorKind.BUSY), awaitItem())
            awaitComplete()
        }
        assertSame(bug, reported.single())
    }

    @Test
    fun `cancellation is not swallowed`() = runTest {
        sourceLoad<String> { throw CancellationException("left the screen") }.test {
            awaitItem()
            assertTrue(awaitError() is CancellationException)
        }
    }

    @Test
    fun `ids route to their owner by prefix, like source-router ts`() {
        assertEquals(SourceId.JASMR, AsmrRouting.ownerOf("jasmr:151994"))
        assertEquals(SourceId.JNET, AsmrRouting.ownerOf("jnet:RJ01670247#2"))
        assertEquals(SourceId.HASMR, AsmrRouting.ownerOf("hasmr:rj01742594"))
        assertEquals(SourceId.ASMRONE, AsmrRouting.ownerOf("123456"))
        assertEquals(SourceId.ASMRONE, AsmrRouting.ownerOf("jasmr151994")) // no colon, no prefix
    }

    @Test
    fun `feeds use the source picked last, if it is an ASMR one`() {
        assertEquals(SourceId.JNET, AsmrRouting.active("jnet"))
        assertEquals(SourceId.ASMRONE, AsmrRouting.active("asmrone"))
        assertEquals(SourceId.ASMRONE, AsmrRouting.active("threehentai")) // a manga source: ASMR feeds stay on asmr.one
        assertEquals(SourceId.ASMRONE, AsmrRouting.active("gone"))
    }

    @Test
    fun `the remote asmr repository follows the active source as it changes`() = runTest {
        val settings = MemorySettings()
        val repo = RemoteAsmrRepository(settings)
        repo.home(0).test {
            assertEquals(Load.Loading, awaitItem())
            assertEquals(Load.Error(ErrorKind.UNSUPPORTED), awaitItem())
            settings.setLastSource("jasmr")
            assertEquals(Load.Loading, awaitItem()) // a new load for the new source
            assertEquals(Load.Error(ErrorKind.UNSUPPORTED), awaitItem())
            settings.setLastSource("jasmr") // same source: nothing reloads
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the catalogue mode is pinned by the echo catalog property`() {
        val before = System.getProperty("echo.catalog")
        try {
            System.setProperty("echo.catalog", "real")
            assertEquals(CatalogMode.REAL, CatalogMode.forced())
            System.setProperty("echo.catalog", "FAKE")
            assertEquals(CatalogMode.FAKE, CatalogMode.forced())
            System.clearProperty("echo.catalog")
            assertEquals(null, CatalogMode.forced())
        } finally {
            if (before == null) System.clearProperty("echo.catalog") else System.setProperty("echo.catalog", before)
        }
        assertEquals(CatalogMode.FAKE, CatalogMode.DEFAULT)
        assertEquals("example.com", "https://example.com/".toHttpUrl().host) // :core's OkHttp reaches :data's tests
    }
}

/** Settings in memory: only what the remote repositories read. */
private class MemorySettings : SettingsRepository {
    private val state = MutableStateFlow(Settings())
    override val settings = state
    override val theme = state.map { it.theme }
    override suspend fun updateTheme(transform: ThemeSettings.() -> ThemeSettings) = Unit
    override suspend fun updatePlayback(transform: PlaybackSettings.() -> PlaybackSettings) = Unit
    override suspend fun updateReader(transform: ReaderSettings.() -> ReaderSettings) = Unit
    override suspend fun updateAsmr(transform: AsmrSettings.() -> AsmrSettings) = Unit
    override suspend fun updateJav(transform: JavSettings.() -> JavSettings) = Unit
    override suspend fun updateUpdates(transform: UpdateSettings.() -> UpdateSettings) = Unit
    override suspend fun updateAiSubtitles(transform: AiSubtitleSettings.() -> AiSubtitleSettings) = Unit
    override suspend fun setLastSource(sourceId: String) { state.value = state.value.copy(lastSourceId = sourceId) }
    override suspend fun setCatalogMode(mode: CatalogMode) { state.value = state.value.copy(catalogMode = mode) }
    override suspend fun clear() { state.value = Settings() }
}
