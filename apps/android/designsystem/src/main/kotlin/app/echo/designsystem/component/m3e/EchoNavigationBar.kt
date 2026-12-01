package app.echo.designsystem.component.m3e

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ripple
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoPreviews
import app.echo.designsystem.preview.EchoThemesPreview
import app.echo.designsystem.theme.EchoShapes
import app.echo.designsystem.tokens.EchoElevation
import app.echo.designsystem.tokens.EchoSizes
import app.echo.designsystem.tokens.EchoSpacing

/** One destination of the [EchoNavigationBar]. */
data class NavDestination(val label: String, @DrawableRes val icon: Int, @DrawableRes val selectedIcon: Int)

/**
 * Floating navigation bar (Figma "Nav bar options" › F and F3): a small pill on surfaceContainer. On its own it is
 * centred and the active destination shows its label; [compact], it is icons only and sits at the end of the row,
 * leaving the rest to the mini player. Applies the navigation bar insets itself.
 */
@Composable
fun EchoNavigationBar(
    destinations: List<NavDestination>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val motion = MaterialTheme.motionScheme
    val bias by animateFloatAsState(if (compact) 1f else 0f, motion.defaultSpatialSpec(), label = "navPosition")
    val gap by animateDpAsState(if (compact) EchoSpacing.none else EchoSpacing.xs, motion.defaultEffectsSpec(), label = "navGap")
    Box(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = EchoSpacing.bottomRowMargin, vertical = EchoSpacing.s),
    ) {
        Surface(
            modifier = Modifier.align(BiasAlignment(bias, 0f)).height(EchoSizes.navigationBarHeight),
            shape = EchoShapes.Full,
            color = MaterialTheme.colorScheme.surfaceContainer,
            shadowElevation = EchoElevation.level2,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        ) {
            Row(
                Modifier.padding(EchoSpacing.xs).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                destinations.forEachIndexed { index, destination ->
                    NavItem(
                        destination = destination,
                        selected = index == selected,
                        showLabel = index == selected && !compact,
                        onClick = { onSelect(index) },
                    )
                }
            }
        }
    }
}

@Composable
private fun NavItem(destination: NavDestination, selected: Boolean, showLabel: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val container by animateColorAsState(
        if (selected) colors.secondaryContainer else colors.secondaryContainer.copy(alpha = 0f), motion.fastEffectsSpec(), label = "nav",
    )
    val content by animateColorAsState(
        if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant, motion.fastEffectsSpec(), label = "navContent",
    )
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .height(EchoSizes.navItem)
            .widthIn(min = EchoSizes.navItem)
            .clip(EchoShapes.Full)
            .background(container)
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.Tab,
                interactionSource = interaction,
                indication = ripple(),
            )
            // The label comes and goes; the name doesn't.
            .semantics { contentDescription = destination.label }
            .padding(horizontal = EchoSpacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(if (selected) destination.selectedIcon else destination.icon),
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(EchoSizes.icon),
        )
        AnimatedVisibility(
            visible = showLabel,
            enter = expandHorizontally(motion.defaultEffectsSpec()) + fadeIn(motion.defaultEffectsSpec()),
            exit = shrinkHorizontally(motion.defaultEffectsSpec()) + fadeOut(motion.fastEffectsSpec()),
        ) {
            Text(
                destination.label,
                style = MaterialTheme.typography.labelLargeEmphasized,
                color = content,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(start = EchoSpacing.s, end = EchoSpacing.xs).clearAndSetSemantics {},
            )
        }
    }
}

/** The three destinations every section has (Home / Search / Library). */
fun sectionDestinations(home: String, search: String, library: String) = listOf(
    NavDestination(home, EchoIcons.Home, EchoIcons.HomeFilled),
    NavDestination(search, EchoIcons.Search, EchoIcons.SearchFilled),
    NavDestination(library, EchoIcons.LibraryMusic, EchoIcons.LibraryMusicFilled),
)

@EchoPreviews
@Composable
private fun EchoNavigationBarPreview() = EchoThemesPreview {
    val destinations = sectionDestinations("Home", "Search", "Library")
    EchoNavigationBar(destinations, selected = 0, onSelect = {})
    EchoNavigationBar(destinations, selected = 2, onSelect = {})
    EchoNavigationBar(destinations, selected = 0, onSelect = {}, compact = true)
}

