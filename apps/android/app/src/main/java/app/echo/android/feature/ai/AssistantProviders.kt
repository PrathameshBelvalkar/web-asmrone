package app.echo.android.feature.ai

import androidx.annotation.StringRes
import app.echo.android.R
import app.echo.data.model.AssistantProvider

/** What S.16–S.19 show for a provider: its name, where to get a key, and the models offered in S.19. */
data class ProviderInfo(
    @StringRes val name: Int,
    /** "Gemini": in "Gemini API key" and "only sent to Gemini". */
    @StringRes val shortName: Int,
    @StringRes val summary: Int,
    /** "console.groq.com", shown in S.16 and the S.17 sheet. */
    val keySite: String,
    /** "console.groq.com → API Keys": where on [keySite] the key is made. */
    val keyPath: String,
    val keyUrl: String,
    val models: List<ModelOption>,
)

/** One S.19 choice. [note] is short ("Recommended · fast, good answers"). */
data class ModelOption(val id: String, val note: String)

val AssistantProvider.info: ProviderInfo
    get() = when (this) {
        AssistantProvider.GROQ -> ProviderInfo(
            name = R.string.ask_provider_groq,
            shortName = R.string.ask_provider_groq,
            summary = R.string.ask_provider_groq_summary,
            keySite = "console.groq.com",
            keyPath = "console.groq.com → API Keys",
            keyUrl = "https://console.groq.com/keys",
            models = listOf(
                ModelOption("openai/gpt-oss-20b", "Recommended · fast, good answers"),
                ModelOption("openai/gpt-oss-120b", "Best answers · slower, smaller free quota"),
                ModelOption("qwen/qwen3.8-27b", "Fast · good with short questions"),
                ModelOption("allam-2-7b", "Fastest · simplest answers"),
            ),
        )
        AssistantProvider.GEMINI -> ProviderInfo(
            name = R.string.ask_provider_gemini,
            shortName = R.string.ask_provider_gemini_short,
            summary = R.string.ask_provider_gemini_summary,
            keySite = "aistudio.google.com",
            keyPath = "aistudio.google.com → Get API key",
            keyUrl = "https://aistudio.google.com/apikey",
            models = listOf(
                ModelOption("gemini-2.5-flash", "Recommended · fast, good answers"),
                ModelOption("gemini-2.5-flash-lite", "Fastest · uses the least quota"),
                ModelOption("gemini-2.5-pro", "Best answers · slower, smaller free quota"),
            ),
        )
    }

/** Checks a key before it's saved (S.17 → S.17b when it fails). */
fun interface AssistantKeyVerifier {
    suspend fun verify(provider: AssistantProvider, key: String): Boolean
}

/**
 * S.19's list: the known models (with their notes) that the provider still offers, then any other chat model it
 * lists. Without a live list (not loaded yet, offline) the known ones.
 */
fun ProviderInfo.modelsWith(live: List<String>?): List<ModelOption> {
    if (live.isNullOrEmpty()) return models
    val known = models.filter { it.id in live }
    return known + live.filter { id -> known.none { it.id == id } }.sorted().map { ModelOption(it, "") }
}
