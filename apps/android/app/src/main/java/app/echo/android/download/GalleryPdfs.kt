package app.echo.android.download

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.provider.DocumentsContract
import app.echo.data.model.Gallery
import coil3.SingletonImageLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

sealed interface PdfState {
    val title: String

    data class Working(override val title: String, val done: Int, val total: Int) : PdfState
    data class Saved(override val title: String, val file: Uri) : PdfState
    data class Failed(override val title: String) : PdfState
}

/**
 * 2.5 "Save as PDF": a gallery's pages, in the file the person picked. One gallery at a time, one page at a time.
 * Pages already read come from the image cache. It goes on with the app in the background ([PdfService]).
 */
class GalleryPdfs(private val context: Context, private val http: OkHttpClient, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<Map<String, PdfState>>(emptyMap())
    /** By gallery id. */
    val state: StateFlow<Map<String, PdfState>> = _state
    private val jobs = mutableMapOf<String, Job>()
    private val oneAtATime = Mutex()

    @Synchronized
    fun save(gallery: Gallery, file: Uri) {
        if (gallery.pages.isEmpty() || jobs[gallery.id]?.isActive == true) return
        set(gallery.id, PdfState.Working(gallery.title, 0, gallery.pages.size))
        jobs[gallery.id] = scope.launch(Dispatchers.IO) {
            val temp = File(context.cacheDir, "pdf-${gallery.id}.tmp")
            var saved = false
            try {
                oneAtATime.withLock { write(gallery, temp, file) }
                saved = true
                set(gallery.id, PdfState.Saved(gallery.title, file))
            } catch (e: CancellationException) {
                _state.update { it - gallery.id }
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Gallery PDF")
                set(gallery.id, PdfState.Failed(gallery.title))
            } finally {
                temp.delete()
                // The picker already made the (empty) file.
                if (!saved) withContext(NonCancellable) { runCatching { DocumentsContract.deleteDocument(context.contentResolver, file) } }
            }
        }
        PdfService.start(context)
    }

    @Synchronized
    fun cancel(id: String) { jobs[id]?.cancel() }

    @Synchronized
    fun cancelAll() = jobs.values.forEach { it.cancel() }

    /** The saved or failed notice was closed. */
    fun dismiss(id: String) = _state.update { if (it[id] is PdfState.Working) it else it - id }

    private fun set(id: String, state: PdfState) = _state.update { it + (id to state) }

    private suspend fun write(gallery: Gallery, temp: File, file: Uri) {
        temp.outputStream().buffered().use { out ->
            val pdf = PdfWriter(out, gallery.title)
            gallery.pages.forEachIndexed { i, page ->
                val (jpeg, info) = jpegOf(pageBytes(page.url))
                pdf.addJpeg(jpeg, info)
                set(gallery.id, PdfState.Working(gallery.title, i + 1, gallery.pages.size))
            }
            pdf.finish()
        }
        runInterruptible {
            val out = context.contentResolver.openOutputStream(file, "w") ?: throw IOException("The file can't be written")
            out.use { target -> temp.inputStream().use { it.copyTo(target) } }
        }
    }

    private suspend fun pageBytes(url: String): ByteArray {
        SingletonImageLoader.get(context).diskCache?.openSnapshot(url)?.use { return it.data.toFile().readBytes() }
        var failure: IOException? = null
        repeat(TRIES) { attempt ->
            delay(if (attempt == 0) GAP_MS else RETRY_MS * attempt)
            try {
                return fetch(url)
            } catch (e: IOException) {
                failure = e
            }
        }
        throw failure ?: IOException("No image at $url")
    }

    private suspend fun fetch(url: String): ByteArray = runInterruptible {
        http.newCall(Request.Builder().url(url).build()).execute().use { res ->
            if (!res.isSuccessful) throw IOException("${res.code} for a page")
            res.body.bytes()
        }
    }

    /** The image as a JPEG a PDF can hold: as it is, or drawn again (PNG, WebP, GIF, print colours). */
    private fun jpegOf(bytes: ByteArray): Pair<ByteArray, JpegInfo> {
        JpegInfo.of(bytes)?.takeIf { it.components == 1 || it.components == 3 }?.let { return bytes to it }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IOException("A page is not an image")
        val flat = Bitmap.createBitmap(decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
        Canvas(flat).apply {
            drawColor(Color.WHITE)
            drawBitmap(decoded, 0f, 0f, null)
        }
        decoded.recycle()
        val out = ByteArrayOutputStream()
        flat.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        val info = JpegInfo(flat.width, flat.height, 3)
        flat.recycle()
        return out.toByteArray() to info
    }

    private companion object {
        const val TRIES = 3
        const val GAP_MS = 250L
        const val RETRY_MS = 2_000L
        const val QUALITY = 92
    }
}
