package app.echo.android.feature.manga.reader

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.echo.data.model.Gallery
import app.echo.data.model.ReaderSettings
import app.echo.data.model.ReadingMode
import app.echo.data.repository.Load
import app.echo.designsystem.theme.EchoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Dragging the page slider turns the page once, and nothing pulls the reader back. */
@RunWith(AndroidJUnit4::class)
class ReaderSliderTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var page by mutableIntStateOf(5)
    private var mode by mutableStateOf(ReadingMode.PAGED_RTL)
    private val reported = mutableListOf<Int>()

    @Test
    fun aDragTurnsThePageOnceInEveryMode() {
        compose.setContent {
            EchoTheme(darkTheme = true) {
                MangaReaderScreen(
                    state = MangaReaderUiState(
                        gallery = Load.Content(Gallery("g1", "Title", "Artist", 100, "JP")),
                        page = page, settings = ReaderSettings(readingMode = mode), menusShown = true, hintsShown = false,
                    ),
                    onBack = {}, onPage = { reported += it; page = it }, onCentreTap = {}, onEnd = {}, onOpenSheet = {}, onCloseSheet = {},
                    onHideHints = {}, onRetry = {}, onEditDisplay = {}, onEditReading = {}, onToggleForGallery = {},
                )
            }
        }
        listOf(ReadingMode.PAGED_RTL, ReadingMode.PAGED_VERTICAL, ReadingMode.TWO_PAGES, ReadingMode.LONG_STRIP).forEach { next ->
            mode = next
            compose.waitForIdle()
            reported.clear()
            val before = page
            val from = before / 100f
            val to = if (before < 50) 0.8f else 0.2f
            compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).performTouchInput {
                down(Offset(width * from, centerY))
                repeat(40) { i -> moveTo(Offset(width * (from + (to - from) * (i + 1) / 40), centerY), delayMillis = 8) }
            }
            compose.waitForIdle()
            assertTrue("$next turned during the drag: $reported", reported.isEmpty())
            compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).performTouchInput { up() }
            compose.waitForIdle()
            val target = reported.first()
            assertTrue("$next went to $target", kotlin.math.abs(target - to * 100) < 6)
            // The reader may settle on the spread's later page; never on one it passed.
            assertTrue("$next reported $reported", reported.all { it - target in 0..1 })
            assertEquals(reported.last(), page)
        }
    }
}
