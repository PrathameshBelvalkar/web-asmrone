package app.echo.android.shell

import androidx.lifecycle.Lifecycle
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import app.echo.designsystem.component.echo.LocalAudioPlaying
import app.echo.designsystem.component.echo.LocalSharedTransitionScope
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.animateFloatAsState
import app.echo.android.feature.shared.TrackExtra
import app.echo.android.feature.ai.AskCallbacks
import app.echo.android.feature.ai.AskNekohubSheet
import app.echo.android.feature.ai.AskNekohubViewModel
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import app.echo.android.feature.shared.TrackActionsSheet
import app.echo.android.feature.shared.LocalTrackActions
import app.echo.designsystem.component.echo.TourStep
import app.echo.designsystem.component.echo.TipTarget
import app.echo.designsystem.component.echo.TipAnchors
import app.echo.designsystem.component.echo.LocalTipAnchors
import app.echo.designsystem.component.echo.LocalSourceLongPress
import app.echo.designsystem.component.echo.FirstRunTour
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.echo.android.R
import app.echo.android.feature.asmr.player.PlayerMoreSheet
import app.echo.android.feature.asmr.player.PlayerNav
import app.echo.android.feature.asmr.player.PlayerPages
import app.echo.android.feature.asmr.player.PlayerSleepSheet
import app.echo.android.feature.asmr.player.PlayerViewModel
import app.echo.android.ui.echoViewModel
import app.echo.data.repository.PlaySource
import app.echo.android.navigation.Chrome
import app.echo.android.navigation.EchoNavHost
import app.echo.android.navigation.Route
import app.echo.android.feature.settings.avatarChoice
import app.echo.designsystem.component.echo.LocalProfileAvatar
import androidx.compose.runtime.CompositionLocalProvider
import app.echo.android.navigation.ScreenSpecs
import app.echo.android.navigation.SectionNav
import app.echo.android.navigation.ShellActions
import app.echo.android.navigation.Tab
import app.echo.data.model.Section
import app.echo.data.model.Track
import app.echo.designsystem.component.echo.CompactMiniPlayer
import app.echo.designsystem.component.echo.PlayerPage
import app.echo.designsystem.component.echo.PlayerSheet
import app.echo.designsystem.component.echo.PlayerSheetValue
import app.echo.designsystem.component.echo.rememberPlayerSheetState
import app.echo.designsystem.component.m3e.EchoNavigationBar
import app.echo.designsystem.component.m3e.EchoSmallAppBar
import app.echo.designsystem.component.m3e.sectionDestinations
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.tokens.EchoSizes
import app.echo.designsystem.tokens.EchoSpacing

/**
 * The app shell (design.md §10.1): the NavHost, the floating navigation bar, the player sheet (mini ↔ full) and the
 * snackbar host, plus the shell's own sheets (0.1 Source switcher, P.1 Profile). What is shown around a screen comes
 * from its [ScreenSpecs] chrome.
 */
@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
@Composable
fun EchoAppScaffold(vm: ShellViewModel, start: Route, nav: NavHostController = rememberNavController()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val shell = state ?: return
    val entry by nav.currentBackStackEntryAsState()
    val spec = ScreenSpecs.of(entry?.destination)
    val chrome = spec?.chrome ?: Chrome.PLAIN
    val section = shell.source.section

    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    // For callbacks remembered once (Ask Nekohub's): the shell as it is when they run.
    val currentShell by androidx.compose.runtime.rememberUpdatedState(shell)
    LaunchedEffect(spec, section) { spec?.let { SectionNav.tabOf(section, it.sample) }?.let { tab = it } }

    // Never an empty page: with every screen gone, the section's Home.
    LaunchedEffect(nav) {
        nav.currentBackStackEntryFlow.first()
        snapshotFlow { entry == null }.collect { empty -> if (empty) nav.navigate(SectionNav.root(vm.state.value?.source?.section ?: Section.ASMR, Tab.HOME)) }
    }

    var showSwitcher by rememberSaveable { mutableStateOf(false) }
    var showAsk by rememberSaveable { mutableStateOf(false) }
    var showProfile by rememberSaveable { mutableStateOf(false) }
    var playerPage by rememberSaveable { mutableStateOf(PlayerPage.NowPlaying) }
    var showPlayerMore by rememberSaveable { mutableStateOf(false) }
    var showPlayerSleep by rememberSaveable { mutableStateOf(false) }
    val tipAnchors = remember { TipAnchors() }
    var tourStep by rememberSaveable { mutableIntStateOf(0) }
    val sheet = rememberPlayerSheetState()
    val playerVm = echoViewModel { PlayerViewModel(it.player, it.playlists, it.settings.settings.map { s -> s.playback.skipSeconds }.distinctUntilChanged()) { t -> it.asmr.lyrics(t) } }
    val playerState by playerVm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val noArtist = stringResource(R.string.player_no_artist)
    val openArtist = remember(nav) {
        { track: Track ->
            scope.launch {
                val id = vm.artistId(track)
                if (sheet.currentValue == PlayerSheetValue.Expanded) sheet.collapse()
                if (id != null) nav.navigate(Route.Artist(id)) else snackbar.showSnackbar(noArtist)
            }
            Unit
        }
    }
    val playerNav = remember(nav) {
        PlayerNav(
            collapse = sheet::collapse,
            openPage = { playerPage = it },
            openMore = { showPlayerMore = true },
            openSleep = { showPlayerSleep = true },
            goToWork = { sheet.collapse(); nav.navigate(Route.Work(it)) },
            goToArtist = { track -> openArtist(track) },
        )
    }

    ImmersiveSystemBars(hidden = spec?.hidesSystemBars == true)

    val actions = remember(nav, vm) {
        object : ShellActions {
            override val profileInitial get() = vm.state.value?.profile?.name ?: shell.profile.name
            override fun open(route: Route) = nav.navigate(route)
            // A second tap while the screen is still leaving would take Home off too, and leave nothing.
            override fun back() {
                if (nav.currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) nav.popBackStack()
            }
            override fun replace(route: Route) { nav.popBackStack(); nav.navigate(route) }
            override fun returnTo(route: Route) { if (!nav.popBackStack(route, inclusive = false)) nav.navigate(route) }
            override fun openSourceSwitcher() { showSwitcher = true }
            override fun openProfile() { showProfile = true }
            override fun playSample() = vm.playSample()
            override fun play(tracks: List<Track>, index: Int, playingFrom: String, source: PlaySource) {
                if (tracks.isEmpty()) return
                vm.player.play(tracks, index, playingFrom, source)
                playerPage = PlayerPage.NowPlaying
                sheet.expand()
            }
            override fun finishOnboarding() {
                vm.finishOnboarding()
                val section = vm.state.value?.source?.section ?: Section.ASMR
                nav.navigate(SectionNav.root(section, Tab.HOME)) { popUpTo(nav.graph.id) { inclusive = true } }
            }
            override fun sectionIcon(section: Section) = section.icon()
            override fun leaveSplash(route: Route) {
                nav.navigate(route) { popUpTo(Route.Splash) { inclusive = true } }
            }
            override fun clearAllData() { vm.clearAllData(onDone = ::restart) }
            override fun resetProfile() { vm.resetProfile(onDone = ::restart) }
            override fun startUpdate() = vm.startUpdate()
            override fun checkForUpdates() { vm.checkForUpdates() }

            /** Back to O.1 with nothing behind it. */
            private fun restart() {
                showProfile = false
                nav.navigate(Route.Splash) { popUpTo(nav.graph.id) { inclusive = true } }
            }
        }
    }

    val density = LocalDensity.current
    var navBarHeightPx by remember { mutableIntStateOf(0) }
    val navBarHeight = with(density) { navBarHeightPx.toDp() }
    val showNavBar = chrome == Chrome.SECTION
    val hasQueue = shell.player.current != null
    val showPlayer = hasQueue && (showNavBar || sheet.currentValue == PlayerSheetValue.Expanded)
    // The mini player and the navigation bar share one row.
    val bottomPadding = if (showNavBar) navBarHeight else 0.dp
    val hasMiniPlayer = hasQueue && sheet.currentValue != PlayerSheetValue.Hidden
    val miniPlayerAlpha by animateFloatAsState(if (hasMiniPlayer) 1f else 0f, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "miniPlayer")
    val playerDown by remember { derivedStateOf { sheet.expandFraction == 0f } }

    // A Surface, not just a background: it also sets the content colour (onSurface), so plain Text reads in dark.
    // Any track row's ⋮ opens the track sheet here (feature/shared/TrackActions.kt).
    var trackActions by remember { mutableStateOf<Pair<Track, List<TrackExtra>>?>(null) }
    CompositionLocalProvider(
        LocalTrackActions provides { track, extras -> trackActions = track to extras },
        LocalAudioPlaying provides (shell.player.isPlaying && !shell.player.isLoading),
    ) {
    androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalProfileAvatar provides shell.profile.avatarChoice(),
            LocalTipAnchors provides tipAnchors,
            LocalSourceLongPress provides { nav.navigate(Route.Settings) },
        ) {
            // Covers move between a card and its page (Phase 12 shared elements).
            SharedTransitionLayout {
                CompositionLocalProvider(LocalSharedTransitionScope provides this) {
                    EchoNavHost(
                        nav = nav,
                        start = start,
                        shell = actions,
                        source = shell.source,
                        contentPadding = PaddingValues(bottom = bottomPadding),
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        if (showNavBar) {
            EchoNavigationBar(
                destinations = sectionDestinations(
                    stringResource(R.string.nav_home), stringResource(R.string.nav_search), stringResource(R.string.nav_library),
                ),
                selected = tab.ordinal,
                onSelect = { i ->
                    val target = Tab.entries[i]
                    // The tab you are in: back to its first screen.
                    if (target != tab || !nav.popBackStack(SectionNav.root(section, target), inclusive = false)) nav.navigateToTab(section, target)
                    tab = target
                },
                // The collapsed sheet would take the bar's taps; opening, it covers the bar.
                modifier = Modifier.align(Alignment.BottomCenter).zIndex(if (playerDown) 1f else 0f)
                    .onSizeChanged { navBarHeightPx = it.height }.testTag("navbar"),
                compact = hasMiniPlayer,
            )
        }

        // The ✦ Ask Nekohub button: 12 dp above the navigation row, at the end (Figma 1.1 and the other tab screens).
        if (showNavBar && spec?.hasAskFab == true && sheet.currentValue != PlayerSheetValue.Expanded) {
            SmallFloatingActionButton(
                onClick = { showAsk = true },
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(end = EchoSpacing.screenMargin, bottom = navBarHeight + EchoSpacing.m)
                    .zIndex(if (playerDown) 1f else 0f)
                    .testTag("ask-fab"),
            ) {
                Icon(painterResource(EchoIcons.AutoAwesome), contentDescription = stringResource(R.string.ask_fab))
            }
        }

        if (showPlayer) {
            PlayerSheet(
                state = sheet,
                collapsedBottom = if (showNavBar) (navBarHeight - EchoSizes.navigationBarHeight - EchoSpacing.s).coerceAtLeast(0.dp) else 0.dp,
                miniPlayer = {
                    val p = shell.player
                    CompactMiniPlayer(
                        title = p.current?.title.orEmpty(),
                        artist = p.current?.artist.orEmpty(),
                        cover = p.current?.coverUrl,
                        isPlaying = p.isPlaying,
                        progress = { p.progress },
                        onPlayPause = vm.player::playPause,
                        onClick = sheet::expand,
                        modifier = Modifier
                            .padding(
                                start = EchoSpacing.bottomRowMargin,
                                end = EchoSpacing.bottomRowMargin + EchoSizes.navigationBarCompactWidth + EchoSpacing.miniPlayerBesideNavBar,
                            )
                            .graphicsLayer { alpha = miniPlayerAlpha }
                            .testTag("miniplayer"),
                        loading = p.isLoading,
                        error = stringResource(R.string.player_failed).takeIf { p.failed },
                    )
                },
                fullPlayer = { PlayerPages(playerState, playerPage, playerVm, playerNav) },
            )
        }

        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = bottomPadding + EchoSpacing.s))

        // O.9 First-run tip: once, after onboarding, over a section Home (the only screens with the search app bar).
        val tourSteps = listOf(
            TourStep(TipTarget.SOURCE, stringResource(R.string.tip_source_title), stringResource(R.string.tip_source_body)),
            TourStep(TipTarget.SEARCH, stringResource(R.string.tip_search_title), stringResource(R.string.tip_search_body)),
            TourStep(TipTarget.PROFILE, stringResource(R.string.tip_profile_title), stringResource(R.string.tip_profile_body)),
        )
        val step = tourSteps.getOrNull(tourStep)
        val anchor = step?.let { tipAnchors[it.target] }
        val tourOpen = shell.profile.onboardingDone && !shell.profile.firstRunTipShown && showNavBar &&
            !showSwitcher && !showProfile && sheet.currentValue != PlayerSheetValue.Expanded
        if (tourOpen && step != null && anchor != null) {
            BackHandler { vm.finishTour() }
            FirstRunTour(
                step = step,
                anchor = anchor,
                index = tourStep,
                count = tourSteps.size,
                progressLabel = stringResource(R.string.tip_progress, tourStep + 1, tourSteps.size),
                skipLabel = stringResource(R.string.tip_skip),
                nextLabel = stringResource(if (tourStep == tourSteps.lastIndex) R.string.tip_done else R.string.tip_next),
                onSkip = vm::finishTour,
                onNext = { if (tourStep == tourSteps.lastIndex) vm.finishTour() else tourStep += 1 },
                onTarget = {
                    vm.finishTour()
                    when (step.target) {
                        TipTarget.SOURCE -> showSwitcher = true
                        TipTarget.SEARCH -> nav.navigateToTab(section, Tab.SEARCH).also { tab = Tab.SEARCH }
                        TipTarget.PROFILE -> showProfile = true
                    }
                },
            )
        }
    } }
    }
    trackActions?.let { (track, extras) ->
        TrackActionsSheet(
            track = track,
            extras = extras,
            onWork = { if (sheet.currentValue == PlayerSheetValue.Expanded) sheet.collapse(); nav.navigate(Route.Work(it)) },
            onArtist = openArtist,
            onDismiss = { trackActions = null },
        )
    }

    // Back: a player page → now playing → collapse the sheet; otherwise the NavHost handles it.
    BackHandler(enabled = sheet.currentValue == PlayerSheetValue.Expanded) {
        if (playerPage != PlayerPage.NowPlaying) playerPage = PlayerPage.NowPlaying else sheet.collapse()
    }

    if (showAsk) {
        val askVm = echoViewModel { AskNekohubViewModel(it) }
        val askState by askVm.state.collectAsStateWithLifecycle()
        val askSnackbar = remember { SnackbarHostState() }
        val created = stringResource(R.string.ask_created_snackbar)
        val undo = stringResource(R.string.ask_undo)
        val closeAnd = { route: Route? ->
            showAsk = false
            askVm.onSheetClosed()
            if (route != null) nav.navigate(route)
        }
        val callbacks = remember(askVm, nav) {
            AskCallbacks(
                onAsk = askVm::ask,
                onStop = askVm::stop,
                onRetry = askVm::retry,
                onFilter = askVm::filter,
                onExpand = askVm::expand,
                onNewChat = askVm::newChat,
                onShowChats = askVm::showChats,
                onOpenChat = askVm::openChat,
                onDeleteChat = askVm::deleteChat,
                onDeleteAllChats = askVm::deleteAllChats,
                onSaveAsPlaylist = askVm::draftPlaylist,
                onRenameDraft = askVm::renameDraft,
                onRemoveFromDraft = askVm::removeFromDraft,
                onCancelDraft = askVm::cancelDraft,
                onCreatePlaylist = { turnId ->
                    askVm.createPlaylist(turnId) {
                        scope.launch {
                            val result = askSnackbar.showSnackbar(created, actionLabel = undo, withDismissAction = false, duration = androidx.compose.material3.SnackbarDuration.Long)
                            if (result == SnackbarResult.ActionPerformed) askVm.undoPlaylist(turnId)
                        }
                    }
                },
                onPlay = { tracks ->
                    val playable = tracks.mapNotNull { it.track }
                    if (playable.isNotEmpty()) { closeAnd(null); actions.play(playable, 0, created) }
                },
                onOpenPlaylist = { id -> closeAnd(id?.let { Route.Playlist(it) } ?: Route.Playlists) },
                onOpenWork = { closeAnd(Route.Work(it)) },
                onOpenGallery = { closeAnd(Route.Gallery(it)) },
                onSeeAllManga = { words ->
                    val shell = currentShell
                    closeAnd(null)
                    // The Manga screens follow the chosen source: switch to Manga first, as the source switcher does.
                    val manga = shell.visibleSources.firstOrNull { it.section == Section.MANGA }
                    if (manga != null && shell.source.section != Section.MANGA) {
                        vm.selectSource(manga)
                        tab = Tab.HOME
                        Tab.entries.forEach { nav.clearBackStack(SectionNav.root(shell.source.section, it)) }
                        nav.navigate(SectionNav.root(Section.MANGA, Tab.HOME)) { popUpTo(nav.graph.id) { inclusive = true } }
                    }
                    if (words.isBlank()) {
                        if (manga == null || shell.source.section == Section.MANGA) nav.navigate(Route.MangaBrowse)
                    } else {
                        vm.handOffSearch(Section.MANGA, words)
                        tab = Tab.SEARCH
                        nav.navigate(Route.MangaSearch)
                    }
                },
                onOpenHentai = { closeAnd(Route.HentaiTitle(it)) },
                onOpenMovie = { closeAnd(Route.Movie(it)) },
                onAddKey = { closeAnd(Route.AskNekohub) },
                onSettings = { closeAnd(Route.AskNekohub) },
            )
        }
        AskNekohubSheet(askState, callbacks, askSnackbar, onDismiss = { closeAnd(null) })
    }
    if (showSwitcher) {
        SourceSwitcherSheet(
            sources = shell.visibleSources,
            selected = shell.source,
            onSelect = { source ->
                showSwitcher = false
                if (source != shell.source) {
                    vm.selectSource(source)
                    tab = Tab.HOME
                    // What the tabs kept is the old source's.
                    Tab.entries.forEach { nav.clearBackStack(SectionNav.root(shell.source.section, it)) }
                    // Switching section clears the back stack to that section's Home (§10.2).
                    nav.navigate(SectionNav.root(source.section, Tab.HOME)) { popUpTo(nav.graph.id) { inclusive = true } }
                }
            },
            onSettings = { showSwitcher = false; nav.navigate(Route.Settings) },
            onDismiss = { showSwitcher = false },
        )
    }
    if (showProfile) {
        val stats by vm.stats.collectAsStateWithLifecycle()
        ProfileSheet(shell.profile, stats, onOpen = { showProfile = false; nav.navigate(it) }, onDismiss = { showProfile = false })
    }
    val updateStep by vm.update.collectAsStateWithLifecycle()
    val updateFeed by vm.updates.feed.collectAsStateWithLifecycle()
    // Back from Android's "Install unknown apps" page: install if it was allowed.
    LifecycleResumeEffect(vm) {
        vm.onResume()
        onPauseOrDispose { }
    }
    val release = if (updateStep == UpdateStep.WHATS_NEW) updateFeed.installed else updateFeed.available
    if (updateStep != null && release != null) {
        val download by vm.download.collectAsStateWithLifecycle()
        UpdateSheet(
            release = release,
            step = updateStep!!,
            download = download,
            onLater = vm::skipUpdate,
            onHide = vm::hideUpdate,
            onUpdate = vm::startUpdate,
            onCancel = vm::cancelUpdate,
            onInstall = vm::installUpdate,
            onClose = vm::closeWhatsNew,
        )
    }
    if (showPlayerSleep) PlayerSleepSheet(playerState, playerVm, onDismiss = { showPlayerSleep = false })
    if (showPlayerMore) {
        PlayerMoreSheet(playerState, playerVm, playerNav, onDismiss = { showPlayerMore = false })
    }
}

/** Tabs keep their own back stacks (saveState / restoreState), anchored on the section's Home (§10.2). */
fun NavHostController.navigateToTab(section: Section, tab: Tab) {
    val home = SectionNav.root(section, Tab.HOME)
    // Home is under every tab: going there only takes the others off. (Navigating to it would bring back what was
    // last saved above it, so Home opened the Library again.)
    if (tab == Tab.HOME && popBackStack(home, inclusive = false, saveState = true)) return
    navigate(SectionNav.root(section, tab)) {
        launchSingleTop = true
        popUpTo(home) { saveState = true }
        restoreState = true
    }
}

/** Reader and theaters hide the system bars (§10.1); they come back on any other screen. */
@Composable
private fun ImmersiveSystemBars(hidden: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    DisposableEffect(hidden) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (hidden) {
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { }
    }
}
