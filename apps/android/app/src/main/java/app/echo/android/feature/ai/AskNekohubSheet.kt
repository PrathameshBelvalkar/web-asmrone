package app.echo.android.feature.ai

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.echo.android.R
import app.echo.designsystem.component.echo.CoverImage
import app.echo.designsystem.component.m3e.ButtonStyle
import app.echo.designsystem.component.m3e.ComponentSize
import app.echo.designsystem.component.m3e.CoverBadge
import app.echo.designsystem.component.m3e.EchoButton
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.component.m3e.IconButtonShape
import app.echo.designsystem.component.m3e.IconButtonStyle
import app.echo.designsystem.component.m3e.InlineSearchBar
import app.echo.designsystem.component.m3e.LocalSegmentContainer
import app.echo.designsystem.component.m3e.SegmentedList
import app.echo.designsystem.component.m3e.SegmentedListItem
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.tokens.EchoSizes
import app.echo.designsystem.tokens.EchoSpacing
import kotlinx.coroutines.launch

/** What the sheet can ask for: the ViewModel's actions and the shell's navigation. */
class AskCallbacks(
    val onAsk: (String) -> Unit = {},
    val onStop: () -> Unit = {},
    val onRetry: (Long) -> Unit = {},
    val onFilter: (AskFilter) -> Unit = {},
    val onExpand: (Boolean) -> Unit = {},
    val onNewChat: () -> Unit = {},
    val onShowChats: (Boolean) -> Unit = {},
    val onOpenChat: (Long) -> Unit = {},
    val onDeleteChat: (Long) -> Unit = {},
    val onDeleteAllChats: () -> Unit = {},
    val onSaveAsPlaylist: (turnId: Long, question: String) -> Unit = { _, _ -> },
    val onRenameDraft: (Long, String) -> Unit = { _, _ -> },
    val onRemoveFromDraft: (Long, Int) -> Unit = { _, _ -> },
    val onCancelDraft: (Long) -> Unit = {},
    val onCreatePlaylist: (Long) -> Unit = {},
    val onPlay: (List<AskTrack>) -> Unit = {},
    val onOpenPlaylist: (Long?) -> Unit = {},
    val onOpenWork: (String) -> Unit = {},
    val onOpenGallery: (String) -> Unit = {},
    /** AI.6 "See all": the words searched, empty when the answer listed what's new. */
    val onSeeAllManga: (String) -> Unit = {},
    val onOpenHentai: (String) -> Unit = {},
    val onOpenMovie: (String) -> Unit = {},
    val onAddKey: () -> Unit = {},
    val onSettings: () -> Unit = {},
)

/**
 * Figma AI.0–AI.8 (section "Mobile · AI assistant", 189:1669): Ask Nekohub in a modal sheet over the screen the ✦
 * button was tapped on. Half height (AI.0, AI.1) until the first question or full screen, then full height.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AskNekohubSheet(
    state: AskUiState,
    callbacks: AskCallbacks,
    snackbar: SnackbarHostState,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val close: () -> Unit = { scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() } }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = MaterialTheme.shapes.extraLarge.copy(
            bottomStart = androidx.compose.foundation.shape.CornerSize(0),
            bottomEnd = androidx.compose.foundation.shape.CornerSize(0),
        ),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = EchoSizes.SCRIM_ALPHA),
        dragHandle = { BottomSheetDefaults.DragHandle() },
        modifier = Modifier.testTag("sheet:ask"),
    ) {
        AskNekohubContent(state, callbacks, snackbar, onClose = close)
    }
}

/** The sheet's content, without the sheet (previews and screenshot tests draw it on its own). */
@Composable
fun ColumnScope.AskNekohubContent(
    state: AskUiState,
    callbacks: AskCallbacks,
    snackbar: SnackbarHostState,
    onClose: () -> Unit,
) {
    // With the keyboard up, the half-height start page takes the full height too, so the input stays above it.
    @OptIn(ExperimentalLayoutApi::class)
    val full = state.showingChats || state.turns.isNotEmpty() || state.expanded || WindowInsets.isImeVisible
    val code = when {
        !state.hasKey -> "AI.0"
        state.showingChats -> "AI.7"
        state.turns.isEmpty() -> "AI.1"
        else -> "AI.2"
    }
    CompositionLocalProvider(LocalSegmentContainer provides MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(
            (if (full) Modifier.fillMaxHeight() else Modifier).fillMaxWidth().imePadding().testTag("screen:$code"),
        ) {
            when {
                state.showingChats && state.hasKey -> ChatsPage(state, callbacks)
                else -> {
                    if (state.turns.isEmpty() || !state.hasKey) {
                        StartHeader(
                            subtitle = sectionsLabel(emptyList()),
                            showActions = state.hasKey,
                            expanded = state.expanded,
                            onHistory = { callbacks.onShowChats(true) },
                            onExpand = { callbacks.onExpand(!state.expanded) },
                            onClose = onClose,
                        )
                    } else {
                        ConversationHeader(
                            subtitle = if (state.busy) stringResource(R.string.ask_looking) else sectionsLabel(state.sections),
                            onCollapse = onClose,
                            onHistory = { callbacks.onShowChats(true) },
                            onNewChat = callbacks.onNewChat,
                            onSettings = callbacks.onSettings,
                        )
                    }
                    val body = Modifier.fillMaxWidth().let { if (full) it.weight(1f) else it }
                    when {
                        !state.hasKey -> SetupBody(callbacks.onAddKey, onClose, body)
                        state.turns.isEmpty() -> StartBody(state, callbacks, body)
                        else -> Conversation(state, callbacks, snackbar, body)
                    }
                    SnackbarHost(snackbar, Modifier.fillMaxWidth())
                    AskInput(
                        enabled = state.hasKey,
                        busy = state.busy,
                        onSend = callbacks.onAsk,
                        onStop = callbacks.onStop,
                    )
                    Text(
                        stringResource(R.string.ask_disclaimer),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.xxl).padding(bottom = EchoSpacing.s),
                    )
                }
            }
        }
    }
}

// Headers -------------------------------------------------------------------------------------------------------------

@Composable
private fun sectionsLabel(sections: List<AskFilter>): String {
    val names = filterNames()
    return if (sections.isEmpty()) stringResource(R.string.ask_sources_all) else sections.joinToString(" · ") { names.getValue(it) }
}

@Composable
private fun filterNames(): Map<AskFilter, String> = AskFilter.entries.associateWith { filterName(it) }

@Composable
private fun filterName(f: AskFilter): String = when (f) {
    AskFilter.ALL -> stringResource(R.string.ask_filter_all)
    AskFilter.ASMR -> "ASMR"
    AskFilter.MANGA -> stringResource(R.string.ask_section_manga)
    AskFilter.JAV -> "JAV"
    AskFilter.HENTAI -> stringResource(R.string.ask_section_hentai)
}

@DrawableRes
private fun filterIcon(f: AskFilter): Int = when (f) {
    AskFilter.ALL -> EchoIcons.AutoAwesome
    AskFilter.ASMR -> EchoIcons.MusicNote
    AskFilter.MANGA -> EchoIcons.Book
    AskFilter.JAV -> EchoIcons.Movie
    AskFilter.HENTAI -> EchoIcons.Anime
}

/** The sparkle in a circle: the sheet header's 40 dp one and the 28 dp one beside each answer. */
@Composable
private fun AskAvatar(size: Int = 40) {
    Box(
        Modifier.size(size.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(EchoIcons.AutoAwesome), null, Modifier.size((size / 2).dp))
    }
}

@Composable
private fun TitleBlock(subtitle: String, modifier: Modifier) {
    Column(modifier) {
        Text(
            stringResource(R.string.ask_title), style = MaterialTheme.typography.titleLarge,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() },
        )
        Text(
            subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** AI.0 / AI.1: sparkle, title, sources; Chats, full screen and close. */
@Composable
private fun StartHeader(
    subtitle: String,
    showActions: Boolean,
    expanded: Boolean,
    onHistory: () -> Unit,
    onExpand: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = EchoSpacing.l, end = EchoSpacing.xs, bottom = EchoSpacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AskAvatar()
        TitleBlock(subtitle, Modifier.weight(1f).padding(start = EchoSpacing.m))
        if (showActions) {
            EchoIconButton(EchoIcons.History, stringResource(R.string.ask_history), onHistory)
            EchoIconButton(
                EchoIcons.Fullscreen, stringResource(if (expanded) R.string.ask_collapse else R.string.ask_expand), onExpand,
            )
        }
        EchoIconButton(EchoIcons.Close, stringResource(R.string.ask_close), onClose)
    }
}

/** AI.2–AI.8: collapse, sparkle, title, what it's doing; Chats, new chat, more. */
@Composable
private fun ConversationHeader(
    subtitle: String,
    onCollapse: () -> Unit,
    onHistory: () -> Unit,
    onNewChat: () -> Unit,
    onSettings: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = EchoSpacing.xs, end = EchoSpacing.xs, bottom = EchoSpacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EchoIconButton(EchoIcons.ExpandMore, stringResource(R.string.ask_collapse), onCollapse)
        AskAvatar()
        TitleBlock(subtitle, Modifier.weight(1f).padding(start = EchoSpacing.m))
        EchoIconButton(EchoIcons.History, stringResource(R.string.ask_history), onHistory)
        EchoIconButton(EchoIcons.Edit, stringResource(R.string.ask_new_chat), onNewChat)
        Box {
            EchoIconButton(EchoIcons.MoreVert, stringResource(R.string.ask_more), { menu = true })
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.settings_title)) },
                    leadingIcon = { Icon(painterResource(EchoIcons.Settings), null) },
                    onClick = { menu = false; onSettings() },
                )
            }
        }
    }
}

// AI.0 Set up needed --------------------------------------------------------------------------------------------------

@Composable
private fun SetupBody(onAddKey: () -> Unit, onLater: () -> Unit, modifier: Modifier) {
    Column(
        modifier.padding(horizontal = EchoSpacing.xxl, vertical = EchoSpacing.l),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(EchoSpacing.m),
    ) {
        AskAvatar(64)
        Text(
            stringResource(R.string.ask_setup_title), style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(R.string.ask_setup_body), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s)) {
            EchoButton(stringResource(R.string.ask_provider_groq), onAddKey, style = ButtonStyle.Outlined, size = ComponentSize.XS)
            EchoButton(stringResource(R.string.ask_provider_gemini), onAddKey, style = ButtonStyle.Outlined, size = ComponentSize.XS)
        }
        EchoButton(
            stringResource(R.string.ask_setup_add), onAddKey, icon = EchoIcons.Lock,
            modifier = Modifier.padding(top = EchoSpacing.s).testTag("ask-add-key"),
        )
        EchoButton(stringResource(R.string.ask_setup_later), onLater, style = ButtonStyle.Text)
    }
}

// AI.1 Start ----------------------------------------------------------------------------------------------------------

private data class Suggestion(@DrawableRes val icon: Int, val title: Int, val body: Int, val prompt: Int)

private val Suggestions = listOf(
    Suggestion(EchoIcons.PlaylistAdd, R.string.ask_suggest_playlist, R.string.ask_suggest_playlist_body, R.string.ask_suggest_playlist_prompt),
    Suggestion(EchoIcons.MusicNote, R.string.ask_suggest_asmr, R.string.ask_suggest_asmr_body, R.string.ask_suggest_asmr_prompt),
    Suggestion(EchoIcons.Book, R.string.ask_suggest_manga, R.string.ask_suggest_manga_body, R.string.ask_suggest_manga_prompt),
    Suggestion(EchoIcons.Anime, R.string.ask_suggest_hentai, R.string.ask_suggest_hentai_body, R.string.ask_suggest_hentai_prompt),
)

@Composable
private fun StartBody(state: AskUiState, callbacks: AskCallbacks, modifier: Modifier) {
    Column(modifier.verticalScroll(rememberScrollState())) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = EchoSpacing.l),
            horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s),
        ) {
            AskFilter.entries.forEach { f ->
                val on = f == state.filter
                FilterChip(
                    selected = on,
                    onClick = { callbacks.onFilter(f) },
                    label = { Text(filterName(f)) },
                    leadingIcon = when {
                        on -> { { Icon(painterResource(EchoIcons.Check), null, Modifier.size(FilterChipDefaults.IconSize)) } }
                        f == AskFilter.ALL -> null
                        else -> { { Icon(painterResource(filterIcon(f)), null, Modifier.size(FilterChipDefaults.IconSize)) } }
                    },
                    modifier = Modifier.testTag("ask-filter:${f.name}"),
                )
            }
        }
        Text(
            stringResource(R.string.ask_greeting, state.profileName.ifBlank { "there" }),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.padding(start = EchoSpacing.xl, end = EchoSpacing.xl, top = EchoSpacing.xl).semantics { heading() },
        )
        Text(
            stringResource(R.string.ask_greeting_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = EchoSpacing.xl, vertical = EchoSpacing.s),
        )
        val prompts = Suggestions.map { it to stringResource(it.prompt) }
        SegmentedList(Modifier.padding(top = EchoSpacing.s, bottom = EchoSpacing.l)) {
            prompts.forEach { (s, prompt) ->
                item {
                    SegmentedListItem(
                        headline = stringResource(s.title),
                        supporting = stringResource(s.body),
                        onClick = { callbacks.onAsk(prompt) },
                        leading = {
                            Box(
                                Modifier.size(40.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp)),
                                contentAlignment = Alignment.Center,
                            ) { Icon(painterResource(s.icon), null) }
                        },
                        trailing = { Icon(painterResource(EchoIcons.ChevronRight), null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                    )
                }
            }
        }
    }
}

// AI.2–AI.8 Conversation ----------------------------------------------------------------------------------------------

@Composable
private fun Conversation(state: AskUiState, callbacks: AskCallbacks, snackbar: SnackbarHostState, modifier: Modifier) {
    val list = rememberLazyListState()
    val last = state.turns.lastOrNull()
    // Follow the newest question and its answer as it fills in.
    LaunchedEffect(state.turns.size, last?.answer?.let { it::class }) {
        if (state.turns.isNotEmpty()) list.animateScrollToItem(state.turns.lastIndex)
    }
    LazyColumn(
        modifier,
        state = list,
        verticalArrangement = Arrangement.spacedBy(EchoSpacing.l),
    ) {
        items(state.turns, key = { it.id }) { turn ->
            Column(verticalArrangement = Arrangement.spacedBy(EchoSpacing.l)) {
                UserBubble(turn.question)
                AnswerRow { Answer(turn, callbacks, snackbar) }
            }
        }
        item { Spacer(Modifier.size(EchoSpacing.s)) }
    }
}

/** The user's message: right-aligned, inverse surface. */
@Composable
private fun UserBubble(text: String) {
    Box(Modifier.fillMaxWidth().padding(start = 64.dp, end = EchoSpacing.l), contentAlignment = Alignment.CenterEnd) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        ) {
            Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = EchoSpacing.l, vertical = 10.dp))
        }
    }
}

@Composable
private fun AnswerRow(content: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = EchoSpacing.l), horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s)) {
        AskAvatar(28)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(EchoSpacing.m), content = content)
    }
}

@Composable
private fun ColumnScope.Answer(turn: AskTurn, callbacks: AskCallbacks, snackbar: SnackbarHostState) {
    when (val a = turn.answer) {
        is AskAnswer.Working -> WorkingAnswer(a)
        is AskAnswer.Works -> WorksAnswer(turn.id, a, callbacks)
        is AskAnswer.PlaylistDraft -> DraftAnswer(turn.id, a, callbacks)
        is AskAnswer.PlaylistCreated -> CreatedAnswer(turn.id, a, callbacks)
        is AskAnswer.Mixed -> MixedAnswer(turn.id, a, callbacks)
        is AskAnswer.Text -> {
            AnswerText(a.text)
            AnswerActions(a.text, onRetry = { callbacks.onRetry(turn.id) })
        }
        AskAnswer.Offline -> NoticeCard(
            icon = EchoIcons.WifiOff,
            title = stringResource(R.string.ask_offline_title),
            body = stringResource(R.string.ask_offline_body),
            onRetry = { callbacks.onRetry(turn.id) },
            modifier = Modifier.testTag("ask-offline"),
        )
        is AskAnswer.Failed -> NoticeCard(
            icon = EchoIcons.Info,
            title = stringResource(R.string.ask_error_title),
            body = a.message,
            onRetry = { callbacks.onRetry(turn.id) },
        )
    }
}

/** A light card, the steps' and the playlist draft's container. */
@Composable
private fun AnswerCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth().padding(end = EchoSpacing.l),
    ) {
        Column(Modifier.padding(EchoSpacing.l), verticalArrangement = Arrangement.spacedBy(EchoSpacing.m), content = content)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StepLine(step: AskStep) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EchoSpacing.m)) {
        if (step.done) {
            Icon(painterResource(EchoIcons.Check), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            LoadingIndicator(Modifier.size(18.dp))
        }
        Text(
            step.text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (step.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** AI.2 Answering: what it has done so far, then "Thinking…". */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WorkingAnswer(a: AskAnswer.Working) {
    if (a.steps.isNotEmpty()) AnswerCard(Modifier.testTag("ask-steps")) { a.steps.forEach { StepLine(it) } }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EchoSpacing.m)) {
        ContainedLoadingIndicator(Modifier.size(48.dp))
        Text(stringResource(R.string.ask_thinking), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** "✓ 3 steps · 42 liked works, 1 search ⌄": the steps, folded once the answer is in. */
@Composable
private fun StepsPill(steps: List<AskStep>, summary: String) {
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.padding(end = EchoSpacing.l),
        onClick = { open = !open },
    ) {
        Column(Modifier.padding(horizontal = EchoSpacing.m, vertical = EchoSpacing.s), verticalArrangement = Arrangement.spacedBy(EchoSpacing.s)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s)) {
                Icon(painterResource(EchoIcons.Check), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    stringResource(R.string.ask_steps, steps.size, summary),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                Icon(
                    painterResource(EchoIcons.ExpandMore), null, Modifier.size(18.dp).let { if (open) it.graphicsRotate180() else it },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (open) steps.forEach { StepLine(it) }
        }
    }
}

private fun Modifier.graphicsRotate180(): Modifier = this.rotate(180f)

/** AI.3 Results (ASMR). */
@Composable
private fun WorksAnswer(turnId: Long, a: AskAnswer.Works, callbacks: AskCallbacks) {
    val saveQuestion = stringResource(R.string.ask_save_playlist)
    StepsPill(a.steps, a.stepsSummary)
    AnswerText(a.text)
    if (a.works.isNotEmpty()) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s), modifier = Modifier.testTag("ask-works")) {
            items(a.works, key = { it.id }) { w -> WorkCard(w) { callbacks.onOpenWork(w.id) } }
            item { Spacer(Modifier.width(EchoSpacing.s)) }
        }
    }
    if (a.canSave) {
        Row(horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s)) {
            EchoButton(
                saveQuestion, { callbacks.onSaveAsPlaylist(turnId, saveQuestion) }, icon = EchoIcons.PlaylistAdd,
                modifier = Modifier.testTag("ask-save-playlist"),
            )
            EchoButton(stringResource(R.string.ask_play_all), { callbacks.onPlay(a.tracks) }, style = ButtonStyle.Tonal, icon = EchoIcons.PlayArrowFilled)
        }
    }
    AnswerActions(a.text, onRetry = { callbacks.onRetry(turnId) })
    FollowUps(a.followUps, callbacks.onAsk)
}

@Composable
private fun AnswerText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(end = EchoSpacing.l))
}

@Composable
private fun WorkCard(w: AskWork, onClick: () -> Unit) {
    Column(Modifier.width(128.dp).clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(EchoSpacing.xs)) {
        CoverImage(w.cover, w.title, Modifier.size(128.dp))
        Text(w.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(w.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
    }
}

/** Copy · good · bad · again, under an answer. */
@Composable
private fun AnswerActions(text: String, onRetry: () -> Unit) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var rating by rememberSaveable { mutableStateOf(0) }
    Row(Modifier.offset(x = -EchoSpacing.s)) {
        EchoIconButton(EchoIcons.ContentCopy, stringResource(R.string.ask_copy), {
            scope.launch {
                clipboard.setClipEntry(androidx.compose.ui.platform.ClipEntry(android.content.ClipData.newPlainText("Nekohub", text)))
            }
        }, size = ComponentSize.XS)
        EchoIconButton(
            EchoIcons.ThumbUp, stringResource(R.string.ask_good), { rating = if (rating == 1) 0 else 1 },
            size = ComponentSize.XS, checked = rating == 1, checkedIcon = EchoIcons.ThumbUpFilled,
        )
        EchoIconButton(
            EchoIcons.ThumbDown, stringResource(R.string.ask_bad), { rating = if (rating == -1) 0 else -1 },
            size = ComponentSize.XS, checked = rating == -1, checkedIcon = EchoIcons.ThumbDownFilled,
        )
        EchoIconButton(EchoIcons.Refresh, stringResource(R.string.ask_retry), onRetry, size = ComponentSize.XS)
    }
}

/** Suggested next questions ("Only binaural", "Shorter · 30 min"). */
@Composable
private fun FollowUps(items: List<String>, onAsk: (String) -> Unit) {
    if (items.isEmpty()) return
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s)) {
        items.forEach { q -> SuggestionChip(onClick = { onAsk(q) }, label = { Text(q) }) }
        Spacer(Modifier.width(EchoSpacing.s))
    }
}

/** AI.4 Confirm playlist: name, tracks (each can go), Cancel · Create playlist. */
@Composable
private fun DraftAnswer(turnId: Long, a: AskAnswer.PlaylistDraft, callbacks: AskCallbacks) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    AnswerText(stringResource(R.string.ask_draft_intro))
    AnswerCard(Modifier.testTag("ask-draft")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EchoSpacing.l)) {
            CoverImage(a.tracks.firstOrNull()?.cover, null, Modifier.size(64.dp), shape = MaterialTheme.shapes.medium)
            Column(Modifier.weight(1f)) {
                Text(a.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    tracksSummary(a.tracks), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            EchoIconButton(EchoIcons.Edit, stringResource(R.string.ask_draft_rename), { renaming = true })
        }
        val visible = if (showAll) a.tracks else a.tracks.take(DRAFT_PREVIEW)
        Column(verticalArrangement = Arrangement.spacedBy(EchoSpacing.xxs)) {
            visible.forEachIndexed { i, t ->
                val shape = when {
                    visible.size == 1 && a.tracks.size <= DRAFT_PREVIEW -> RoundedCornerShape(16.dp)
                    i == 0 -> RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
                    i == visible.lastIndex && a.tracks.size <= DRAFT_PREVIEW -> RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 16.dp, bottomEnd = 16.dp)
                    else -> RoundedCornerShape(4.dp)
                }
                Surface(shape = shape, color = MaterialTheme.colorScheme.surface) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = EchoSpacing.s, top = EchoSpacing.s, bottom = EchoSpacing.s),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(EchoSpacing.m),
                    ) {
                        CoverImage(t.cover, null, Modifier.size(36.dp), shape = MaterialTheme.shapes.small)
                        Column(Modifier.weight(1f)) {
                            Text(t.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${t.subtitle} · ${formatClock(t.durationMs)}", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                            )
                        }
                        EchoIconButton(
                            EchoIcons.Close, stringResource(R.string.ask_draft_remove),
                            { callbacks.onRemoveFromDraft(turnId, a.tracks.indexOf(t)) }, size = ComponentSize.XS,
                        )
                    }
                }
            }
            if (a.tracks.size > DRAFT_PREVIEW) {
                Surface(
                    shape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 16.dp, bottomEnd = 16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    onClick = { showAll = !showAll },
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.m, vertical = EchoSpacing.m), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (showAll) "" else stringResource(R.string.ask_draft_more, a.tracks.size - DRAFT_PREVIEW),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            painterResource(EchoIcons.ExpandMore), null,
                            Modifier.let { if (showAll) it.graphicsRotate180() else it }, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s, Alignment.End)) {
            EchoButton(stringResource(android.R.string.cancel), { callbacks.onCancelDraft(turnId) }, style = ButtonStyle.Text)
            EchoButton(
                stringResource(R.string.ask_draft_create), { callbacks.onCreatePlaylist(turnId) },
                icon = EchoIcons.Check, enabled = a.tracks.isNotEmpty(), modifier = Modifier.testTag("ask-create-playlist"),
            )
        }
    }
    if (renaming) {
        var name by rememberSaveable { mutableStateOf(a.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.ask_draft_rename)) },
            text = {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.ask_draft_name)) }, singleLine = true)
            },
            confirmButton = { TextButton(onClick = { callbacks.onRenameDraft(turnId, name); renaming = false }) { Text(stringResource(android.R.string.ok)) } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

private const val DRAFT_PREVIEW = 3

private fun tracksSummary(tracks: List<AskTrack>): String =
    "${tracks.size} ${if (tracks.size == 1) "track" else "tracks"} · ${formatDuration(tracks.sumOf { it.durationMs })}"

/** AI.5 Playlist created. */
@Composable
private fun CreatedAnswer(turnId: Long, a: AskAnswer.PlaylistCreated, callbacks: AskCallbacks) {
    val text = stringResource(R.string.ask_created, a.name)
    AnswerText(text)
    AnswerCard(Modifier.testTag("ask-created")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EchoSpacing.l)) {
            CoverImage(a.tracks.firstOrNull()?.cover, null, Modifier.size(56.dp), shape = MaterialTheme.shapes.medium)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EchoSpacing.xs)) {
                    Icon(painterResource(EchoIcons.Check), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.ask_created_badge), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(a.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(tracksSummary(a.tracks), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s)) {
            EchoButton(stringResource(R.string.ask_play), { callbacks.onPlay(a.tracks) }, icon = EchoIcons.PlayArrowFilled)
            EchoButton(stringResource(R.string.ask_open_library), { callbacks.onOpenPlaylist(a.playlistId) }, style = ButtonStyle.Tonal, icon = EchoIcons.OpenInNew)
        }
    }
    AnswerActions(text, onRetry = { callbacks.onRetry(turnId) })
    FollowUps(a.followUps, callbacks.onAsk)
}

/** AI.6 Results (Manga + Hentai), and JAV movies. */
@Composable
private fun MixedAnswer(turnId: Long, a: AskAnswer.Mixed, callbacks: AskCallbacks) {
    if (a.steps.isNotEmpty() && a.stepsSummary != null) StepsPill(a.steps, a.stepsSummary)
    AnswerText(a.text)
    if (a.manga.isNotEmpty()) {
        SectionLabel(EchoIcons.Book, stringResource(R.string.ask_section_manga))
        Row(Modifier.padding(end = EchoSpacing.l), horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s)) {
            a.manga.take(3).forEach { g ->
                Column(Modifier.weight(1f).clickable { callbacks.onOpenGallery(g.id) }, verticalArrangement = Arrangement.spacedBy(EchoSpacing.xs)) {
                    Box {
                        CoverImage(g.cover, g.title, Modifier.fillMaxWidth().aspectRatio(0.7f))
                        if (g.pages > 0) CoverBadge("${g.pages}p", Modifier.align(Alignment.BottomStart).padding(EchoSpacing.s))
                    }
                    Text(g.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            repeat(3 - a.manga.size.coerceAtMost(3)) { Spacer(Modifier.weight(1f)) }
        }
        if (a.mangaTotal > a.manga.size) {
            EchoButton(
                stringResource(R.string.ask_see_all, a.mangaTotal, stringResource(R.string.ask_section_manga)),
                { callbacks.onSeeAllManga(a.query?.let(app.echo.core.ai.AiQueryBuilder::plainKeyword).orEmpty()) },
                style = ButtonStyle.Text, icon = EchoIcons.ArrowForward,
            )
        }
    }
    val first = a.hentai.firstOrNull()
    if (first != null) {
        SectionLabel(EchoIcons.Anime, stringResource(R.string.ask_section_hentai))
        a.hentaiText?.let { AnswerText(it) }
        Box(Modifier.padding(end = EchoSpacing.l).clickable { callbacks.onOpenHentai(first.titleId) }) {
            CoverImage(first.cover, first.title, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            CoverBadge("EP ${first.episode}", Modifier.align(Alignment.TopStart).padding(EchoSpacing.s))
            Box(
                Modifier.align(Alignment.Center).size(56.dp).background(MaterialTheme.colorScheme.inverseSurface, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(EchoIcons.PlayArrowFilled), null, tint = MaterialTheme.colorScheme.inverseOnSurface)
            }
        }
        if (a.hentai.size > 1) {
            Text(first.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s)) {
                items(a.hentai.drop(1), key = { it.titleId }) { e ->
                    Column(Modifier.width(176.dp).clickable { callbacks.onOpenHentai(e.titleId) }, verticalArrangement = Arrangement.spacedBy(EchoSpacing.xs)) {
                        CoverImage(e.cover, e.title, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                        Text(e.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                item { Spacer(Modifier.width(EchoSpacing.s)) }
            }
        }
    }
    if (a.movies.isNotEmpty()) {
        SectionLabel(EchoIcons.Movie, "JAV")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s)) {
            items(a.movies, key = { it.id }) { m ->
                Column(Modifier.width(176.dp).clickable { callbacks.onOpenMovie(m.id) }, verticalArrangement = Arrangement.spacedBy(EchoSpacing.xs)) {
                    CoverImage(m.cover, m.title, Modifier.fillMaxWidth().aspectRatio(1.49f))
                    Text(m.code, style = MaterialTheme.typography.labelLarge)
                    Text(m.title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            item { Spacer(Modifier.width(EchoSpacing.s)) }
        }
    }
    AnswerActions(a.text, onRetry = { callbacks.onRetry(turnId) })
}

@Composable
private fun SectionLabel(@DrawableRes icon: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s)) {
        Icon(painterResource(icon), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** AI.8 You're offline, and the provider's errors: icon, title, a line, Try again. */
@Composable
private fun NoticeCard(@DrawableRes icon: Int, title: String, body: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    AnswerCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EchoSpacing.m)) {
            Icon(painterResource(icon), null, Modifier.size(20.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
        if (body.isNotBlank()) {
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        EchoButton(stringResource(R.string.ask_try_again), onRetry, style = ButtonStyle.Tonal, icon = EchoIcons.Refresh)
    }
}

// Input ---------------------------------------------------------------------------------------------------------------

/** The message field, voice and send (stop while answering). Disabled without a key (AI.0). */
@Composable
private fun AskInput(enabled: Boolean, busy: Boolean, onSend: (String) -> Unit, onStop: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val send = { if (text.isNotBlank() && !busy) { onSend(text); text = "" } }
    val context = LocalContext.current
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { text = it }
        }
    }
    val canVoice = remember(context) {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(context.packageManager) != null
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.l, vertical = EchoSpacing.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s),
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = if (enabled) 1f else 0.6f),
            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
        ) {
            Row(Modifier.padding(start = EchoSpacing.xl, end = EchoSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
                val hint = stringResource(if (enabled) R.string.ask_input_hint else R.string.ask_input_setup)
                BasicTextField(
                    value = text,
                    onValueChange = {
                        // A hardware Enter sends rather than starting a new line.
                        if ('\n' in it) { text = it.replace("\n", "").take(MAX_QUESTION); send() } else text = it.take(MAX_QUESTION)
                    },
                    enabled = enabled,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    modifier = Modifier.weight(1f).padding(vertical = EchoSpacing.l).testTag("ask-input"),
                    decorationBox = { inner ->
                        Box {
                            if (text.isEmpty()) {
                                Text(
                                    hint, style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.6f),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        }
                    },
                )
                EchoIconButton(
                    EchoIcons.Mic, stringResource(R.string.ask_voice),
                    {
                        voice.launch(
                            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM),
                        )
                    },
                    enabled = enabled && canVoice,
                )
            }
        }
        if (busy) {
            EchoIconButton(
                EchoIcons.StopFilled, stringResource(R.string.ask_stop), onStop,
                style = IconButtonStyle.Filled, size = ComponentSize.M, shape = IconButtonShape.Square,
                modifier = Modifier.testTag("ask-stop"),
            )
        } else {
            EchoIconButton(
                EchoIcons.ArrowUpward, stringResource(R.string.ask_send), send,
                style = IconButtonStyle.Filled, size = ComponentSize.M, shape = IconButtonShape.Square,
                enabled = enabled && text.isNotBlank(),
                modifier = Modifier.testTag("ask-send"),
            )
        }
    }
}

/** Questions stay short: the free tiers count every token. */
const val MAX_QUESTION = 300

// AI.7 Chats ----------------------------------------------------------------------------------------------------------

@Composable
private fun ChatsPage(state: AskUiState, callbacks: AskCallbacks) {
    var query by rememberSaveable { mutableStateOf("") }
    var confirmDeleteAll by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    Column(Modifier.fillMaxHeight()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            EchoIconButton(EchoIcons.ArrowBack, stringResource(R.string.ask_back), { callbacks.onShowChats(false) })
            Text(
                stringResource(R.string.ask_history), style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f).padding(start = EchoSpacing.s).semantics { heading() },
            )
            EchoIconButton(
                EchoIcons.Delete, stringResource(R.string.ask_chats_delete_all), { confirmDeleteAll = true },
                enabled = state.chats.isNotEmpty(),
            )
        }
        InlineSearchBar(
            query, { query = it }, stringResource(R.string.ask_chats_search),
            Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.l, vertical = EchoSpacing.s),
        )
        val shown = state.chats.filter { query.isBlank() || it.title.contains(query.trim(), ignoreCase = true) }
        val now = state.now.takeIf { it > 0 } ?: System.currentTimeMillis()
        val groups = shown.groupBy {
            when {
                sameDay(it.time, now) -> R.string.ask_chats_today
                now - it.time < 7 * DateUtils.DAY_IN_MILLIS -> R.string.ask_chats_week
                else -> R.string.ask_chats_older
            }
        }
        Box(Modifier.weight(1f)) {
            if (shown.isEmpty()) {
                Text(
                    stringResource(R.string.ask_chats_empty), style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.Center),
                )
            }
            LazyColumn(Modifier.fillMaxWidth()) {
                listOf(R.string.ask_chats_today, R.string.ask_chats_week, R.string.ask_chats_older).forEach { label ->
                    val chats = groups[label] ?: return@forEach
                    item(key = "label-$label") {
                        Text(
                            stringResource(label), style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = EchoSpacing.l, top = EchoSpacing.m, bottom = EchoSpacing.s),
                        )
                    }
                    item(key = "group-$label") {
                        SegmentedList {
                            chats.forEach { chat ->
                                item { ChatRow(chat, chatTime(context, chat.time, label), callbacks) }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.size(96.dp)) }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = EchoSpacing.l, end = EchoSpacing.l, bottom = EchoSpacing.l, top = EchoSpacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.ask_chats_note), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
            )
            ExtendedFloatingActionButton(
                onClick = callbacks.onNewChat,
                icon = { Icon(painterResource(EchoIcons.AutoAwesome), null) },
                text = { Text(stringResource(R.string.ask_new_chat)) },
                modifier = Modifier.testTag("ask-new-chat"),
            )
        }
    }
    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            title = { Text(stringResource(R.string.ask_chats_delete_all)) },
            confirmButton = {
                TextButton(onClick = { callbacks.onDeleteAllChats(); confirmDeleteAll = false }) { Text(stringResource(R.string.ask_chat_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteAll = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

@Composable
private fun ChatRow(chat: AskChat, time: String, callbacks: AskCallbacks) {
    var menu by remember { mutableStateOf(false) }
    val sections = chat.sections.ifEmpty { listOf(AskFilter.ALL) }
    val names = filterNames()
    val supporting = (listOf(sections.joinToString(" · ") { names.getValue(it) }) + listOfNotNull(chat.note, time)).joinToString(" · ")
    SegmentedListItem(
        headline = chat.title,
        supporting = supporting,
        onClick = { callbacks.onOpenChat(chat.id) },
        headlineMaxLines = 1,
        leading = {
            Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.surface, CircleShape), contentAlignment = Alignment.Center) {
                val icon = if (chat.note != null) EchoIcons.PlaylistAdd else filterIcon(sections.first())
                Icon(painterResource(icon), null, Modifier.size(20.dp))
            }
        },
        trailing = {
            Box {
                EchoIconButton(EchoIcons.MoreVert, stringResource(R.string.ask_more), { menu = true })
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.ask_chat_delete)) },
                        leadingIcon = { Icon(painterResource(EchoIcons.Delete), null) },
                        onClick = { menu = false; callbacks.onDeleteChat(chat.id) },
                    )
                }
            }
        },
    )
}

private fun sameDay(a: Long, b: Long): Boolean {
    val ca = java.util.Calendar.getInstance().apply { timeInMillis = a }
    val cb = java.util.Calendar.getInstance().apply { timeInMillis = b }
    return ca.get(java.util.Calendar.YEAR) == cb.get(java.util.Calendar.YEAR) &&
        ca.get(java.util.Calendar.DAY_OF_YEAR) == cb.get(java.util.Calendar.DAY_OF_YEAR)
}

/** "9:12" today, "Tue" this week, "3 Nov" before. */
private fun chatTime(context: android.content.Context, time: Long, group: Int): String = when (group) {
    R.string.ask_chats_today -> DateFormat.getTimeFormat(context).format(java.util.Date(time))
    R.string.ask_chats_week -> DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY)
    else -> DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR)
}
