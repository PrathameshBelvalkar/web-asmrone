package app.echo.android.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.echo.android.MainActivity
import app.echo.android.R
import app.echo.android.container
import app.echo.designsystem.icon.EchoIcons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import timber.log.Timber

/** Keeps [GalleryPdfs] going while the app is in the background, with a progress notification. */
class PdfService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val pdfs = container.galleryPdfs
        if (intent?.action == ACTION_CANCEL) pdfs.cancelAll()
        show(null)
        if (!watching) {
            watching = true
            scope.launch {
                pdfs.state.collect { all ->
                    val working = all.values.filterIsInstance<PdfState.Working>()
                    if (working.isEmpty()) {
                        ServiceCompat.stopForeground(this@PdfService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        // The one being written, not the ones waiting for it.
                        show(working.maxBy { it.done })
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    /** Android 15+ ends this kind of service after six hours a day. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        container.galleryPdfs.cancelAll()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun show(working: PdfState.Working?) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.pdf_channel), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getService(this, 1, Intent(this, PdfService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(EchoIcons.Download)
            .setContentTitle(getString(R.string.pdf_saving_title))
            // Not the gallery's title: notifications show on the lock screen.
            .setContentText(working?.let { getString(R.string.pdf_progress, it.done, it.total) })
            .setProgress(working?.total ?: 0, working?.done ?: 0, working == null)
            .setContentIntent(open)
            .addAction(0, getString(android.R.string.cancel), cancel)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            ServiceCompat.startForeground(this, NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: IllegalStateException) {
            // Not allowed now (the app left the screen): the save goes on while the process lives.
            Timber.w(e, "PDF service")
            stopSelf()
        }
    }

    companion object {
        private const val CHANNEL = "downloads"
        private const val NOTIFICATION = 2001
        private const val ACTION_CANCEL = "app.echo.android.pdf.CANCEL"

        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, PdfService::class.java)) }
                .onFailure { Timber.w(it, "PDF service") }
        }
    }
}
