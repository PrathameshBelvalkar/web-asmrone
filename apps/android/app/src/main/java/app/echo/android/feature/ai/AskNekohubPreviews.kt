package app.echo.android.feature.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import app.echo.designsystem.preview.EchoPreviewTheme
import app.echo.designsystem.preview.EchoPreviewThemes
import app.echo.designsystem.preview.EchoScreenPreviews
import app.echo.designsystem.theme.EchoTheme
import app.echo.designsystem.tokens.EchoSizes

/*
 * AI.0–AI.8 as screenshot tests: the sheet's content on a stand-in for the modal sheet (a real ModalBottomSheet is a
 * separate window the preview tests can't capture).
 */

private const val NOW = 1_764_900_000_000L

private val Ready = AskUiState(hasKey = true, profileName = "Pat")

private val RainQuestion = "Make me a sleep playlist with rain sounds, about an hour long"

private val WorksAnswer = AskAnswer.Works(
    steps = listOf(
        AskStep("Read your liked ASMR · 42 works", true),
        AskStep("Searched asmr.one · rain, sleep, binaural", true),
        AskStep("Picked tracks to fill about 1 h", true),
    ),
    stepsSummary = "42 liked works, 1 search",
    text = "Here are 6 rainy works for sleep. Together they run 1 h 04 min, and 4 of them are binaural.",
    works = SampleWorks,
    tracks = SampleTracks,
    followUps = listOf("Only binaural", "Shorter · 30 min", "No talking"),
)

@Composable
private fun SheetPreview(theme: EchoPreviewTheme, state: AskUiState) = EchoTheme(theme.config) {
    val full = state.showingChats || state.turns.isNotEmpty() || state.expanded
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = EchoSizes.SCRIM_ALPHA)))
        Surface(
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .let { if (full) it.padding(top = 40.dp).fillMaxHeight() else it },
        ) {
            Column { SheetBody(state) }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ColumnScope.SheetBody(state: AskUiState) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { BottomSheetDefaults.DragHandle() }
    AskNekohubContent(state, AskCallbacks(), remember { SnackbarHostState() }, onClose = {})
}

@EchoScreenPreviews
@Composable
private fun Ai0SetupPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) =
    SheetPreview(theme, AskUiState(hasKey = false, profileName = "Pat"))

@EchoScreenPreviews
@Composable
private fun Ai1StartPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) =
    SheetPreview(theme, Ready)

@EchoScreenPreviews
@Composable
private fun Ai2AnsweringPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) =
    SheetPreview(
        theme,
        Ready.copy(
            busy = true,
            turns = listOf(
                AskTurn(
                    1, RainQuestion,
                    AskAnswer.Working(
                        listOf(
                            AskStep("Read your liked ASMR · 42 works", true),
                            AskStep("Searched asmr.one · rain, sleep, binaural", true),
                            AskStep("Picking tracks to fill about 1 h…", false),
                        ),
                    ),
                ),
            ),
        ),
    )

@EchoScreenPreviews
@Composable
private fun Ai3ResultsPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) =
    SheetPreview(theme, Ready.copy(turns = listOf(AskTurn(1, RainQuestion, WorksAnswer)), sections = listOf(AskFilter.ASMR)))

@EchoScreenPreviews
@Composable
private fun Ai4ConfirmPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) =
    SheetPreview(
        theme,
        Ready.copy(turns = listOf(AskTurn(2, "Save it as Rainy sleep", AskAnswer.PlaylistDraft("Rainy sleep", SampleTracks))), sections = listOf(AskFilter.ASMR)),
    )

@EchoScreenPreviews
@Composable
private fun Ai5CreatedPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) =
    SheetPreview(
        theme,
        Ready.copy(
            turns = listOf(
                AskTurn(
                    2, "Save it as Rainy sleep",
                    AskAnswer.PlaylistCreated("Rainy sleep", 7, SampleTracks, listOf("Set a sleep timer for 1 h", "Make one for focus")),
                ),
            ),
            sections = listOf(AskFilter.ASMR),
        ),
    )

@EchoScreenPreviews
@Composable
private fun Ai6MixedPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) =
    SheetPreview(
        theme,
        Ready.copy(
            turns = listOf(
                AskTurn(
                    1, "More by the artist of my last manga, and is there a hentai of it?",
                    AskAnswer.Mixed(
                        text = "Artist Name has 12 galleries. These are the most popular:",
                        manga = (1..3).map { AskGallery("g$it", "Gallery title $it", 23) },
                        mangaTotal = 12,
                        hentaiText = "Yes, one adaptation:",
                        hentai = listOf(AskEpisode("h1", "Title name", 1)),
                    ),
                ),
            ),
            sections = listOf(AskFilter.MANGA, AskFilter.HENTAI),
        ),
    )

@EchoScreenPreviews
@Composable
private fun Ai7ChatsPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) =
    SheetPreview(
        theme,
        Ready.copy(
            showingChats = true,
            now = NOW,
            chats = listOf(
                AskChat(1, "Rainy sleep playlist", listOf(AskFilter.ASMR), "Playlist created", NOW),
                AskChat(2, "More by Artist Name", listOf(AskFilter.MANGA, AskFilter.HENTAI), null, NOW - 3_600_000),
                AskChat(3, "Ear cleaning, no talking", listOf(AskFilter.ASMR), null, NOW - 3 * 86_400_000L),
                AskChat(4, "New releases this month", listOf(AskFilter.JAV), null, NOW - 4 * 86_400_000L),
                AskChat(5, "Long-strip, full colour", listOf(AskFilter.MANGA), null, NOW - 5 * 86_400_000L),
            ),
        ),
    )

@EchoScreenPreviews
@Composable
private fun Ai8OfflinePreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) =
    SheetPreview(theme, Ready.copy(turns = listOf(AskTurn(1, "Find ASMR with rain sounds", AskAnswer.Offline))))
