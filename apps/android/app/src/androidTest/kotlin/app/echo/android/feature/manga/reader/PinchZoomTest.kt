package app.echo.android.feature.manga.reader

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PinchZoomTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun twoFingersZoomAndAZoomedPageDoesNotTurn() {
        var page = -1
        compose.setContent {
            val pager = rememberPagerState { 3 }
            page = pager.settledPage
            HorizontalPager(pager, Modifier.size(300.dp).testTag("pager")) { i ->
                Box(Modifier.fillMaxSize().pinchZoom(active = pager.settledPage == i)) { Box(Modifier.fillMaxSize().testTag("page$i")) }
            }
        }
        fun zoomed() = compose.onNodeWithTag("page0").fetchSemanticsNode().let { it.layoutInfo.coordinates.localToRootOf(it) > it.size.width * 1.2f }
        compose.onNodeWithTag("pager").performTouchInput {
            pinch(center - Offset(40f, 0f), center - Offset(160f, 0f), center + Offset(40f, 0f), center + Offset(160f, 0f))
        }
        compose.waitForIdle()
        assertTrue(zoomed())
        compose.onNodeWithTag("pager").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(0, page)
        compose.onNodeWithTag("pager").performTouchInput {
            pinch(center - Offset(200f, 0f), center - Offset(20f, 0f), center + Offset(200f, 0f), center + Offset(20f, 0f))
        }
        compose.onNodeWithTag("pager").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(1, page)
    }
}

/** How wide the node is drawn, zoom included. */
private fun androidx.compose.ui.layout.LayoutCoordinates.localToRootOf(node: androidx.compose.ui.semantics.SemanticsNode): Float =
    localToWindow(Offset(node.size.width.toFloat(), 0f)).x - localToWindow(Offset.Zero).x
