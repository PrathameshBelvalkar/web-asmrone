package app.echo.android.feature.asmr.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.echo.android.R
import app.echo.android.navigation.Route
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.echoViewModel
import app.echo.data.model.Source
import app.echo.data.repository.PlaySource

/** 1.1 Home: the only file that knows navigation (design.md §5.5). */
@Composable
fun AsmrHomeRoute(shell: ShellActions, source: Source, contentPadding: PaddingValues) {
    val vm = echoViewModel(key = "home:${source.id}") { AsmrHomeViewModel(it.asmr, it.library, it.player, source.id) }
    val state by vm.state.collectAsStateWithLifecycle()
    val trendingTitle = stringResource(R.string.asmr_home_trending)
    AsmrHomeScreen(
        state = state,
        source = source.name,
        sectionIcon = shell.sectionIcon(source.section),
        profileInitial = shell.profileInitial,
        contentPadding = contentPadding,
        onSearch = { shell.open(Route.AsmrSearch) },
        onSwitchSource = shell::openSourceSwitcher,
        onProfile = shell::openProfile,
        onEvent = { event ->
            when (event) {
                is AsmrHomeEvent.OpenFeed -> shell.open(Route.AsmrFeed(event.kind.ordinal + 1))
                is AsmrHomeEvent.OpenTag -> shell.open(Route.AsmrResults("\$tag:${event.tag}\$"))
                is AsmrHomeEvent.OpenWork -> shell.open(Route.Work(event.id))
                AsmrHomeEvent.OpenHistory -> shell.open(Route.History)
                is AsmrHomeEvent.PlayTrending -> (state as? AsmrHomeUiState.Content)?.let {
                    shell.play(it.trending, event.index, trendingTitle, PlaySource.TRENDING)
                }
                AsmrHomeEvent.Retry -> vm.retry()
            }
        },
    )
}
