package app.echo.core.translation

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Translations kept across restarts, by (language, text). With it, titles translated once stay translated, also
 * while Google's block pauses translation.
 */
public interface TranslationStore {
    /** The translations of every text in [texts], or null when any is missing. */
    public fun getAll(language: String, texts: List<String>): Map<String, String>?

    public fun get(language: String, text: String): String?

    public fun putAll(language: String, translations: Map<String, String>)
}

/**
 * A [TranslationStore] in one JSON file, the most recently used [maxEntries] kept. Written after each new batch
 * (atomically: a temp file, then a rename).
 */
public class FileTranslationStore(private val file: File, private val maxEntries: Int = 20_000) : TranslationStore {
    private val entries: LinkedHashMap<String, String> = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > maxEntries
    }.also { map ->
        runCatching { if (file.isFile) map.putAll(Json.decodeFromString(SERIALIZER, file.readText())) }
    }

    private fun key(language: String, text: String) = "$language\u0000$text"

    @Synchronized
    override fun getAll(language: String, texts: List<String>): Map<String, String>? {
        val out = HashMap<String, String>(texts.size)
        for (t in texts) out[t] = entries[key(language, t)] ?: return null
        return out
    }

    @Synchronized
    override fun get(language: String, text: String): String? = entries[key(language, text)]

    @Synchronized
    override fun putAll(language: String, translations: Map<String, String>) {
        if (translations.isEmpty()) return
        translations.forEach { (k, v) -> entries[key(language, k)] = v }
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(Json.encodeToString(SERIALIZER, entries))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }

    private companion object {
        val SERIALIZER = MapSerializer(String.serializer(), String.serializer())
    }
}
