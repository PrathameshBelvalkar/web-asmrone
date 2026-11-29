package app.echo.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.echo.android.container
import app.echo.data.model.Section
import kotlinx.coroutines.flow.map

/** The sections to show: chosen, allowed, and (with the real catalogue) working. ASMR alone until the profile loads. */
@Composable
fun visibleSections(): Set<Section> {
    val container = LocalContext.current.container
    val sections by remember(container) { container.profile.profile.map { it.visibleSections.toSet() } }.collectAsStateWithLifecycle(setOf(Section.ASMR))
    return sections
}
