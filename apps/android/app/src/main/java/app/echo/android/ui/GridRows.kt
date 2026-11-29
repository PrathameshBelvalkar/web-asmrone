package app.echo.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import app.echo.designsystem.tokens.EchoSpacing

/** A grid item as wide as the grid (headers and rows above the covers). */
val FullWidth: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }

/** A row inside a grid that reaches the screen's edges: it brings its own margin. */
@Composable
fun Edge(content: @Composable () -> Unit) = Box(
    Modifier.layout { measurable, constraints ->
        val extra = EchoSpacing.screenMargin.roundToPx() * 2
        val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = constraints.maxWidth + extra))
        layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
    },
) { content() }
