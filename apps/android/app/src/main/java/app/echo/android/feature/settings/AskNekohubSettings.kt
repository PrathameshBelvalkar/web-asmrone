package app.echo.android.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.echo.android.AppContainer
import app.echo.android.R
import app.echo.android.feature.ai.AssistantKeyVerifier
import app.echo.android.feature.ai.modelsWith
import app.echo.android.feature.ai.info
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.echoViewModel
import app.echo.data.model.AssistantProvider
import app.echo.data.model.AssistantSettings
import app.echo.data.repository.SettingsRepository
import app.echo.data.secure.ApiKeyStore
import app.echo.data.secure.maskApiKey
import app.echo.designsystem.component.m3e.ButtonStyle
import app.echo.designsystem.component.m3e.EchoButton
import app.echo.designsystem.component.m3e.EchoSheet
import app.echo.designsystem.component.m3e.RadioOption
import app.echo.designsystem.component.m3e.SegmentedList
import app.echo.designsystem.component.m3e.SegmentedListItem
import app.echo.designsystem.component.m3e.SwitchListItem
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoPreviewTheme
import app.echo.designsystem.preview.EchoPreviewThemes
import app.echo.designsystem.preview.EchoScreenPreviews
import app.echo.designsystem.theme.EchoTheme
import app.echo.designsystem.tokens.EchoSpacing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What S.16 / S.18 read: the stored choices and which providers have a key. */
data class AskSettingsState(
    val assistant: AssistantSettings,
    val keys: Map<AssistantProvider, String>,
) {
    val provider: AssistantProvider get() = assistant.provider
    val key: String? get() = keys[provider]
    /** S.18 Ready: the chosen provider has a key. */
    val ready: Boolean get() = key != null
}

/** S.17: checking the pasted key, or it didn't work (S.17b). */
enum class KeyCheck { IDLE, CHECKING, FAILED, UNREACHABLE }

class AskNekohubSettingsViewModel(
    private val settings: SettingsRepository,
    private val apiKeys: ApiKeyStore,
    private val verifier: AssistantKeyVerifier,
    private val listModels: suspend (AssistantProvider, String) -> List<String> = { _, _ -> emptyList() },
    private val clearAllChats: suspend () -> Unit = {},
) : ViewModel() {
    constructor(container: AppContainer) : this(
        container.settings,
        container.apiKeys,
        container.keyVerifier,
        { p, key -> container.llmClient(p).models(key) },
        { container.askChats.deleteAll() },
    )

    /** S.16 Clear chats: every chat kept on the device. */
    fun clearChats() = viewModelScope.launch { clearAllChats() }

    private val _liveModels = MutableStateFlow<Map<AssistantProvider, List<String>>>(emptyMap())
    /** S.19: the chat models each provider lists for the stored key, once loaded. */
    val liveModels: StateFlow<Map<AssistantProvider, List<String>>> = _liveModels.asStateFlow()

    /** S.19 opened: asks the provider which models it offers now (no tokens). Errors keep the known list. */
    fun loadModels(provider: AssistantProvider) {
        if (provider in _liveModels.value) return
        viewModelScope.launch {
            val key = apiKeys.keys.first()[provider] ?: return@launch
            val ids = runCatching { listModels(provider, key) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return@launch
            _liveModels.value = _liveModels.value + (provider to ids)
        }
    }

    val state: StateFlow<AskSettingsState?> =
        combine(settings.settings.map { it.assistant }, apiKeys.keys, ::AskSettingsState)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _keyCheck = MutableStateFlow(KeyCheck.IDLE)
    val keyCheck: StateFlow<KeyCheck> = _keyCheck.asStateFlow()

    fun provider(p: AssistantProvider) = update { copy(provider = p) }
    fun model(id: String) = update { withModel(id) }
    fun useLibrary(on: Boolean) = update { copy(useLibrary = on) }
    fun keepChats(on: Boolean) = update { copy(keepChats = on) }

    /** S.17 Save: checks [key], stores it encrypted and calls [onSaved]; otherwise S.17b. */
    fun saveKey(provider: AssistantProvider, key: String, onSaved: () -> Unit) {
        if (_keyCheck.value == KeyCheck.CHECKING) return
        _keyCheck.value = KeyCheck.CHECKING
        viewModelScope.launch {
            val result = runCatching { verifier.verify(provider, key.trim()) }
            when {
                result.getOrNull() == true -> {
                    apiKeys.set(provider, key.trim())
                    _keyCheck.value = KeyCheck.IDLE
                    onSaved()
                }
                result.isFailure -> _keyCheck.value = KeyCheck.UNREACHABLE // offline: the key may be fine
                else -> _keyCheck.value = KeyCheck.FAILED
            }
        }
    }

    /** The sheet closed, or the key was edited after S.17b. */
    fun resetKeyCheck() { _keyCheck.value = KeyCheck.IDLE }

    fun removeKey(provider: AssistantProvider) = viewModelScope.launch { apiKeys.remove(provider) }

    private fun update(change: AssistantSettings.() -> AssistantSettings) =
        viewModelScope.launch { settings.updateAssistant(change) }
}

// S.16 / S.18 Ask Nekohub -------------------------------------------------------------------------------------------

@Composable
fun AskNekohubSettingsRoute(shell: ShellActions) {
    val vm = echoViewModel { AskNekohubSettingsViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    val check by vm.keyCheck.collectAsStateWithLifecycle()
    val live by vm.liveModels.collectAsStateWithLifecycle()
    val s = state ?: return androidx.compose.foundation.layout.Box(Modifier.testTag("screen:S.16"))
    AskNekohubSettingsScreen(
        state = s,
        keyCheck = check,
        onBack = shell::back,
        onProvider = vm::provider,
        onModel = vm::model,
        onUseLibrary = vm::useLibrary,
        onKeepChats = vm::keepChats,
        onSaveKey = vm::saveKey,
        onKeyEdited = vm::resetKeyCheck,
        onRemoveKey = vm::removeKey,
        onClearChats = { vm.clearChats() },
        liveModels = live[s.provider],
        onModelsWanted = { vm.loadModels(s.provider) },
    )
}

/**
 * Figma S.16 Ask Nekohub · not set up (189:2824) and S.18 · ready (189:2952), with the S.17 API key sheet
 * (190:3005), S.17b (190:3127) and the S.19 model dialog (190:3253). Which one shows follows the stored key.
 */
@Composable
fun AskNekohubSettingsScreen(
    state: AskSettingsState,
    keyCheck: KeyCheck,
    onBack: () -> Unit,
    onProvider: (AssistantProvider) -> Unit,
    onModel: (String) -> Unit,
    onUseLibrary: (Boolean) -> Unit,
    onKeepChats: (Boolean) -> Unit,
    onSaveKey: (AssistantProvider, String, onSaved: () -> Unit) -> Unit,
    onKeyEdited: () -> Unit,
    onRemoveKey: (AssistantProvider) -> Unit,
    onClearChats: () -> Unit,
    initialSheet: Boolean = false,
    initialModelDialog: Boolean = false,
    liveModels: List<String>? = null,
    onModelsWanted: () -> Unit = {},
) {
    var keySheet by rememberSaveable { mutableStateOf(initialSheet) }
    var modelDialog by rememberSaveable { mutableStateOf(initialModelDialog) }
    val provider = state.provider
    val info = provider.info
    val providerName = stringResource(info.name)
    val shortName = stringResource(info.shortName)
    val uri = LocalUriHandler.current
    val code = if (state.ready) "S.18" else "S.16"

    SettingsFrame(code, stringResource(R.string.ask_title), onBack, subtitle = stringResource(R.string.ask_settings_subtitle)) {
        InfoNote(stringResource(if (state.ready) R.string.ask_note_ready else R.string.ask_note_setup))

        GroupLabel(stringResource(R.string.ask_group_provider))
        SegmentedList {
            AssistantProvider.entries.forEach { p ->
                item {
                    SegmentedListItem(
                        headline = stringResource(p.info.name),
                        supporting = stringResource(p.info.summary),
                        onClick = { onProvider(p) },
                        leading = { RadioButton(selected = p == provider, onClick = null) },
                        modifier = Modifier.testTag("provider:${p.name}"),
                    )
                }
            }
        }

        GroupLabel(stringResource(R.string.ask_group_key))
        SegmentedList {
            item {
                val key = state.key
                SegmentedListItem(
                    headline = stringResource(R.string.ask_key_title, shortName),
                    supporting = if (key != null) stringResource(R.string.ask_key_working, maskApiKey(key)) else stringResource(R.string.ask_key_missing),
                    onClick = { if (key == null) keySheet = true },
                    leading = { TileIcon(if (key != null) EchoIcons.Check else EchoIcons.Lock) },
                    trailing = {
                        if (key != null) {
                            EchoButton(stringResource(R.string.ask_key_remove), { onRemoveKey(provider) }, style = ButtonStyle.Text)
                        } else {
                            EchoButton(
                                stringResource(R.string.ask_key_add), { keySheet = true },
                                style = ButtonStyle.Tonal, icon = EchoIcons.Add,
                                modifier = Modifier.testTag("add-key"),
                            )
                        }
                    },
                )
            }
            item {
                SegmentedListItem(
                    headline = stringResource(R.string.ask_get_key),
                    supporting = stringResource(R.string.ask_get_key_summary, info.keySite),
                    onClick = { runCatching { uri.openUri(info.keyUrl) } },
                    leading = { TileIcon(EchoIcons.OpenInNew) },
                    trailing = { ValueTrailing(null) },
                )
            }
        }

        GroupLabel(stringResource(R.string.ask_group_model))
        SegmentedList {
            item {
                SegmentedListItem(
                    headline = stringResource(R.string.ask_model),
                    supporting = if (state.ready) null else stringResource(R.string.ask_model_needs_key),
                    onClick = { modelDialog = true },
                    enabled = state.ready,
                    leading = { TileIcon(EchoIcons.Dns) },
                    trailing = { ValueTrailing(if (state.ready) state.assistant.model else null) },
                )
            }
        }

        GroupLabel(stringResource(R.string.ask_group_chats))
        SegmentedList {
            item {
                SwitchListItem(
                    stringResource(R.string.ask_use_library), state.assistant.useLibrary, onUseLibrary,
                    supporting = stringResource(R.string.ask_use_library_summary),
                )
            }
            item {
                SwitchListItem(
                    stringResource(R.string.ask_keep_chats), state.assistant.keepChats, onKeepChats,
                    supporting = stringResource(R.string.ask_keep_chats_summary),
                )
            }
            item {
                SegmentedListItem(
                    headline = stringResource(R.string.ask_clear_chats),
                    supporting = stringResource(R.string.ask_clear_chats_summary),
                    onClick = onClearChats,
                    leading = { TileIcon(EchoIcons.Delete) },
                )
            }
        }
    }

    if (keySheet) {
        ApiKeySheet(
            provider = provider,
            check = keyCheck,
            onSave = { key -> onSaveKey(provider, key) { keySheet = false } },
            onEdited = onKeyEdited,
            onDismiss = { keySheet = false; onKeyEdited() },
        )
    }
    if (modelDialog) {
        androidx.compose.runtime.LaunchedEffect(provider) { onModelsWanted() }
        val models = info.modelsWith(liveModels).let { list ->
            // A model stored earlier that's no longer offered still shows, so OK doesn't change it by surprise.
            if (list.none { it.id == state.assistant.model }) list + app.echo.android.feature.ai.ModelOption(state.assistant.model, "") else list
        }
        ChoiceDialog(
            title = stringResource(R.string.ask_model),
            body = stringResource(R.string.ask_model_body, providerName),
            options = models.map { RadioOption(it.id, it.note.ifEmpty { null }) },
            selected = models.indexOfFirst { it.id == state.assistant.model }.coerceAtLeast(0),
            onConfirm = { i -> onModel(models[i].id); modelDialog = false },
            onDismiss = { modelDialog = false },
        )
    }
}

/** Figma "Echo · Info note": an info icon and a short text on a filled tile (S.16, S.18). */
@Composable
private fun InfoNote(text: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.screenMargin, vertical = EchoSpacing.xs),
    ) {
        Row(
            Modifier.padding(horizontal = EchoSpacing.l, vertical = EchoSpacing.m),
            horizontalArrangement = Arrangement.spacedBy(EchoSpacing.m),
        ) {
            Icon(
                painterResource(EchoIcons.Info), contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp).padding(top = 1.dp),
            )
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** S.17 API key sheet / S.17b: paste, check and save the key. */
@Composable
private fun ApiKeySheet(
    provider: AssistantProvider,
    check: KeyCheck,
    onSave: (String) -> Unit,
    onEdited: () -> Unit,
    onDismiss: () -> Unit,
) {
    val info = provider.info
    val providerName = stringResource(info.shortName)
    var key by rememberSaveable { mutableStateOf("") }
    var shown by rememberSaveable { mutableStateOf(false) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val failed = check == KeyCheck.FAILED || check == KeyCheck.UNREACHABLE
    EchoSheet(
        onDismiss = onDismiss,
        title = stringResource(R.string.ask_key_title, providerName),
        subtitle = stringResource(R.string.ask_key_sheet_body, info.keyPath),
        modifier = Modifier.testTag("sheet:S.17"),
    ) {
        OutlinedTextField(
            value = key,
            onValueChange = { key = it.trim(); if (failed) onEdited() },
            label = { Text(stringResource(R.string.ask_key_field)) },
            singleLine = true,
            isError = failed,
            visualTransformation = if (shown) VisualTransformation.None else MiddleMask,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            trailingIcon = {
                IconButton(onClick = { shown = !shown }) {
                    Icon(
                        painterResource(if (shown) EchoIcons.VisibilityOff else EchoIcons.Visibility),
                        contentDescription = stringResource(if (shown) R.string.ask_key_hide else R.string.ask_key_show),
                    )
                }
            },
            supportingText = {
                if (failed) {
                    Row(horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s)) {
                        Icon(painterResource(EchoIcons.Info), null, Modifier.size(14.dp).padding(top = 2.dp))
                        Text(if (check == KeyCheck.UNREACHABLE) stringResource(R.string.ask_key_unreachable, providerName) else stringResource(R.string.ask_key_failed))
                    }
                } else {
                    Text(stringResource(R.string.ask_key_saved_note, providerName))
                }
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.sectionPadding).testTag("api-key-field"),
        )
        Row(
            Modifier.fillMaxWidth().padding(start = EchoSpacing.l, end = EchoSpacing.sectionPadding, top = EchoSpacing.m, bottom = EchoSpacing.xl),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s),
        ) {
            EchoButton(
                stringResource(R.string.ask_key_paste),
                {
                    scope.launch {
                        val text = clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
                        if (!text.isNullOrBlank()) { key = text.trim(); if (failed) onEdited() }
                    }
                },
                style = ButtonStyle.Text, icon = EchoIcons.ContentPaste,
            )
            Spacer(Modifier.weight(1f))
            EchoButton(stringResource(android.R.string.cancel), onDismiss, style = ButtonStyle.Text)
            EchoButton(
                stringResource(if (failed) R.string.ask_key_try_again else R.string.ask_key_save),
                { onSave(key) },
                icon = if (failed) EchoIcons.Refresh else null,
                enabled = key.isNotBlank() && check != KeyCheck.CHECKING,
                modifier = Modifier.testTag("save-key"),
            )
        }
    }
    LaunchedEffect(provider) { key = "" }
}

/** "gsk_••••••••7f3Q": the key's ends stay readable so the user can check them; the length is kept. */
private object MiddleMask : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val s = text.text
        val masked = if (s.length <= 8) "•".repeat(s.length) else s.take(4) + "•".repeat(s.length - 8) + s.takeLast(4)
        return TransformedText(AnnotatedString(masked), OffsetMapping.Identity)
    }
}

// Previews ---------------------------------------------------------------------------------------------------------

internal val PreviewAskSetup = AskSettingsState(AssistantSettings(), emptyMap())
internal val PreviewAskReady = AskSettingsState(
    AssistantSettings(provider = AssistantProvider.GEMINI),
    mapOf(AssistantProvider.GEMINI to "AIzaSyD-example-key-0000000000009xQa"),
)

@Composable
internal fun AskNekohubSettingsPreviewBody(state: AskSettingsState, check: KeyCheck = KeyCheck.IDLE, sheet: Boolean = false, dialog: Boolean = false) =
    AskNekohubSettingsScreen(
        state, check, {}, {}, {}, {}, {}, { _, _, _ -> }, {}, {}, {},
        initialSheet = sheet, initialModelDialog = dialog,
    )

@EchoScreenPreviews
@Composable
private fun AskSetupPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface { AskNekohubSettingsPreviewBody(PreviewAskSetup) }
}

@EchoScreenPreviews
@Composable
private fun AskReadyPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface { AskNekohubSettingsPreviewBody(PreviewAskReady) }
}
