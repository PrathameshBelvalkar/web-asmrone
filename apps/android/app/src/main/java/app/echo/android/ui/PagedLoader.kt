package app.echo.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.echo.android.R
import app.echo.data.model.Paged
import app.echo.data.repository.Load
import app.echo.designsystem.component.m3e.ButtonStyle
import app.echo.designsystem.component.m3e.EchoButton
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.tokens.EchoSpacing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A list loaded a page at a time. */
data class PagedItems<T>(
    val items: Load<List<T>> = Load.Loading,
    val hasMore: Boolean = false,
    /** How many there are in all, when the source says. */
    val total: Int? = null,
    /** The next page couldn't be loaded; the end of the list offers Try again. */
    val moreFailed: Boolean = false,
) {
    val list: List<T> get() = (items as? Load.Content)?.value.orEmpty()
}

/**
 * Loads pages 1, 2, 3 … of [fetch] into one list, each item (by [key]) once. Pages the content rules emptied are
 * followed by the next, a few at most.
 */
class PagedLoader<T>(private val scope: CoroutineScope, private val key: (T) -> Any, private val fetch: (page: Int) -> Flow<Load<Paged<T>>>) {
    private val _state = MutableStateFlow(PagedItems<T>())
    val state: StateFlow<PagedItems<T>> = _state
    private var page = 0
    private var job: Job? = null

    /** Empties the list (before what [fetch] loads changes). */
    fun clear() {
        job?.cancel()
        page = 0
        _state.value = PagedItems()
    }

    /** From the first page. */
    fun restart() {
        clear()
        load()
    }

    /** The end of the list came into view. */
    fun more() {
        val s = _state.value
        if (s.hasMore && !s.moreFailed && job?.isActive != true) load()
    }

    fun retryMore() {
        _state.update { it.copy(moreFailed = false) }
        more()
    }

    private fun load() {
        job = scope.launch {
            var tries = 0
            do {
                val before = _state.value.list.size
                val result = fetch(page + 1).first { it !is Load.Loading }
                _state.update { it.with(result) }
                tries++
            } while (_state.value.hasMore && !_state.value.moreFailed && _state.value.list.size == before && tries < MAX_EMPTY)
        }
    }

    private fun PagedItems<T>.with(result: Load<Paged<T>>): PagedItems<T> = when (result) {
        is Load.Content -> {
            page++
            val all = (list + result.value.items).distinctBy(key)
            PagedItems(if (all.isEmpty() && !result.value.hasMore) Load.Empty else Load.Content(all), result.value.hasMore, result.value.total ?: total)
        }
        is Load.Error -> if (list.isEmpty()) PagedItems(Load.Error(result.kind)) else copy(moreFailed = true)
        else -> if (list.isEmpty()) PagedItems(Load.Empty) else copy(hasMore = false)
    }

    private companion object {
        const val MAX_EMPTY = 4
    }
}

/** Asks for the next page while the last items come near. [size] restarts the watch for each page. */
@Composable
fun LoadMoreAtEnd(state: LazyGridState, size: Int, hasMore: Boolean, onMore: () -> Unit) {
    LaunchedEffect(state, size, hasMore) {
        snapshotFlow { state.layoutInfo.let { (it.visibleItemsInfo.lastOrNull()?.index ?: 0) >= it.totalItemsCount - AHEAD } }
            .collect { near -> if (near && hasMore) onMore() }
    }
}

@Composable
fun LoadMoreAtEnd(state: LazyListState, size: Int, hasMore: Boolean, onMore: () -> Unit) {
    LaunchedEffect(state, size, hasMore) {
        snapshotFlow { state.layoutInfo.let { (it.visibleItemsInfo.lastOrNull()?.index ?: 0) >= it.totalItemsCount - AHEAD } }
            .collect { near -> if (near && hasMore) onMore() }
    }
}

private const val AHEAD = 8

/** The end of a list that goes on: loading, or Try again. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MoreIndicator(failed: Boolean, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(EchoSpacing.l), contentAlignment = Alignment.Center) {
        if (failed) EchoButton(stringResource(R.string.state_try_again), onRetry, style = ButtonStyle.Tonal, icon = EchoIcons.Refresh)
        else ContainedLoadingIndicator()
    }
}
