package app.echo.android.feature.ai

import app.echo.android.feature.settings.AskNekohubSettingsViewModel
import app.echo.android.feature.settings.KeyCheck
import app.echo.android.testing.MainDispatcherRule
import app.echo.data.model.AiSubtitleSettings
import app.echo.data.model.AsmrSettings
import app.echo.data.model.AssistantProvider
import app.echo.data.model.AssistantSettings
import app.echo.data.model.CatalogMode
import app.echo.data.model.JavSettings
import app.echo.data.model.PlaybackSettings
import app.echo.data.model.ReaderSettings
import app.echo.data.model.Settings
import app.echo.data.model.ThemeSettings
import app.echo.data.model.UpdateSettings
import app.echo.data.repository.SettingsRepository
import app.echo.data.secure.MemoryApiKeyStore
import app.echo.data.secure.maskApiKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AskNekohubViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val groqKey = "gsk_" + "a".repeat(48) + "7f3Q"

    private fun vm(online: Boolean = true, keepChats: Boolean = true, engine: AskEngine = SampleAskEngine(stepDelayMs = 0)) =
        AskNekohubViewModel(engine, flowOf(AssistantSettings(keepChats = keepChats)), flowOf(true), flowOf("Pat"), { online })

    /** Keeps [AskNekohubViewModel.state] collected, as the sheet does. */
    private suspend fun kotlinx.coroutines.test.TestScope.collect(vm: AskNekohubViewModel) {
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.state.collect { } }
    }

    @Test
    fun `a question gets the ASMR results, with tracks to save`() = runTest {
        val vm = vm()
        collect(vm)
        vm.ask("Make me a sleep playlist with rain sounds")
        val s = vm.state.value
        assertFalse(s.busy)
        val answer = s.turns.single().answer as AskAnswer.Works
        assertTrue(answer.canSave)
        assertEquals(listOf(AskFilter.ASMR), s.sections)
        assertEquals("Make me a sleep playlist with rain sounds", s.chats.single().title)
    }

    @Test
    fun `offline answers AI_8 and retry asks again`() = runTest {
        var online = false
        val vm = AskNekohubViewModel(SampleAskEngine(0), flowOf(AssistantSettings()), flowOf(true), flowOf("Pat"), { online })
        collect(vm)
        vm.ask("Find ASMR with rain sounds")
        val turn = vm.state.value.turns.single()
        assertEquals(AskAnswer.Offline, turn.answer)
        online = true
        vm.retry(turn.id)
        assertTrue(vm.state.value.turns.single().answer is AskAnswer.Works)
    }

    @Test
    fun `save as playlist drafts, removing a track and creating go through AI_4 to AI_5`() = runTest {
        val created = mutableListOf<Pair<String, Int>>()
        val engine = object : AskEngine by SampleAskEngine(0) {
            override suspend fun createPlaylist(name: String, tracks: List<AskTrack>): Long { created += name to tracks.size; return 7 }
        }
        val vm = vm(engine = engine)
        collect(vm)
        vm.ask("Rain for sleep")
        val works = vm.state.value.turns.single()
        vm.draftPlaylist(works.id, "Save as playlist")
        val draftTurn = vm.state.value.turns.last()
        val draft = draftTurn.answer as AskAnswer.PlaylistDraft
        assertEquals(SampleTracks.size, draft.tracks.size)
        vm.removeFromDraft(draftTurn.id, 0)
        vm.renameDraft(draftTurn.id, "Rainy nights")
        assertTrue(created.isEmpty()) // nothing is written before Create playlist
        var newId: Long? = null
        vm.createPlaylist(draftTurn.id) { newId = it }
        assertEquals(listOf("Rainy nights" to SampleTracks.size - 1), created)
        assertEquals(7L, newId)
        val done = vm.state.value.turns.last().answer as AskAnswer.PlaylistCreated
        assertEquals(7L, done.playlistId)
        assertEquals("Playlist created", vm.state.value.chats.single().note)
    }

    @Test
    fun `save it as NAME drafts from the last answer`() = runTest {
        val vm = vm()
        collect(vm)
        vm.ask("Rain for sleep")
        vm.ask("Save it as Rainy sleep")
        val draft = vm.state.value.turns.last().answer as AskAnswer.PlaylistDraft
        assertEquals("Rainy sleep", draft.name)
    }

    @Test
    fun `new chat keeps the old one in Chats, and it opens again`() = runTest {
        val vm = vm()
        collect(vm)
        vm.ask("Rain for sleep")
        vm.newChat()
        assertTrue(vm.state.value.turns.isEmpty())
        val chat = vm.state.value.chats.single()
        vm.openChat(chat.id)
        assertEquals("Rain for sleep", vm.state.value.turns.single().question)
        vm.deleteChat(chat.id)
        assertTrue(vm.state.value.chats.isEmpty())
    }

    @Test
    fun `with keep chats off, closing the sheet forgets the chat`() = runTest {
        val vm = vm(keepChats = false)
        collect(vm)
        vm.ask("Rain for sleep")
        vm.onSheetClosed()
        assertTrue(vm.state.value.turns.isEmpty())
        assertTrue(vm.state.value.chats.isEmpty())
    }

    @Test
    fun `durations read like Figma`() {
        assertEquals("1 h 04 min", formatDuration(64 * 60_000L))
        assertEquals("18 min", formatDuration(18 * 60_000L))
        assertEquals("4:12", formatClock(252_000))
        assertEquals("gsk_••••••••7f3Q", maskApiKey(groqKey))
    }

    @Test
    fun `chats are kept on the device and come back after a restart`() = runTest {
        val store = app.echo.data.repository.MemoryAskChatRepository()
        val first = AskNekohubViewModel(SampleAskEngine(stepDelayMs = 0), flowOf(AssistantSettings()), flowOf(true), flowOf("Pat"), { true }, store)
        collect(first)
        first.ask("Make me a sleep playlist with rain sounds")
        val saved = store.chats.first().single()
        assertEquals("Make me a sleep playlist with rain sounds", saved.title)

        val again = AskNekohubViewModel(SampleAskEngine(stepDelayMs = 0), flowOf(AssistantSettings()), flowOf(true), flowOf("Pat"), { true }, store)
        collect(again)
        val chat = again.state.value.chats.single()
        again.openChat(chat.id)
        val answer = again.state.value.turns.single().answer as AskAnswer.Works
        assertTrue(answer.canSave)
        assertEquals(SampleTracks.size, answer.tracks.size)

        again.deleteChat(chat.id)
        assertTrue(store.chats.first().isEmpty())
    }

    @Test
    fun `with keep chats off nothing is written`() = runTest {
        val store = app.echo.data.repository.MemoryAskChatRepository()
        val vm = AskNekohubViewModel(SampleAskEngine(stepDelayMs = 0), flowOf(AssistantSettings(keepChats = false)), flowOf(true), flowOf("Pat"), { true }, store)
        collect(vm)
        vm.ask("rain")
        assertTrue(store.chats.first().isEmpty())
    }

    private val testVerifier = AssistantKeyVerifier { _, key -> key == groqKey }

    @Test
    fun `S_17 says unreachable, not bad key, when the check can't connect`() = runTest {
        val vm = AskNekohubSettingsViewModel(TestSettings(), MemoryApiKeyStore(), { _, _ -> throw java.io.IOException("offline") })
        vm.saveKey(AssistantProvider.GROQ, groqKey) { error("saved without a check") }
        assertEquals(KeyCheck.UNREACHABLE, vm.keyCheck.value)
    }

    @Test
    fun `S_19 lists known models the provider still has, then the rest`() {
        val info = AssistantProvider.GROQ.info
        assertEquals(info.models, info.modelsWith(null))
        val merged = info.modelsWith(listOf("zeta/new-model", "openai/gpt-oss-20b"))
        assertEquals(listOf("openai/gpt-oss-20b", "zeta/new-model"), merged.map { it.id })
        assertTrue(merged.first().note.startsWith("Recommended"))
    }

    @Test
    fun `S_17 saves a good key, S_17b for a bad one, remove takes it away`() = runTest {
        val settings = TestSettings()
        val keys = MemoryApiKeyStore()
        val vm = AskNekohubSettingsViewModel(settings, keys, testVerifier)
        backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) { vm.state.collect { } }

        vm.saveKey(AssistantProvider.GROQ, "nope") { error("saved a bad key") }
        assertEquals(KeyCheck.FAILED, vm.keyCheck.value)
        assertNull(keys.keys.first()[AssistantProvider.GROQ])

        var saved = false
        vm.saveKey(AssistantProvider.GROQ, " $groqKey ") { saved = true }
        assertTrue(saved)
        assertEquals(KeyCheck.IDLE, vm.keyCheck.value)
        assertEquals(groqKey, keys.keys.first()[AssistantProvider.GROQ])
        assertTrue(vm.state.value!!.ready)

        vm.provider(AssistantProvider.GEMINI)
        assertFalse(vm.state.value!!.ready) // Gemini has no key yet
        vm.model("gemini-2.5-pro")
        assertEquals("gemini-2.5-pro", settings.settings.first().assistant.geminiModel)
        assertEquals(AssistantProvider.GROQ.defaultModel, settings.settings.first().assistant.groqModel)

        vm.provider(AssistantProvider.GROQ)
        vm.removeKey(AssistantProvider.GROQ)
        assertFalse(vm.state.value!!.ready)
    }
}

/** Settings in memory: only the assistant group changes. */
internal class TestSettings : SettingsRepository {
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
    override suspend fun updateAssistant(transform: AssistantSettings.() -> AssistantSettings) {
        state.value = state.value.copy(assistant = state.value.assistant.transform())
    }
    override suspend fun setLastSource(sourceId: String) = Unit
    override suspend fun setCatalogMode(mode: CatalogMode) = Unit
    override suspend fun clear() { state.value = Settings() }
}
