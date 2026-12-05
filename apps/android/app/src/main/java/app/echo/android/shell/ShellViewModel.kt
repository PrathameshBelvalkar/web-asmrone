package app.echo.android.shell

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.echo.android.AppContainer
import app.echo.android.BuildConfig
import app.echo.android.update.UpdateException
import app.echo.android.update.UpdateFailure
import app.echo.core.update.AppVersion
import java.io.File
import app.echo.android.navigation.Route
import app.echo.android.navigation.SectionNav
import app.echo.data.fake.FakeCatalog
import app.echo.data.model.Profile
import app.echo.data.model.Source
import app.echo.data.repository.PlayerState
import app.echo.data.model.Section
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Everything the shell draws around the screens. */
data class ShellState(
    val source: Source,
    val profile: Profile,
    val visibleSources: List<Source>,
    val player: PlayerState,
)

/** P.1 chips: playlists, liked tracks and time listened. */
data class ProfileStats(val playlists: Int = 0, val liked: Int = 0, val listenedMs: Long = 0)

/**
 * The update sheet over the shell: S.14 offers the update, S.15 downloads it; WHATS_NEW is S.14's layout once more,
 * after an update, with the installed version's notes (S.13 "Show what's new after updating").
 */
enum class UpdateStep { OFFER, DOWNLOADING, WHATS_NEW }

/** S.15: how far the download is, why it stopped, or the APK ready to install. */
data class UpdateDownload(
    val done: Long = 0,
    val total: Long = 0,
    val secondsLeft: Int? = null,
    val failure: UpdateFailure? = null,
    val apk: File? = null,
) {
    val progress: Float get() = if (apk != null) 1f else if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
}

/** Active section / source, the profile, and the player, for the app scaffold (design.md §5.4 `ShellViewModel`). */
class ShellViewModel(private val container: AppContainer) : ViewModel() {

    val state: StateFlow<ShellState?> = combine(
        container.settings.settings,
        container.profile.profile,
        container.player.state,
    ) { settings, profile, player ->
        ShellState(
            source = SectionNav.activeSource(settings.lastSourceId, profile),
            profile = profile,
            visibleSources = profile.visibleSources(),
            player = player,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The first screen, decided once from stored data (onboarding or the last section's Home). */
    suspend fun startRoute(): Route {
        val settings = container.settings.settings.first()
        val profile = container.profile.profile.first()
        return SectionNav.start(profile, settings.lastSourceId)
    }

    /** Picking an ASMR source also makes it S.3's music source: they are the same choice. */
    fun selectSource(source: Source) = viewModelScope.launch {
        container.settings.setLastSource(source.id)
        if (source.section == Section.ASMR) container.settings.updateAsmr { copy(musicSource = source.id) }
    }

    /** Ask Nekohub's "See all": [query] is searched when [section]'s Search opens. */
    fun handOffSearch(section: Section, query: String) { container.pendingSearch[section] = query }

    fun finishOnboarding() = viewModelScope.launch { container.profile.update { copy(onboardingDone = true) } }

    /** O.9 is shown once: finished, skipped or dismissed. */
    fun finishTour() = viewModelScope.launch { container.profile.update { copy(firstRunTipShown = true) } }

    /** Placeholders' "Play": queue the sample work so the mini player and full player can be checked. */
    fun playSample() {
        val work = FakeCatalog.works.first()
        container.player.play(work.tracks, startIndex = 1, playingFrom = work.title)
    }

    val player get() = container.player
    val updates get() = container.updates

    suspend fun artistId(track: app.echo.data.model.Track): String? = container.asmr.artistId(track)

    val stats: StateFlow<ProfileStats> = combine(
        container.playlists.playlists,
        container.playlists.liked,
        container.library.history(Section.ASMR),
    ) { playlists, liked, history ->
        ProfileStats(playlists.size, liked.size, history.sumOf { it.positionMs })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProfileStats())

    private val _update = MutableStateFlow<UpdateStep?>(null)
    val update: StateFlow<UpdateStep?> = _update
    private val _download = MutableStateFlow(UpdateDownload())
    val download: StateFlow<UpdateDownload> = _download
    private var downloadJob: Job? = null

    /** True when Install was tapped but Android needs "Install unknown apps" first: retried on return to the app. */
    private var installAfterPermission = false

    init {
        // A stored source that isn't offered any more (hidden, or adult sources turned off): the screens show another
        // one, so requests must go to that one too.
        viewModelScope.launch {
            combine(container.settings.settings, container.profile.profile) { s, p -> s.lastSourceId to SectionNav.activeSource(s.lastSourceId, p) to p.onboardingDone }
                .collect { (ids, onboarded) -> if (onboarded && ids.first != ids.second.id) selectSource(ids.second) }
        }
        // S.13 "Check for updates automatically": each time the app starts, after onboarding. S.14 opens unless Later
        // skipped that version. Updated since the last start: the new version's notes first, if wanted.
        viewModelScope.launch {
            delay(UPDATE_CHECK_DELAY_MS)
            val stored = container.settings.settings.first().updates
            val profile = container.profile.profile.first()
            val installed = BuildConfig.VERSION_NAME
            val updatedFrom = stored.lastRunVersion
            if (updatedFrom != installed) container.settings.updateUpdates { copy(lastRunVersion = installed) }
            if (!profile.onboardingDone) return@launch
            val wasUpdated = updatedFrom != null && isNewer(installed, than = updatedFrom)
            if (stored.autoCheck || (wasUpdated && stored.showWhatsNew)) updates.check()
            val feed = updates.feed.value
            when {
                _update.value != null -> Unit
                wasUpdated && stored.showWhatsNew && feed.installed.notes.isNotEmpty() -> _update.value = UpdateStep.WHATS_NEW
                stored.autoCheck && feed.available.let { it != null && it.version != stored.skippedVersion } ->
                    _update.value = UpdateStep.OFFER
            }
        }
    }

    /** A check asked for by hand (S.13): asks GitHub and offers the update even if Later skipped it before. */
    fun checkForUpdates() = viewModelScope.launch {
        updates.check()
        if (updates.feed.value.available != null && _update.value == null) _update.value = UpdateStep.OFFER
    }

    /** S.14 Later: don't offer this version again. */
    fun skipUpdate() {
        val version = updates.feed.value.available?.version
        viewModelScope.launch { container.settings.updateUpdates { copy(skippedVersion = version) } }
        _update.value = null
    }

    /** S.14 Update now / S.13 Update now → S.15: downloads the APK, then Install hands it to Android. */
    fun startUpdate() {
        val release = updates.feed.value.available ?: return
        downloadJob?.cancel()
        _download.value = UpdateDownload(total = release.apkBytes)
        _update.value = UpdateStep.DOWNLOADING
        if (release.apkUrl == null) {
            downloadJob = viewModelScope.launch { fakeDownload() } // the fake catalogue's release has no APK
            return
        }
        downloadJob = viewModelScope.launch {
            if (container.settings.settings.first().updates.wifiOnly && container.apkUpdater.isMetered()) {
                _download.value = UpdateDownload(failure = UpdateFailure.NeedsWifi)
                return@launch
            }
            val started = System.currentTimeMillis()
            try {
                val apk = container.apkUpdater.download(release) { done, total ->
                    val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1)
                    val left = if (done > 0) ((total - done) * elapsed / done / MS_PER_S).toInt() else null
                    _download.value = UpdateDownload(done, total, left)
                }
                _download.value = _download.value.copy(done = apk.length(), total = apk.length(), secondsLeft = 0, apk = apk)
            } catch (e: UpdateException) {
                _download.value = _download.value.copy(failure = e.failure)
            }
        }
    }

    private suspend fun fakeDownload() {
        val total = (FAKE_MB * BYTES_PER_MB).toLong()
        var done = 0L
        while (done < total) {
            delay(DOWNLOAD_TICK_MS)
            done = (done + total * DOWNLOAD_TICK_MS / DOWNLOAD_MS).coerceAtMost(total)
            _download.value = UpdateDownload(done, total, ((total - done) * DOWNLOAD_MS / total / MS_PER_S).toInt())
        }
    }

    /** Swiped away: hidden until the next launch, not skipped. */
    fun hideUpdate() { _update.value = null }

    fun cancelUpdate() {
        downloadJob?.cancel()
        installAfterPermission = false
        _update.value = null
    }

    /**
     * S.15 Install: Android's installer asks the user to confirm and replaces the app (the app closes). Without the
     * "Install unknown apps" permission, its settings page opens first and [onResume] tries again on return.
     */
    fun installUpdate() {
        val apk = _download.value.apk
        if (apk == null) { // the fake download
            _update.value = null
            return
        }
        val updater = container.apkUpdater
        try {
            if (updater.canInstall()) {
                installAfterPermission = false
                updater.install(apk)
            } else {
                installAfterPermission = true
                updater.openInstallPermission()
            }
        } catch (e: UpdateException) {
            _download.value = _download.value.copy(failure = e.failure)
        }
    }

    /** Back in the app: if Install was waiting for the permission and it was given, install now. */
    fun onResume() {
        if (installAfterPermission && _update.value == UpdateStep.DOWNLOADING && container.apkUpdater.canInstall()) installUpdate()
    }

    /** WHATS_NEW: seen. */
    fun closeWhatsNew() { _update.value = null }

    private fun isNewer(version: String, than: String): Boolean {
        val a = AppVersion.parse(version) ?: return false
        val b = AppVersion.parse(than) ?: return false
        return a > b
    }

    /** S.7: every table and both DataStores, then [onDone] (the shell restarts at O.1). */
    fun clearAllData(onDone: () -> Unit) = viewModelScope.launch {
        container.clearAllData()
        onDone()
    }

    /** S.12 Reset profile: name, avatar and age, then onboarding again. */
    fun resetProfile(onDone: () -> Unit) = viewModelScope.launch {
        container.profile.clear()
        onDone()
    }

    private companion object {
        const val UPDATE_CHECK_DELAY_MS = 1_500L
        const val DOWNLOAD_TICK_MS = 250L
        const val DOWNLOAD_MS = 20_000L
        const val MS_PER_S = 1_000L
        const val FAKE_MB = 18.4
        const val BYTES_PER_MB = 1_000_000
    }
}
