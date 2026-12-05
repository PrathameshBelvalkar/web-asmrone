package app.echo.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.echo.designsystem.component.echo.CompactMiniPlayer
import app.echo.designsystem.component.echo.PlayerSheet
import app.echo.designsystem.component.echo.PlayerSheetState
import app.echo.designsystem.component.echo.PlayerSheetValue
import app.echo.designsystem.component.echo.rememberPlayerSheetState
import app.echo.designsystem.component.m3e.EchoNavigationBar
import app.echo.designsystem.component.m3e.sectionDestinations
import app.echo.designsystem.theme.EchoTheme
import app.echo.designsystem.tokens.EchoSizes
import app.echo.designsystem.tokens.EchoSpacing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The mini player and the navigation bar in one row, laid out as the app shell does. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class BottomRowTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var sheet: PlayerSheetState
    private var plays = 0

    private fun show() = compose.setContent {
        EchoTheme {
            sheet = rememberPlayerSheetState()
            var tab by remember { mutableIntStateOf(0) }
            val down by remember { derivedStateOf { sheet.expandFraction == 0f } }
            Box(Modifier.fillMaxSize()) {
                EchoNavigationBar(
                    sectionDestinations("Home", "Search", "Library"), tab, { tab = it },
                    Modifier.align(Alignment.BottomCenter).zIndex(if (down) 1f else 0f).testTag("navbar"), compact = true,
                )
                PlayerSheet(
                    state = sheet,
                    collapsedBottom = EchoSpacing.s,
                    miniPlayer = {
                        CompactMiniPlayer(
                            "Title", "Artist", null, isPlaying = false, progress = { 0f }, onPlayPause = { plays++ }, onClick = sheet::expand,
                            modifier = Modifier.padding(
                                start = EchoSpacing.bottomRowMargin,
                                end = EchoSpacing.bottomRowMargin + EchoSizes.navigationBarCompactWidth + EchoSpacing.miniPlayerBesideNavBar,
                            ).testTag("miniplayer"),
                        )
                    },
                    fullPlayer = { Text("Full player") },
                )
            }
        }
    }

    @Test
    fun tabsAndPlayStayTappableBesideEachOther() {
        show()
        compose.onNodeWithContentDescription("Library").performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Home").performClick().assertIsSelected()
        compose.onNodeWithContentDescription("Play").performClick()
        assertEquals(1, plays)
        assertEquals(PlayerSheetValue.Collapsed, sheet.currentValue)
    }

    @Test
    fun miniPlayerSitsLevelWithTheTabsAndClearOfThem() {
        show()
        val mini = compose.onNodeWithTag("miniplayer").getUnclippedBoundsInRoot()
        val home = compose.onNodeWithContentDescription("Home").getUnclippedBoundsInRoot()
        assertEquals(212f, (mini.right - mini.left).value, 1f)
        assertTrue("$mini $home", mini.right < home.left)
        assertEquals((mini.top + mini.bottom).value, (home.top + home.bottom).value, 2f)
    }

    @Test
    fun dragAndTapOpenThePlayerOverTheTabs() {
        show()
        compose.onNodeWithTag("miniplayer").performTouchInput { swipeUp(startY = centerY, endY = centerY - 1500f) }
        compose.waitForIdle()
        assertEquals(PlayerSheetValue.Expanded, sheet.currentValue)
        compose.runOnIdle { sheet.collapse() }
        compose.waitForIdle()
        compose.onNodeWithText("Title").performClick()
        compose.waitForIdle()
        assertEquals(PlayerSheetValue.Expanded, sheet.currentValue)
        compose.onNodeWithText("Full player").assertIsDisplayed()
    }
}
