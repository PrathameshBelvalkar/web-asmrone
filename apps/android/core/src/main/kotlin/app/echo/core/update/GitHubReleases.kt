package app.echo.core.update

import app.echo.core.SourceError
import app.echo.core.http.get
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** One published Android release on GitHub (tag `android-v1.2.3` or `android-v1.2.3-beta.1`). */
public data class AndroidRelease(
    val version: AppVersion,
    val tag: String,
    val prerelease: Boolean,
    /** ISO-8601, as GitHub gives it. */
    val publishedAt: String,
    /** The changelog bullets of the release notes, as plain text. */
    val notes: List<String>,
    val apkUrl: String,
    val apkBytes: Long,
    /** The APK's SHA-256 from the release notes' checksum block, lowercase hex; null if the notes have none. */
    val sha256: String?,
)

/**
 * The Android app's releases on GitHub (`.github/workflows/android-release.yml`): the repository's releases API, read
 * without a token (60 requests an hour per address, plenty for one check a day). Drafts are invisible to it, so a
 * release reaches the app once it is published. Mac releases (`v*`) and tool releases (`tools-*`) are skipped.
 */
public class GitHubReleases(
    private val http: OkHttpClient,
    private val repo: String = REPO,
    private val api: HttpUrl = "https://api.github.com".toHttpUrl(),
) {
    /** Every published Android release that has an APK, newest version first. Throws [SourceError] on failure. */
    public suspend fun android(): List<AndroidRelease> {
        val url = api.newBuilder().addPathSegments("repos/$repo/releases").addQueryParameter("per_page", "50").build()
        val response = http.get(url, headers = mapOf("Accept" to "application/vnd.github+json"))
        when {
            response.status == 403 || response.status == 429 -> throw SourceError.Busy("GitHub is limiting requests; try again later.")
            response.status !in 200..299 -> throw SourceError.Upstream(response.status, "GitHub answered ${response.status}.")
        }
        return parse(response.body)
    }

    public companion object {
        public const val REPO: String = "PrathameshBelvalkar/web-asmrone"
        public const val TAG_PREFIX: String = "android-v"

        private const val BAD_ANSWER = 502
        private val json = Json { ignoreUnknownKeys = true }

        /** The releases API's JSON → Android releases with an APK, newest version first. */
        public fun parse(body: String): List<AndroidRelease> {
            val releases = try {
                json.decodeFromString<List<ReleaseJson>>(body)
            } catch (e: IllegalArgumentException) {
                throw SourceError.Upstream(BAD_ANSWER, "GitHub's answer could not be read: ${e.message}")
            }
            return releases.asSequence()
                .filter { !it.draft && it.tagName.startsWith(TAG_PREFIX) }
                .mapNotNull { r ->
                    val version = AppVersion.parse(r.tagName.removePrefix(TAG_PREFIX)) ?: return@mapNotNull null
                    val apk = r.assets.firstOrNull { it.name.endsWith(".apk") } ?: return@mapNotNull null
                    val body = r.body.orEmpty()
                    AndroidRelease(
                        version = version,
                        tag = r.tagName,
                        prerelease = r.prerelease || version.preRelease != null,
                        publishedAt = r.publishedAt.orEmpty(),
                        notes = ReleaseNotes.changelog(body),
                        apkUrl = apk.url,
                        apkBytes = apk.size,
                        sha256 = ReleaseNotes.sha256(body, apk.name),
                    )
                }
                .sortedByDescending { it.version }
                .toList()
        }
    }
}

/** What an update check found for one channel. */
public data class UpdateCheck(val available: AndroidRelease?, val history: List<AndroidRelease>)

/**
 * Picks the update for [installed]: the newest release above it. Pre-releases are never offered. The history is every
 * release, newest first, plus the installed one if it is published.
 */
public fun List<AndroidRelease>.check(installed: AppVersion): UpdateCheck {
    val offered = filter { !it.prerelease || it.version == installed }
    return UpdateCheck(available = offered.firstOrNull { it.version > installed }, history = offered)
}

@Serializable
private data class ReleaseJson(
    @SerialName("tag_name") val tagName: String,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("published_at") val publishedAt: String? = null,
    val body: String? = null,
    val assets: List<AssetJson> = emptyList(),
)

@Serializable
private data class AssetJson(
    val name: String,
    val size: Long,
    @SerialName("browser_download_url") val url: String,
)
