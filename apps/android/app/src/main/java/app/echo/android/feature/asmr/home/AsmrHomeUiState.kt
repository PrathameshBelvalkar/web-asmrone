package app.echo.android.feature.asmr.home

import app.echo.data.model.AsmrFeedKind
import app.echo.data.model.AsmrShelf
import app.echo.data.model.ContinueItem
import app.echo.data.model.Track
import app.echo.data.model.Work
import app.echo.data.repository.ErrorKind

/** Until a site says otherwise (Figma 1.1). */
val DefaultTabs = listOf(AsmrFeedKind.POPULAR, AsmrFeedKind.NEW, AsmrFeedKind.RECOMMENDED)

/** 1.1 Home. */
sealed interface AsmrHomeUiState {
    data object Loading : AsmrHomeUiState
    data class Error(val kind: ErrorKind) : AsmrHomeUiState
    data class Content(
        val featured: List<Work>,
        val continueListening: List<ContinueItem>,
        val trending: List<Track>,
        /** The track the player is on, shown selected in Trending. */
        val playingTrackId: String?,
        /** Trending, Popular, Random … and the S.2 home tags. */
        val shelves: List<AsmrShelf> = emptyList(),
        /** The lists behind the tabs after For you. */
        val tabs: List<AsmrFeedKind> = DefaultTabs,
        /** More rows are on their way. */
        val loadingMore: Boolean = false,
    ) : AsmrHomeUiState {
        /** Nothing to show and nothing on its way. */
        val isBlank: Boolean get() = featured.isEmpty() && continueListening.isEmpty() && trending.isEmpty() && shelves.isEmpty() && !loadingMore
    }
}

sealed interface AsmrHomeEvent {
    data class OpenFeed(val kind: AsmrFeedKind) : AsmrHomeEvent
    data class OpenTag(val tag: String) : AsmrHomeEvent
    data class OpenWork(val id: String) : AsmrHomeEvent
    data object OpenHistory : AsmrHomeEvent
    data class PlayTrending(val index: Int) : AsmrHomeEvent
    data object Retry : AsmrHomeEvent
}
