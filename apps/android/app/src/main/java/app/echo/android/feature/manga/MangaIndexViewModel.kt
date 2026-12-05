package app.echo.android.feature.manga

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.echo.android.ui.PagedItems
import app.echo.android.ui.PagedLoader
import app.echo.data.model.Paged
import app.echo.data.model.Tag
import app.echo.data.model.TagKind
import app.echo.data.model.TagSort
import app.echo.data.repository.MangaRepository
import app.echo.data.repository.map
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MangaIndexUiState(
    val query: String = "",
    val sort: TagSort = TagSort.POPULAR,
    /** A–Z: the letter shown (the site keeps a list per letter); `#` for numbers and signs. */
    val letter: Char = 'a',
    val names: PagedItems<Tag> = PagedItems(),
)

/** 2.3 Tags and 2.11 Artists: the site's index of one [kind], by letter or by popularity, or the names matching a query. */
@OptIn(FlowPreview::class)
class MangaIndexViewModel(private val kind: TagKind, private val manga: MangaRepository, sort: TagSort) : ViewModel() {
    private val query = MutableStateFlow("")
    private val sort = MutableStateFlow(sort)
    private val letter = MutableStateFlow('a')
    private var asked = ""
    private val loader = PagedLoader(viewModelScope, Tag::id) { page ->
        when {
            asked.isNotEmpty() -> manga.searchTags(kind, asked).map { load -> load.map { Paged(it, 1, hasMore = false) } }
            this.sort.value == TagSort.AZ -> manga.tagIndex(kind, letter.value, TagSort.AZ, page)
            else -> manga.tagIndex(kind, null, TagSort.POPULAR, page)
        }
    }

    val state: StateFlow<MangaIndexUiState> = combine(query, this.sort, letter, loader.state, ::MangaIndexUiState)
        .stateIn(viewModelScope, SharingStarted.Lazily, MangaIndexUiState(sort = sort))

    init {
        viewModelScope.launch {
            query.debounce(TYPING_MS).map { it.trim() }.distinctUntilChanged().collect {
                asked = it
                loader.restart()
            }
        }
    }

    fun setQuery(text: String) { query.value = text }
    fun setSort(sort: TagSort) = change { this.sort.value = sort }
    fun setLetter(letter: Char) {
        if (letter != this.letter.value) change { this.letter.value = letter }
    }
    fun retry() = loader.restart()
    fun more() = loader.more()
    fun retryMore() = loader.retryMore()

    private fun change(set: () -> Unit) {
        loader.clear()
        set()
        loader.restart()
    }

    private companion object {
        const val TYPING_MS = 400L
    }
}
