package app.echo.android.feature.asmr.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.echo.data.model.Section
import app.echo.data.remote.AsmrRouting
import app.echo.data.repository.AsmrRepository
import app.echo.data.repository.LibraryRepository
import app.echo.data.repository.Load
import app.echo.data.repository.PlayerController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** 1.1 Home: the For you feed, Continue listening (Room), Trending tracks and the site's lists. */
@OptIn(ExperimentalCoroutinesApi::class)
class AsmrHomeViewModel(
    asmr: AsmrRepository,
    library: LibraryRepository,
    player: PlayerController,
    /** Continue listening shows this source's works only (the Library has everything). */
    sourceId: String,
) : ViewModel() {
    private val reload = MutableStateFlow(0)

    val state: StateFlow<AsmrHomeUiState> = combine(
        reload.flatMapLatest { asmr.home() },
        library.continueIn(Section.ASMR).map { list -> list.filter { AsmrRouting.ownerOf(it.id).id == sourceId } },
        player.state.map { it.current?.id }.distinctUntilChanged(),
    ) { home, continueListening, playing ->
        when (home) {
            Load.Loading -> AsmrHomeUiState.Loading
            is Load.Error -> AsmrHomeUiState.Error(home.kind)
            Load.Empty -> AsmrHomeUiState.Content(emptyList(), continueListening, emptyList(), playing)
            is Load.Content -> home.value.let {
                AsmrHomeUiState.Content(it.featured, continueListening, it.trending, playing, it.shelves, it.tabs, it.loading)
            }
        }
        // Lazily: coming back to Home keeps the rows and the scroll position (Random would be another draw).
    }.stateIn(viewModelScope, SharingStarted.Lazily, AsmrHomeUiState.Loading)

    fun retry() { reload.value++ }
}
