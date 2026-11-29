package app.echo.designsystem.component.echo

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.echo.designsystem.preview.EchoPreviews
import app.echo.designsystem.preview.EchoThemesPreview
import app.echo.designsystem.tokens.EchoSpacing

/** One lyric line: time label ("1:42"), the (translated) text, and the Japanese original under it. */
data class LyricLine(val time: String, val text: String, val original: String? = null)

/**
 * Synced lyrics (Figma "Echo · Synced lyrics", 1.10): the current line is full size and colour with a primary bar on
 * its left; past lines fade to 35%, coming lines to 50%. Every line is laid out at the current line's size and drawn
 * smaller while it isn't, so a line growing never moves the others, and size, colour, fade and bar move together.
 * The list glides so the current line stays a third of the way down; it waits while you scroll. Tap a line to seek.
 */
@Composable
fun SyncedLyrics(
    lines: List<LyricLine>,
    current: Int,
    onLineClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    showOriginal: Boolean = true,
    showTranslation: Boolean = true,
    /** 1.10 Text size: 1 = default; the lyric lines grow with it, the timestamps don't. */
    textScale: Float = 1f,
    contentPadding: PaddingValues = PaddingValues(horizontal = EchoSpacing.sectionPadding, vertical = EchoSpacing.xl),
) {
    val listState = rememberLazyListState()
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    var following by remember { mutableStateOf(true) }
    LaunchedEffect(dragged) {
        if (dragged) {
            following = false
        } else if (!following) {
            delay(FOLLOW_AGAIN_MS)
            following = true
        }
    }
    var placed by remember(lines) { mutableStateOf(false) }
    LaunchedEffect(current, following, lines, textScale) {
        if (current < 0 || !following || current > lines.lastIndex) return@LaunchedEffect
        if (!placed) {
            // Opening the page: no animation from the top.
            val height = snapshotFlow { listState.layoutInfo.viewportSize.height }.first { it > 0 }
            listState.scrollToItem(current, -(height * CURRENT_AT).toInt())
            placed = true
        } else {
            listState.glideTo(current)
        }
    }
    LazyColumn(
        modifier = modifier.fadingEdges(),
        state = listState,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(EchoSpacing.l),
    ) {
        itemsIndexed(lines) { index, line ->
            LyricRow(
                line = line,
                state = when {
                    index == current -> LineState.CURRENT
                    index < current -> LineState.PAST
                    else -> LineState.COMING
                },
                onClick = {
                    following = true
                    onLineClick(index)
                },
                showOriginal = showOriginal,
                showTranslation = showTranslation,
                textScale = textScale,
            )
        }
    }
}

/** Lines fade out at the top and bottom instead of being cut. */
private fun Modifier.fadingEdges(): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val edge = EdgeFade.toPx()
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), endY = edge), blendMode = BlendMode.DstIn, size = Size(size.width, edge))
    drawRect(
        Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = size.height - edge, endY = size.height),
        topLeft = Offset(0f, size.height - edge), size = Size(size.width, edge), blendMode = BlendMode.DstIn,
    )
}

private val EdgeFade = 40.dp

private enum class LineState { PAST, CURRENT, COMING }

@Composable
private fun LyricRow(
    line: LyricLine,
    state: LineState,
    onClick: () -> Unit,
    showOriginal: Boolean,
    showTranslation: Boolean,
    textScale: Float,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val transition = updateTransition(state, label = "line")
    // 0 = another line, 1 = the current one.
    val focus by transition.animateFloat({ tween(LINE_MS, easing = FastOutSlowInEasing) }, label = "focus") { if (it == LineState.CURRENT) 1f else 0f }
    val alpha by transition.animateFloat({ tween(LINE_MS, easing = FastOutSlowInEasing) }, label = "alpha") {
        when (it) {
            LineState.CURRENT -> 1f
            LineState.PAST -> 0.35f
            LineState.COMING -> 0.5f
        }
    }
    val bar = colors.primary
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .graphicsLayer { this.alpha = alpha }
            .drawBehind {
                // Grows from its middle.
                val height = size.height * focus
                drawRoundRect(
                    bar, Offset(0f, (size.height - height) / 2), Size(BarWidth.toPx(), height), CornerRadius(BarWidth.toPx() / 2),
                    alpha = focus,
                )
            }
            .padding(vertical = EchoSpacing.xxs),
    ) {
        Column(
            Modifier.fillMaxWidth().graphicsLayer {
                val scale = REST_SCALE + (1f - REST_SCALE) * focus
                scaleX = scale
                scaleY = scale
                translationX = BarGap.toPx() * focus
                transformOrigin = TransformOrigin(0f, 0.5f)
            }.padding(end = BarGap),
            verticalArrangement = Arrangement.spacedBy(EchoSpacing.xs),
        ) {
            val ink = lerp(colors.onSurfaceVariant, colors.onSurface, focus)
            Text(line.time, style = type.labelSmall, color = colors.onSurfaceVariant)
            if (showTranslation || line.original == null) Text(line.text, style = type.headlineSmallEmphasized.scaled(textScale), color = ink)
            if (showOriginal && line.original != null) {
                Text(line.original, style = type.titleMedium.scaled(textScale), color = if (showTranslation) colors.onSurfaceVariant else ink)
            }
        }
    }
}

/** Glides [index] to a third of the way down; a far jump (a seek) first moves close without animation. */
private suspend fun LazyListState.glideTo(index: Int) {
    val target = layoutInfo.viewportSize.height * CURRENT_AT
    if (layoutInfo.visibleItemsInfo.none { it.index == index }) scrollToItem(index, -(target * 2).toInt())
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return scrollToItem(index, -target.toInt())
    animateScrollBy(item.offset - target, tween(GLIDE_MS, easing = FastOutSlowInEasing))
}

private const val LINE_MS = 350
private const val GLIDE_MS = 600

/** After your last scroll, the list follows the track again. */
private const val FOLLOW_AGAIN_MS = 3_000L
private const val CURRENT_AT = 0.33f

/** titleLarge : headlineSmall. */
private const val REST_SCALE = 22f / 24f
private val BarWidth = 4.dp
private val BarGap = 16.dp

private fun androidx.compose.ui.text.TextStyle.scaled(scale: Float) =
    if (scale == 1f) this else copy(fontSize = fontSize * scale, lineHeight = lineHeight * scale)

internal val PreviewLyrics = listOf(
    LyricLine("1:12", "Good evening… you came back.", "おかえりなさい…"),
    LyricLine("1:31", "Lie down. I’ll start on your right side.", "横になって。右からね。"),
    LyricLine("1:42", "Close your eyes for me.", "目を閉じて。"),
    LyricLine("1:50", "(soft brushing)"),
    LyricLine("2:05", "That’s it… just breathe.", "そう…ゆっくり息して。"),
)

@EchoPreviews
@Composable
private fun SyncedLyricsPreview() = EchoThemesPreview {
    SyncedLyrics(PreviewLyrics, current = 2, onLineClick = {}, modifier = Modifier.height(520.dp))
}
