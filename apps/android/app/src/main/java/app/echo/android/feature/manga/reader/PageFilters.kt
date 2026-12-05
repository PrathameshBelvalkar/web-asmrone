package app.echo.android.feature.manga.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.echo.android.R
import app.echo.data.model.ReaderFilters
import app.echo.designsystem.component.m3e.ButtonStyle
import app.echo.designsystem.component.m3e.ComponentSize
import app.echo.designsystem.component.m3e.EchoButton
import app.echo.designsystem.component.m3e.EchoSlider
import app.echo.designsystem.component.m3e.SegmentedList
import app.echo.designsystem.component.m3e.SwitchListItem
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.tokens.EchoSpacing
import kotlin.math.roundToInt

/** The filters as one colour matrix; null when they leave the page as it is. */
internal fun ReaderFilters.colorMatrix(): ColorMatrix? {
    if (this == ReaderFilters()) return null
    val m = ColorMatrix()
    // Each step works on what the last one drew.
    fun then(step: ColorMatrix) {
        val before = ColorMatrix(m.values.copyOf())
        m.set(step)
        m *= before
    }
    if (grayscale) then(ColorMatrix().apply { setToSaturation(0f) })
    if (invert) then(ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)))
    if (warm) then(ColorMatrix().apply { setToScale(1f, 0.9f, 0.72f, 1f) })
    if (contrast != 0) {
        val c = 1f + contrast / 100f
        val shift = 127.5f * (1 - c)
        then(ColorMatrix(floatArrayOf(c, 0f, 0f, 0f, shift, 0f, c, 0f, 0f, shift, 0f, 0f, c, 0f, shift, 0f, 0f, 0f, 1f, 0f)))
    }
    if (brightness != 0) {
        val b = 1f + brightness / 100f
        then(ColorMatrix().apply { setToScale(b, b, b, 1f) })
    }
    return m
}

internal fun ReaderFilters.colorFilter(): ColorFilter? = colorMatrix()?.let { ColorFilter.colorMatrix(it) }

/** 2.8 Filter tab: sliders for brightness and contrast, switches for the rest, and Reset. */
internal fun LazyListScope.filterTab(filters: ReaderFilters, onEdit: (ReaderFilters.() -> ReaderFilters) -> Unit) {
    item { FilterSlider(stringResource(R.string.reader_filter_brightness), filters.brightness) { v -> onEdit { copy(brightness = v) } } }
    item { FilterSlider(stringResource(R.string.reader_filter_contrast), filters.contrast) { v -> onEdit { copy(contrast = v) } } }
    item {
        SegmentedList {
            item { SwitchListItem(stringResource(R.string.reader_filter_grayscale), filters.grayscale, { on -> onEdit { copy(grayscale = on) } }) }
            item { SwitchListItem(stringResource(R.string.reader_filter_invert), filters.invert, { on -> onEdit { copy(invert = on) } }) }
            item { SwitchListItem(stringResource(R.string.reader_filter_warm), filters.warm, { on -> onEdit { copy(warm = on) } }) }
        }
    }
    item {
        EchoButton(
            stringResource(R.string.reader_filter_reset), { onEdit { ReaderFilters() } },
            modifier = Modifier.padding(horizontal = EchoSpacing.screenMargin),
            style = ButtonStyle.Tonal, size = ComponentSize.S, icon = EchoIcons.Refresh, enabled = filters != ReaderFilters(),
        )
    }
}

@Composable
private fun FilterSlider(label: String, value: Int, onValue: (Int) -> Unit) {
    // Saved, and the page redrawn, when the handle is let go.
    var at by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Column(Modifier.padding(horizontal = EchoSpacing.screenMargin)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.s)) {
            Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text(
                at.roundToInt().let { if (it > 0) "+$it" else "$it" },
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        EchoSlider(
            value = at,
            onValueChange = { at = it },
            onValueChangeFinished = { if (at.roundToInt() != value) onValue(at.roundToInt()) },
            valueRange = -FILTER_RANGE..FILTER_RANGE,
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}

private const val FILTER_RANGE = 75f
