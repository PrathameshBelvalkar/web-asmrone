package app.echo.data.remote

import app.echo.core.SourceError
import app.echo.data.repository.ErrorKind
import app.echo.data.repository.Load
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.coroutines.cancellation.CancellationException

/**
 * How a scraper failure shows on screen (docs/android/coding.md, "Mapping of errors"):
 * network/timeout → OFFLINE · 404 → NOT_FOUND · 451 → BLOCKED · 503 / back-off → BUSY · no video → NO_VIDEO ·
 * 501 → UNSUPPORTED (the screen hides the feature).
 */
fun SourceError.toErrorKind(): ErrorKind = when (this) {
    is SourceError.Offline -> ErrorKind.OFFLINE
    is SourceError.NotFound -> ErrorKind.NOT_FOUND
    // A refused address or id can't be opened: to the user it's a page that isn't there.
    is SourceError.BadRequest -> ErrorKind.NOT_FOUND
    is SourceError.Blocked -> ErrorKind.BLOCKED
    is SourceError.Busy -> ErrorKind.BUSY
    // The site answered with something it shouldn't (500, 502, …): try again later.
    is SourceError.Upstream -> ErrorKind.BUSY
    is SourceError.NoVideo -> ErrorKind.NO_VIDEO
    is SourceError.NotSupported -> ErrorKind.UNSUPPORTED
}

/**
 * The remote repositories' one way to call a service: Loading, then the result. Null or an empty list is
 * [Load.Empty]; a [SourceError] becomes [Load.Error] with its [ErrorKind]. Any other exception (a parser that no
 * longer understands the page) shows as BUSY and goes to [onUnexpected], so it can be logged and fixed.
 */
fun <T> sourceLoad(onUnexpected: (Throwable) -> Unit = {}, block: suspend () -> T?): Flow<Load<T>> = flow {
    emit(Load.Loading)
    val result: Load<T> = try {
        val value = block()
        when {
            value == null -> Load.Empty
            value is Collection<*> && value.isEmpty() -> Load.Empty
            value is app.echo.data.model.Paged<*> && value.items.isEmpty() && !value.hasMore -> Load.Empty
            value is app.echo.data.model.AsmrSearchResults && value.isEmpty -> Load.Empty
            else -> Load.Content(value)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: SourceError) {
        Load.Error(e.toErrorKind())
    } catch (e: Exception) {
        onUnexpected(e)
        Load.Error(ErrorKind.BUSY)
    }
    emit(result)
}

/** For a feature the real source doesn't have yet, or ever (Node's 501). */
fun <T> unsupported(operation: String): Flow<Load<T>> = sourceLoad { throw SourceError.NotSupported(operation) }
