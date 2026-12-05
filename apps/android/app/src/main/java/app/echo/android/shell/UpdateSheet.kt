package app.echo.android.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.echo.android.R
import app.echo.android.update.UpdateFailure
import app.echo.android.feature.settings.ReleaseNotes
import app.echo.android.feature.settings.UpdateIcon
import app.echo.data.model.AppRelease
import app.echo.designsystem.component.m3e.ButtonStyle
import app.echo.designsystem.component.m3e.ComponentSize
import app.echo.designsystem.component.m3e.EchoButton
import app.echo.designsystem.component.m3e.EchoButtonGroup
import app.echo.designsystem.component.m3e.EchoSheet
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.tokens.EchoSpacing
import java.util.Locale
import kotlin.math.roundToInt

private const val BYTES_PER_MB = 1_000_000f
private const val SECONDS_PER_MIN = 60

/** "Install when ready" is longer than Cancel: it gets more of the row so it stays on one line. */
private const val INSTALL_WEIGHT = 1.5f

/**
 * The update sheet over the shell. [UpdateStep.OFFER] is Figma S.14 Update available (29:29607), Later · Update
 * now; [UpdateStep.DOWNLOADING] is S.15 Downloading update (29:29765), Cancel · Install when ready (Try again when
 * the download stopped); [UpdateStep.WHATS_NEW] is S.14's layout for the version just installed, with one OK.
 */
@Composable
fun UpdateSheet(
    release: AppRelease,
    step: UpdateStep,
    download: UpdateDownload,
    onLater: () -> Unit,
    onHide: () -> Unit,
    onUpdate: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
    onClose: () -> Unit,
) {
    val downloading = step == UpdateStep.DOWNLOADING
    val whatsNew = step == UpdateStep.WHATS_NEW
    val progress = download.progress
    val failure = download.failure
    EchoSheet(
        onDismiss = when (step) {
            UpdateStep.DOWNLOADING -> onCancel
            UpdateStep.WHATS_NEW -> onClose
            UpdateStep.OFFER -> onHide
        },
        modifier = Modifier.testTag(
            when (step) {
                UpdateStep.DOWNLOADING -> "overlay:S.15"
                UpdateStep.WHATS_NEW -> "overlay:whats-new"
                UpdateStep.OFFER -> "overlay:S.14"
            },
        ),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.screenMargin + EchoSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(EchoSpacing.m),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EchoSpacing.m)) {
                UpdateIcon(Modifier.size(56.dp))
                Column {
                    Text(
                        when (step) {
                            UpdateStep.DOWNLOADING -> when {
                                download.apk != null -> stringResource(R.string.update_ready, release.version)
                                failure != null -> stringResource(R.string.update_download_stopped, release.version)
                                else -> stringResource(R.string.update_downloading, release.version)
                            }
                            UpdateStep.WHATS_NEW -> stringResource(R.string.update_whats_new_title, release.version)
                            UpdateStep.OFFER -> stringResource(R.string.update_ready, release.version)
                        },
                        style = MaterialTheme.typography.titleLargeEmphasized,
                    )
                    Text(
                        when (step) {
                            UpdateStep.DOWNLOADING -> progressText(download)
                            UpdateStep.WHATS_NEW -> stringResource(R.string.update_whats_new_meta, release.date)
                            UpdateStep.OFFER -> stringResource(R.string.update_ready_meta, release.sizeMb.toString(), release.date)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (downloading) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EchoSpacing.m)) {
                    LinearWavyProgressIndicator(progress = { progress }, modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.update_percent, (progress * 100).roundToInt()), style = MaterialTheme.typography.labelLarge)
                }
                val noteColor = if (failure != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                Row(horizontalArrangement = Arrangement.spacedBy(EchoSpacing.s)) {
                    Icon(painterResource(EchoIcons.Info), null, tint = noteColor, modifier = Modifier.size(16.dp))
                    Text(
                        failure?.let { failureText(it) } ?: stringResource(R.string.update_install_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = noteColor,
                        modifier = Modifier.testTag("update:note"),
                    )
                }
            } else {
                Text(
                    stringResource(R.string.update_whats_new).uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ReleaseNotes(release.notes)
            }
        }
        EchoButtonGroup(Modifier.padding(top = EchoSpacing.l, bottom = EchoSpacing.l)) {
            if (whatsNew) {
                EchoButton(stringResource(android.R.string.ok), onClose, Modifier.weight(1f), size = ComponentSize.M)
            } else if (downloading) {
                EchoButton(stringResource(android.R.string.cancel), onCancel, Modifier.weight(1f), ButtonStyle.Outlined, ComponentSize.M)
                if (failure != null) {
                    EchoButton(
                        stringResource(R.string.update_retry), onUpdate, Modifier.weight(INSTALL_WEIGHT),
                        size = ComponentSize.M, icon = EchoIcons.Download,
                    )
                } else {
                    EchoButton(
                        stringResource(if (progress >= 1f) R.string.update_install else R.string.update_install_when_ready),
                        onInstall, Modifier.weight(INSTALL_WEIGHT), size = ComponentSize.M, icon = EchoIcons.Download, enabled = progress >= 1f,
                    )
                }
            } else {
                EchoButton(stringResource(R.string.update_later), onLater, Modifier.weight(1f), ButtonStyle.Outlined, ComponentSize.M)
                EchoButton(
                    stringResource(R.string.settings_update_now), onUpdate, Modifier.weight(1f),
                    size = ComponentSize.M, icon = EchoIcons.Download,
                )
            }
        }
    }
}

/** "11.8 of 18.4 MB · about 20 s left" (minutes past one minute; no estimate until bytes arrive). */
@Composable
private fun progressText(download: UpdateDownload): String {
    val done = String.format(Locale.ROOT, "%.1f", download.done / BYTES_PER_MB)
    val total = String.format(Locale.ROOT, "%.1f", download.total / BYTES_PER_MB)
    val left = download.secondsLeft
    return when {
        download.apk != null || left == null || download.failure != null -> stringResource(R.string.update_progress_plain, done, total)
        left >= SECONDS_PER_MIN -> stringResource(R.string.update_progress_min, done, total, (left / SECONDS_PER_MIN.toFloat()).roundToInt())
        else -> stringResource(R.string.update_progress, done, total, left)
    }
}

@Composable
private fun failureText(failure: UpdateFailure): String = when (failure) {
    UpdateFailure.Offline -> stringResource(R.string.update_failed_offline)
    UpdateFailure.NeedsWifi -> stringResource(R.string.update_failed_wifi)
    UpdateFailure.Corrupt -> stringResource(R.string.update_failed_corrupt)
    is UpdateFailure.Server -> stringResource(R.string.update_failed_server, failure.status)
}
