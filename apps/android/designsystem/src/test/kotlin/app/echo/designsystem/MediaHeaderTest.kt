package app.echo.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import app.echo.designsystem.component.echo.LikeButton
import app.echo.designsystem.component.echo.MediaHeader
import app.echo.designsystem.component.m3e.ComponentSize
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.theme.EchoTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 1.5's header: the text gives way so that the buttons end with the cover, and all four fit beside it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h915dp-420dpi")
class MediaHeaderTest {
    @get:Rule val compose = createComposeRule()

    private data class Case(val width: Int, val fontScale: Float, val title: String)

    /** All cases in one activity: one each would be 18 more in the process the screenshot tests run in. */
    @Test
    fun nothingGoesBelowOrPastTheCover() {
        val cases = listOf(320, 360, 412).flatMap { w -> listOf(1f, 1.3f, 2f).flatMap { f -> listOf("Rain", LONG).map { Case(w, f, it) } } }
        var case by mutableStateOf(cases.first())
        compose.setContent {
            EchoTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, case.fontScale)) {
                    Column {
                        Box(Modifier.width(case.width.dp).testTag("header")) {
                            MediaHeader(case.title, "A circle with a rather long name", listOf("RJ01234567 · 12 tracks · 2h 14m"), null) {
                                EchoIconButton(EchoIcons.PlayArrowFilled, "Play", {})
                                EchoIconButton(EchoIcons.Shuffle, "Shuffle", {})
                                LikeButton(false, {}, size = ComponentSize.S)
                                EchoIconButton(EchoIcons.PlaylistAdd, "Add", {})
                            }
                        }
                    }
                }
            }
        }
        cases.forEach {
            case = it
            compose.waitForIdle()
            check(it)
        }
    }

    private fun check(case: Case) {
        val (width, _, title) = case
        // The header is as tall as the cover.
        val header = compose.onNodeWithTag("header").getUnclippedBoundsInRoot()
        val cover = (width - 32 - 16 - 184f).coerceIn(116f, 148f)
        assertTrue("$case height ${header.bottom - header.top}", (header.bottom - header.top).value <= cover + 1f)
        val titleBounds = compose.onNodeWithText(title).getUnclippedBoundsInRoot()
        // Circles are 40 dp of each 48 dp target, so targets that touch are circles 8 dp apart.
        val targets = listOf("Play", "Shuffle", "Like", "Add").map { bounds(it) }
        targets.zipWithNext { a, b -> assertTrue("$case gap ${b.left - a.left}", (b.left - a.left).value >= (if (width < 348) 40f else 47.5f)) }
        for (name in listOf("Play", "Shuffle", "Like", "Add")) {
            val b = bounds(name)
            assertTrue("$case $name $b", b.bottom.value <= header.bottom.value + 1f)
            assertTrue("$case $name $b", b.right.value <= width - 16 + 5f)
            assertTrue("$case $name over the title $b $titleBounds", b.top.value >= titleBounds.bottom.value - 1f)
        }
        assertTrue("$case title $titleBounds", titleBounds.bottom > titleBounds.top)
    }

    /** As drawn: the row is scaled down on the smallest screens. */
    private fun bounds(name: String): DpRect = with(compose.density) {
        compose.onNodeWithContentDescription(name).fetchSemanticsNode().boundsInRoot.let { DpRect(it.left.toDp(), it.top.toDp(), it.right.toDp(), it.bottom.toDp()) }
    }

    private companion object {
        const val LONG = "03. Ear cleaning and whispered talk on a rainy night, from the left ear to the right and back again, with a heartbeat"
    }
}
