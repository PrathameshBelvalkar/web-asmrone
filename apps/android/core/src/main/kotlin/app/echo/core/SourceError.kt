package app.echo.core

/**
 * Every failure a source or service reports. The Kotlin form of `models/errors.ts` (`HttpError`,
 * `NotSupportedException`); [status] is the HTTP status the Node server answers with for the same case,
 * so both versions can be compared. The UI maps these to its `ErrorKind` (OFFLINE, NOT_FOUND, BLOCKED, …).
 */
public sealed class SourceError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** The Node server's status for this error. */
    public abstract val status: Int

    /** No answer: no network, DNS failure, reset, or timeout. Node lets these throw (500); the phone says "offline". */
    public class Offline(cause: Throwable) : SourceError("No connection: ${cause.message ?: cause::class.simpleName}", cause) {
        override val status: Int get() = 0
    }

    /** An address outside the source's allow-list, or input that can't be a valid id. Never sent. */
    public class BadRequest(message: String) : SourceError(message) {
        override val status: Int get() = 400
    }

    /** The site, or a cached lookup, says there is no such item. */
    public class NotFound(message: String = "not_found") : SourceError(message) {
        override val status: Int get() = 404
    }

    /** A content rule refuses the item (`HttpError(451)`). */
    public class Blocked(message: String = "This content is not available.") : SourceError(message) {
        override val status: Int get() = 451
    }

    /** The site is limiting requests, showed a bot check, or the back-off pause is still running. */
    public class Busy(message: String) : SourceError(message) {
        override val status: Int get() = 503
    }

    /** Any other answer the site shouldn't give (`HttpError.upstream(status, …)`). */
    public class Upstream(override val status: Int, message: String) : SourceError(message)

    /** The item exists but has no playable video (no jav.guru stream, no hentaibros post). */
    public class NoVideo(message: String = "No video for this title.") : SourceError(message) {
        override val status: Int get() = 404
    }

    /** The source doesn't offer this feature (`NotSupportedException`, 501): the UI hides it. */
    public class NotSupported(public val operation: String) : SourceError(operation) {
        override val status: Int get() = 501
    }
}
