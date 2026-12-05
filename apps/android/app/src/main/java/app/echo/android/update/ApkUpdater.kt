package app.echo.android.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import app.echo.data.model.AppRelease
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Why a download stopped. */
sealed class UpdateFailure {
    data object Offline : UpdateFailure()
    data object NeedsWifi : UpdateFailure()
    data object Corrupt : UpdateFailure()
    data class Server(val status: Int) : UpdateFailure()
}

class UpdateException(val failure: UpdateFailure, cause: Throwable? = null) : Exception(failure.toString(), cause)

/**
 * Downloads a release's APK into the cache (`cache/updates`), checks its SHA-256 against the release notes, and hands
 * it to Android's package installer, which asks the user to confirm. Android also checks that the APK is signed with
 * the same key as the installed app.
 */
class ApkUpdater(private val context: Context, private val http: OkHttpClient) {
    private val dir get() = File(context.cacheDir, DIR)

    /** True on a network that may cost money (mobile data, a metered hotspot). */
    fun isMetered(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /**
     * The APK for [release], from the cache if a checked copy is there. [onProgress] gets bytes done and the total.
     * Throws [UpdateException].
     */
    suspend fun download(release: AppRelease, onProgress: (done: Long, total: Long) -> Unit): File = withContext(Dispatchers.IO) {
        val url = release.apkUrl ?: throw UpdateException(UpdateFailure.Server(0))
        dir.mkdirs()
        val file = File(dir, "Nekohub-${release.version}.apk")
        if (file.exists() && release.sha256 != null && sha256(file) == release.sha256) {
            onProgress(file.length(), file.length())
            return@withContext file
        }
        // Earlier versions' APKs are no longer needed.
        dir.listFiles()?.forEach { if (it != file) it.delete() }
        val part = File(dir, file.name + ".part")
        try {
            http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw UpdateException(UpdateFailure.Server(response.code))
                val body = response.body
                val total = body.contentLength().takeIf { it > 0 } ?: release.apkBytes
                val digest = MessageDigest.getInstance("SHA-256")
                var done = 0L
                body.byteStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(BUFFER)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            done += n
                            onProgress(done, total)
                        }
                    }
                }
                if (release.sha256 != null && digest.digest().toHex() != release.sha256) throw UpdateException(UpdateFailure.Corrupt)
            }
            if (!part.renameTo(file)) throw UpdateException(UpdateFailure.Corrupt)
            file
        } catch (e: IOException) {
            throw UpdateException(UpdateFailure.Offline, e)
        } finally {
            part.delete()
        }
    }

    /** False until the user allows this app to install apps (Android 8+: "Install unknown apps"). */
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Opens Android's "Install unknown apps" page for this app. */
    fun openInstallPermission() {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        start(intent)
    }

    /** Hands [apk] to the package installer; Android shows its own "Do you want to update this app?" dialog. */
    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        start(intent)
    }

    private fun start(intent: Intent) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            throw UpdateException(UpdateFailure.Server(0), e)
        }
    }

    private companion object {
        const val DIR = "updates"
        const val BUFFER = 64 * 1024
        const val APK_MIME = "application/vnd.android.package-archive"

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(BUFFER)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().toHex()
        }

        fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
    }
}
