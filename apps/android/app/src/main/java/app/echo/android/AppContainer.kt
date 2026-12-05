package app.echo.android

import app.echo.android.feature.ai.llm
import app.echo.android.download.GalleryPdfs
import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import app.echo.android.player.AudioCache
import app.echo.android.player.SwitchingPlayerController
import app.echo.android.player.TrackStreams
import app.echo.android.player.media3Player
import app.echo.core.SourceId
import app.echo.core.http.EchoHttp
import app.echo.core.http.ImageHeaders
import app.echo.core.translation.FileTranslationStore
import app.echo.services.AsmrService
import app.echo.services.MangaService
import app.echo.services.hanime.Hanime
import app.echo.core.Limits
import app.echo.data.model.Section
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import java.time.Instant
import timber.log.Timber
import app.echo.data.DataModule
import app.echo.data.fake.FakeAsmrRepository
import app.echo.android.update.ApkUpdater
import app.echo.core.update.GitHubReleases
import app.echo.data.fake.FakeUpdateRepository
import app.echo.data.remote.GitHubUpdateRepository
import app.echo.data.repository.UpdateRepository
import app.echo.data.model.CatalogMode
import app.echo.data.remote.RemoteAsmrRepository
import app.echo.data.remote.RemoteHentaiRepository
import app.echo.data.remote.RemoteJavRepository
import app.echo.services.JavService
import app.echo.services.JavStreamService
import app.echo.data.remote.RemoteMangaRepository
import app.echo.data.fake.FakeConfig
import app.echo.data.fake.FakeHentaiRepository
import app.echo.data.fake.FakeJavRepository
import app.echo.data.fake.FakeMangaRepository
import app.echo.data.fake.FakePlayerController
import app.echo.data.repository.AsmrRepository
import app.echo.data.repository.HentaiRepository
import app.echo.data.repository.JavRepository
import app.echo.data.repository.LibraryRepository
import app.echo.data.repository.ReaderPrefsRepository
import app.echo.data.repository.MangaRepository
import app.echo.data.repository.PlayerController
import app.echo.data.repository.PlaylistRepository
import app.echo.data.repository.ProfileRepository
import app.echo.data.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Hand-made DI (design.md §5.4): builds the long-lived objects once and hands them to ViewModels.
 * Device data (settings, profile, library, playlists) is real. The catalogue is FakeCatalog or the Kotlin scrapers,
 * by [catalogMode]; the audio player follows it (a fake one for the fake catalogue, [PlaybackService] for the sites).
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    /** Lives as long as the process. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val sources: List<SourceId> = SourceId.entries

    private val data = DataModule(context)
    val settings: SettingsRepository = data.settings
    val library: LibraryRepository = data.library
    val playlists: PlaylistRepository = data.playlists
    val readerPrefs: ReaderPrefsRepository = data.readerPrefs
    /** Ask Nekohub API keys, encrypted on the device (S.16–S.18). */
    val apiKeys: app.echo.data.secure.ApiKeyStore = data.apiKeys
    /** A search to run when a section's Search opens (Ask Nekohub's "See all"); taken once. */
    val pendingSearch = java.util.concurrent.ConcurrentHashMap<app.echo.data.model.Section, String>()

    /** Ask Nekohub chats kept on the device (AI.7). */
    val askChats: app.echo.data.repository.AskChatRepository = data.askChats
    /** S.17: checks a key before it is saved. */
    val keyVerifier: app.echo.android.feature.ai.AssistantKeyVerifier by lazy { app.echo.android.feature.ai.LlmKeyVerifier(::llmClient) }

    /** The OpenAI-compatible client for an Ask Nekohub provider (the key goes with each call, never stored here). */
    fun llmClient(p: app.echo.data.model.AssistantProvider): app.echo.core.ai.LlmClient =
        app.echo.core.ai.LlmClient(http, p.llm)

    /** Ask Nekohub's engine: one small JSON call to the provider, then the repositories. */
    val askEngine: app.echo.android.feature.ai.AskEngine by lazy {
        app.echo.android.feature.ai.LlmAskEngine(
            settings = settings,
            apiKeys = apiKeys,
            client = ::llmClient,
            catalog = app.echo.android.feature.ai.AskCatalog({ asmr }, { manga }, { jav }, { hentai }),
            library = library,
            playlists = playlists,
        )
    }

    /** AI.8: is there a network that reaches the internet right now? */
    fun isOnline(): Boolean {
        val cm = appContext.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    // Network ----------------------------------------------------------------------------------------------------

    /** OkHttp's disk cache for site answers (S.6 "Source caches" clears it). Images have Coil's own cache. */
    val httpCache = Cache(File(appContext.cacheDir, HTTP_CACHE_DIR), HTTP_CACHE_BYTES)

    /** The one client every source copies (one connection pool; honest User-Agent). */
    val http: OkHttpClient = EchoHttp.shared(httpCache)

    /** Headers some image hosts need; each source registers its hosts. */
    val imageHeaders = ImageHeaders()

    /** Coil's client: the shared pool, the image hosts' headers, and no OkHttp cache (Coil caches images itself). */
    val imageHttp: OkHttpClient = http.newBuilder().cache(null).addInterceptor(imageHeaders.interceptor).build()

    /** Galleries saved as PDF (2.5). */
    val galleryPdfs = GalleryPdfs(appContext, imageHttp, appScope)

    // Catalogue ----------------------------------------------------------------------------------------------------

    /** The four ASMR sites (built on first use; FAKE mode never builds them). */
    val asmrService: AsmrService by lazy {
        // Translations survive restarts (and Google's pauses); S.6 "Source caches" clears them with the rest.
        val store = FileTranslationStore(File(appContext.cacheDir, "translations.json"))
        AsmrService.create(http, store) { message, e -> Timber.w(e, message) }
    }

    /**
     * The Hentai section's backend: hanime's catalogue kept in `files/hanime` (the same files as the Node server's
     * `~/.echo-web/hanime`), hentaibros for videos. A fresh install starts from the copy in the APK
     * ([HanimeSeed]), so the section has titles before the first download finishes.
     */
    val hanime: Hanime by lazy {
        Hanime.create(
            http,
            File(appContext.filesDir, HANIME_DIR),
            seed = { dir -> HanimeSeed.install(appContext.assets, dir) },
            onWarning = { message, e -> Timber.w(e, message) },
        )
    }

    /**
     * Keeps the Hentai catalogue in step while the app is in the foreground (docs/HANIME.md §5): a check when the
     * app opens if the last one is 30 minutes old, then every 30 minutes. Only with the real sites and the Hentai
     * section turned on. There is no manual refresh and no background job.
     */
    fun startHentaiSync(foreground: Lifecycle) {
        appScope.launch {
            foreground.repeatOnLifecycle(Lifecycle.State.STARTED) {
                profile.profile.map { catalogMode == CatalogMode.REAL && Section.HENTAI in it.enabledSections }
                    .distinctUntilChanged()
                    .collectLatest { on -> if (on) syncHentai() }
            }
        }
    }

    private suspend fun syncHentai() {
        while (true) {
            val last = hanime.sync.status().lastCheckedAt?.let { Instant.parse(it).toEpochMilli() } ?: 0
            delay((last + Limits.HANIME_SYNC_INTERVAL_MS - System.currentTimeMillis()).coerceIn(0, Limits.HANIME_SYNC_INTERVAL_MS))
            try {
                hanime.sync.sync()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Logged by the sync; the last copy stays in use.
            }
            hanime.available.warm()
        }
    }

    /** The real sites. Tests pin the fake catalogue with the `echo.catalog` system property; there is no switch in the app. */
    private val _catalogMode = MutableStateFlow(CatalogMode.forced() ?: CatalogMode.DEFAULT)
    val catalogMode: CatalogMode get() = _catalogMode.value

    /** The profile; with the real catalogue, only the sections whose sites work are enabled in it. */
    val profile: ProfileRepository = BuiltSectionsProfile(data.profile, _catalogMode)

    private val fakeUpdates = FakeUpdateRepository()
    private val githubUpdates by lazy {
        GitHubUpdateRepository(
            GitHubReleases(http, BuildConfig.UPDATES_REPO, BuildConfig.UPDATES_API.toHttpUrl()), settings, BuildConfig.VERSION_NAME,
        )
    }

    /**
     * The versions S.11 and S.13 show and the update S.14 offers: the repository's GitHub releases; the fake catalogue
     * (UI tests) always offers its fake update.
     */
    val updates: UpdateRepository get() = if (catalogMode == CatalogMode.FAKE) fakeUpdates else githubUpdates

    /** Downloads and installs update APKs; no disk cache (an APK is read once) and room for slow connections. */
    val apkUpdater by lazy {
        ApkUpdater(appContext, http.newBuilder().cache(null).readTimeout(APK_READ_TIMEOUT_S, TimeUnit.SECONDS).build())
    }

    val fakeConfig = FakeConfig()
    private val fake = Catalog(
        FakeAsmrRepository(fakeConfig), FakeMangaRepository(fakeConfig), FakeJavRepository(fakeConfig), FakeHentaiRepository(fakeConfig),
    )
    private val real by lazy {
        Catalog(
            RemoteAsmrRepository(settings, asmrService, imageHeaders) { Timber.w(it, "ASMR source") },
            RemoteMangaRepository(MangaService.create(http)) { Timber.w(it, "Manga source") },
            JavService.create(http).let { jav ->
                RemoteJavRepository(jav, JavStreamService.create(jav, http)) { Timber.w(it, "JAV source") }
            },
            RemoteHentaiRepository(hanime, onUnexpected = { Timber.w(it, "Hentai source") }),
        )
    }
    private val catalog: Catalog get() = if (catalogMode == CatalogMode.REAL) real else fake

    val asmr: AsmrRepository get() = catalog.asmr
    val manga: MangaRepository get() = catalog.manga
    val jav: JavRepository get() = catalog.jav
    val hentai: HentaiRepository get() = catalog.hentai

    // Audio --------------------------------------------------------------------------------------------------------

    /** The queue's tracks and where they stream from; shared by the player and [PlaybackService]. */
    val queueStore = data.queue
    val audioCache = AudioCache(appContext, http)
    val trackStreams = TrackStreams(audioCache.factory) { asmr }

    val player: PlayerController = SwitchingPlayerController(
        scope = appScope,
        real = _catalogMode.map { it == CatalogMode.REAL }
            .stateIn(CoroutineScope(Dispatchers.Unconfined + SupervisorJob()), SharingStarted.Eagerly, catalogMode == CatalogMode.REAL),
        fakePlayer = FakePlayerController(appScope),
        createReal = { media3Player(appContext, this) },
    )

    private class Catalog(val asmr: AsmrRepository, val manga: MangaRepository, val jav: JavRepository, val hentai: HentaiRepository)

    /**
     * A video player for 3.7 / H.11 Theater. Its owner releases it. It takes audio focus as a movie (pausing other
     * audio, and pausing for calls) and pauses when headphones are unplugged.
     *
     * Decoders: the emulator's goldfish ones go last (they reject some streams' codec data, seen with HLS on API 37;
     * real devices don't have them), and a decoder that fails to start falls back to the next one.
     */
    @androidx.annotation.OptIn(UnstableApi::class)
    fun newVideoPlayer(): ExoPlayer = ExoPlayer.Builder(
        appContext,
        DefaultRenderersFactory(appContext)
            .setMediaCodecSelector { mimeType, secure, tunneling ->
                MediaCodecUtil.getDecoderInfos(mimeType, secure, tunneling).sortedBy { "goldfish" in it.name }
            }
            .setEnableDecoderFallback(true),
    )
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()

    /** S.7 Clear all data: Room, settings, profile and the site cache. The caller restarts at O.1. */
    suspend fun clearAllData() {
        // First, or its last progress would be saved into the emptied history.
        withContext(Dispatchers.Main.immediate) { player.stop() }
        data.clearAllData()
        withContext(Dispatchers.IO) {
            httpCache.evictAll()
            audioCache.clear()
        }
        if (CatalogMode.forced() == null) _catalogMode.value = CatalogMode.DEFAULT
    }

    /** Debug builds with the fake catalogue: fill Room with the Figma rows on a fresh install. */
    fun seedFakeData() {
        if (catalogMode == CatalogMode.FAKE) appScope.launch { data.seedFakeData() }
    }

    private companion object {
        const val HTTP_CACHE_DIR = "http"
        const val HANIME_DIR = "hanime"
        const val HTTP_CACHE_BYTES = 50L * 1024 * 1024
        const val APK_READ_TIMEOUT_S = 60L
    }
}
