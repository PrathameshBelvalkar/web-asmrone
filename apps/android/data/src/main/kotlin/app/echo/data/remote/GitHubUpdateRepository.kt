package app.echo.data.remote

import app.echo.core.SourceError
import app.echo.core.update.AndroidRelease
import app.echo.core.update.AppVersion
import app.echo.core.update.GitHubReleases
import app.echo.core.update.check
import app.echo.data.model.AppRelease
import app.echo.data.model.UpdateFeed
import app.echo.data.repository.SettingsRepository
import app.echo.data.repository.UpdateRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Updates from the repository's GitHub releases (`android-v*` tags); pre-releases are never offered. */
class GitHubUpdateRepository(
    private val github: GitHubReleases,
    private val settings: SettingsRepository,
    private val installedVersion: String,
    private val now: () -> Long = System::currentTimeMillis,
) : UpdateRepository {
    private val installed = AppRelease(installedVersion, 0f, "")
    private val _feed = MutableStateFlow(UpdateFeed(installed, available = null, history = emptyList()))
    override val feed: StateFlow<UpdateFeed> = _feed
    private val running = Mutex()

    override suspend fun check() {
        if (running.isLocked) return running.withLock { } // a check is running: wait for its answer
        running.withLock {
            _feed.update { it.copy(checking = true, error = null) }
            try {
                val current = AppVersion.parse(installedVersion)
                val releases = github.android()
                val found = if (current != null) {
                    releases.check(current)
                } else {
                    null // a debug build with an odd version: show the history, offer nothing
                }
                val history = (found?.history ?: releases).map { it.toAppRelease() }
                _feed.value = UpdateFeed(
                    installed = history.firstOrNull { it.version == installedVersion } ?: installed,
                    available = found?.available?.toAppRelease(),
                    history = history,
                )
                settings.updateUpdates { copy(lastCheckedAt = now()) }
            } catch (e: CancellationException) {
                _feed.update { it.copy(checking = false) }
                throw e
            } catch (e: SourceError) {
                val why = if (e is SourceError.Offline) "no connection" else e.message ?: "the check failed"
                _feed.update { it.copy(checking = false, error = why) }
            }
        }
    }

    private companion object {
        val dateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
        const val BYTES_PER_MB = 1_000_000.0
        const val TENTHS = 10

        fun AndroidRelease.toAppRelease() = AppRelease(
            version = version.toString(),
            sizeMb = (apkBytes / BYTES_PER_MB * TENTHS).roundToInt() / TENTHS.toFloat(),
            date = runCatching { dateFormat.format(Instant.parse(publishedAt).atZone(ZoneId.systemDefault())) }.getOrDefault(""),
            notes = notes,
            apkUrl = apkUrl,
            apkBytes = apkBytes,
            sha256 = sha256,
        )
    }
}
