package app.echo.core.model.music

/**
 * The key/value settings a source reads (Echo `common` Settings, `models/echo/settings.ts`). The app passes the
 * user's choices in through this; sources never see DataStore.
 */
public interface SourceSettings {
    public fun getString(key: String): String?
    public fun getBoolean(key: String): Boolean?
    public fun getInt(key: String): Int? = null
    public fun getStringSet(key: String): Set<String>? = null

    public companion object {
        /** No settings: every source uses its defaults. */
        public val EMPTY: SourceSettings = of(emptyMap())

        /** Settings from a map (tests, and the app's adapter). */
        public fun of(values: Map<String, Any?>): SourceSettings = object : SourceSettings {
            override fun getString(key: String): String? = values[key] as? String
            override fun getBoolean(key: String): Boolean? = values[key] as? Boolean
            override fun getInt(key: String): Int? = values[key] as? Int

            @Suppress("UNCHECKED_CAST")
            override fun getStringSet(key: String): Set<String>? = values[key] as? Set<String>
        }
    }
}

/** The settings keys the ASMR sources share. */
public object SettingKeys {
    /** The target of every translation (a code from `Languages`). */
    public const val TRANSLATION_LANGUAGE: String = "translationLanguage"

    /** jasmr / jnet / hasmr: translate work and chapter titles and descriptions. On by default. */
    public const val TRANSLATE_TITLES: String = "jasmrTranslateTitles"
}
