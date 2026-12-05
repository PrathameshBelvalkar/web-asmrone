package app.echo.data.model

/** One Nekohub release (S.11, S.13, S.14). [apkUrl] is null for the installed copy and for the fake catalogue. */
data class AppRelease(
    val version: String,
    val sizeMb: Float,
    val date: String,
    val notes: List<String> = emptyList(),
    val apkUrl: String? = null,
    val apkBytes: Long = 0,
    /** SHA-256 of the APK from the release notes, lowercase hex. */
    val sha256: String? = null,
)

/** What the app knows about its versions. [checking] is true while a check runs; [error] is the last check's failure. */
data class UpdateFeed(
    val installed: AppRelease,
    val available: AppRelease?,
    val history: List<AppRelease>,
    val checking: Boolean = false,
    val error: String? = null,
)
