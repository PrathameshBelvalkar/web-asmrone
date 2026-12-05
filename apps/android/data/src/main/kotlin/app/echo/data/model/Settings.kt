package app.echo.data.model

/*
 * Settings stored in DataStore (`settings`), design.md §9.2. Defaults here are the app's defaults.
 */

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** S.8 Look and feel / O.8 Make it yours. */
data class ThemeSettings(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val pureBlack: Boolean = false,
    /** ARGB. #6750A4 is the M3 baseline seed (the exact Figma scheme). */
    val seedColor: Long = BASELINE_SEED,
    val dynamicPlayerColor: Boolean = true,
    val blurredPlayerBackground: Boolean = true,
    val biggerCovers: Boolean = false,
    val animations: Boolean = true,
) {
    companion object {
        const val BASELINE_SEED: Long = 0xFF6750A4
    }
}

enum class VideoQuality { AUTO, P1080, P720, P480 }

/** S.9 Playback. */
data class PlaybackSettings(
    val defaultSpeed: Float = 1f,
    val skipSeconds: Int = 10,
    val resume: Boolean = true,
    /** A track or video counts as finished this close to its end. */
    val finishedThresholdMs: Long = 2 * 60_000L,
    val finishedThresholdPercent: Int = 5,
    val defaultQuality: VideoQuality = VideoQuality.AUTO,
    val pictureInPicture: Boolean = true,
)

enum class ReadingMode { PAGED_RTL, PAGED_LTR, PAGED_VERTICAL, LONG_STRIP, LONG_STRIP_GAPS, TWO_PAGES }
enum class TapZones { DEFAULT, L_SHAPED, KINDLE, EDGE, OFF }
enum class ScaleType { FIT_SCREEN, FIT_WIDTH, FIT_HEIGHT, ORIGINAL }
enum class ReaderBackground { BLACK, GRAY, WHITE, AUTO }

/** S.10 Reader (defaults) and 2.8 Reader settings. */
data class ReaderSettings(
    val readingMode: ReadingMode = ReadingMode.PAGED_RTL,
    val tapZones: TapZones = TapZones.DEFAULT,
    val scaleType: ScaleType = ScaleType.FIT_SCREEN,
    val cropBorders: Boolean = false,
    val dualPageLandscape: Boolean = true,
    val background: ReaderBackground = ReaderBackground.BLACK,
    val showPageNumber: Boolean = true,
    val keepScreenOn: Boolean = true,
    val animatePageTransitions: Boolean = false,
    val filters: ReaderFilters = ReaderFilters(),
)

/** 2.8 Filter: how pages are drawn. [brightness] and [contrast] run from -75 to 75, 0 as the image is. */
data class ReaderFilters(
    val brightness: Int = 0,
    val contrast: Int = 0,
    val grayscale: Boolean = false,
    val invert: Boolean = false,
    /** Warmer paper, for the evening. */
    val warm: Boolean = false,
)

/** S.2 Preferences / S.3 Music source. */
data class AsmrSettings(
    val musicSource: String = Sources.asmrOne.id,
    val subtitlesOnly: Boolean = false,
    val sfwOnly: Boolean = false,
    val mirror: String = "asmr-100",
    val translationLanguage: String = "English",
    val homeTags: Set<String> = emptySet(),
    /** Translate work and chapter titles and descriptions of the Japanese sites into [translationLanguage]. */
    val translateTitles: Boolean = true,
)

/** S.5 JAV. */
data class JavSettings(val hideUpcoming: Boolean = false)

/** S.13 App updates. */
data class UpdateSettings(
    val autoCheck: Boolean = true,
    val wifiOnly: Boolean = true,
    val showWhatsNew: Boolean = true,
    /** S.14 "Later": this version is not offered again. */
    val skippedVersion: String? = null,
    /** When the last check succeeded, epoch millis (S.13 "Last checked 2 min ago"). */
    val lastCheckedAt: Long? = null,
    /** The version that ran last time: a newer one now means the app was updated ("Show what's new after updating"). */
    val lastRunVersion: String? = null,
)

/** S.4 AI subtitles (UI only for now). */
data class AiSubtitleSettings(val enabled: Boolean = false, val engine: String = "Whisper", val model: String = "base")

/** S.16 Ask Nekohub: which provider answers. Each needs the user's own key (kept in ApiKeyStore, not here). */
enum class AssistantProvider(val defaultModel: String) {
    GROQ("openai/gpt-oss-20b"),
    GEMINI("gemini-2.5-flash"),
}

/** S.16 / S.18 Ask Nekohub. The model is kept per provider, so switching back keeps the choice. */
data class AssistantSettings(
    val provider: AssistantProvider = AssistantProvider.GROQ,
    val groqModel: String = AssistantProvider.GROQ.defaultModel,
    val geminiModel: String = AssistantProvider.GEMINI.defaultModel,
    /** Likes, history and playlists may be read to answer. */
    val useLibrary: Boolean = true,
    /** Off: each chat is forgotten when the sheet closes. */
    val keepChats: Boolean = true,
) {
    val model: String get() = modelOf(provider)
    fun modelOf(p: AssistantProvider): String = when (p) {
        AssistantProvider.GROQ -> groqModel
        AssistantProvider.GEMINI -> geminiModel
    }
    fun withModel(m: String): AssistantSettings = when (provider) {
        AssistantProvider.GROQ -> copy(groqModel = m)
        AssistantProvider.GEMINI -> copy(geminiModel = m)
    }
}

/** Everything in the `settings` DataStore. */
data class Settings(
    val theme: ThemeSettings = ThemeSettings(),
    val playback: PlaybackSettings = PlaybackSettings(),
    val reader: ReaderSettings = ReaderSettings(),
    val asmr: AsmrSettings = AsmrSettings(),
    val jav: JavSettings = JavSettings(),
    val updates: UpdateSettings = UpdateSettings(),
    val aiSubtitles: AiSubtitleSettings = AiSubtitleSettings(),
    val assistant: AssistantSettings = AssistantSettings(),
    /** The source picked last in 0.1; the app starts on its section's Home. */
    val lastSourceId: String = Sources.asmrOne.id,
    /** S.11 debug: fake or real catalogue. */
    val catalogMode: CatalogMode = CatalogMode.DEFAULT,
)

/**
 * Where the catalogue comes from: [FAKE] serves FakeCatalog (Figma placeholders, no network); [REAL] runs the Kotlin
 * scrapers against the sites. Tests always use FAKE (the `echo.catalog=fake` system property).
 */
enum class CatalogMode {
    FAKE,
    REAL,
    ;

    companion object {
        /** REAL: a release build has no switch. Sections without a real source yet are hidden ([BUILT]). */
        val DEFAULT: CatalogMode = REAL

        /** The sections whose real sites work: all four since Phase 5 (docs/android/coding.md). */
        val BUILT: Set<Section> = setOf(Section.ASMR, Section.MANGA, Section.JAV, Section.HENTAI)

        /** Set by the test setups: `echo.catalog=fake` (or `real`) wins over the stored choice. */
        fun forced(): CatalogMode? = System.getProperty("echo.catalog")?.let { v -> entries.firstOrNull { it.name.equals(v, ignoreCase = true) } }
    }
}
