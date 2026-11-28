package app.echo.core.translation

/**
 * Languages of the Google translate endpoint (`extension/asmrone/languages.ts`). Order, names and codes were read
 * from translator-1.1.2.jar (Language enum). [name] is shown as the setting title.
 */
public data class TranslationLanguage(val name: String, val code: String)

public object Languages {
    private val TABLE = """
        AUTO auto AFRIKAANS af ALBANIAN sq AMHARIC am ARABIC ar ARMENIAN hy AZERBAIJANI az BASQUE eu BELARUSIAN be
        BENGALI bn BOSNIAN bs BULGARIAN bg CATALAN ca CEBUANO ceb CHICHEWA ny CHINESE_SIMPLIFIED zh-cn
        CHINESE_TRADITIONAL zh-tw CORSICAN co CROATIAN hr CZECH cs DANISH da DUTCH nl ENGLISH en ESPERANTO eo
        ESTONIAN et FILIPINO tl FINNISH fi FRENCH fr FRISIAN fy GALICIAN gl GEORGIAN ka GERMAN de GREEK el
        GUJARATI gu HATIAN_CREOLE ht HAUSA ha HAWAIIAN haw HEBREW_IW iw HEBREW_HE he HINDI hi HMONG hm HUNGARIAN hu
        ICELANDIC is IGBO ig INDONESIAN id IRISH ga ITALIAN it JAPANESE ja JAVANESE jw KANNADA kn KAZAKH kk KHMER km
        KOREAN ko KURDISH_KURMANJI ku KYRGYZ ky LAO lo LATIN la LATVIAN lv LITHUANIAN lt LUXEMBOURGISH lb
        MACEDONIAN mk MALAGASY mg MALAY ms MALAYALAM ml MALTESE mt MAORI mi MARATHI mr MONGOLIAN mn
        MYANMAR_BURMESE my NEPALI ne NORWEGIAN no ODIA or PASHTO ps PERSIAN fa POLISH pl PORTUGUESE pt PUNJABI pa
        ROMANIAN ro RUSSIAN ru SAMOAN sm SCOTS_GAELIC gd SERBIAN sr SESOTHO st SHONA sn SINDHI sd SINHALA si
        SLOVAK sk SLOVENIAN sl SOMALI so SPANISH es SUDANESE su SWAHILI sw SWEDISH sv TAJIK tg TAMIL ta TELUGU te
        THAI th TURKISH tr UKRAINIAN uk URDU ur UYGHUR ug UZBEK uz VIETNAMESE vi WELSH cy XHOSA xh YIDDISH yi
        YORUBA yo ZULU zu
    """.trimIndent()

    public val ALL: List<TranslationLanguage> =
        TABLE.split(Regex("\\s+")).filter { it.isNotEmpty() }.chunked(2).map { (name, code) -> TranslationLanguage(name, code) }

    public val ENGLISH: TranslationLanguage = TranslationLanguage("ENGLISH", "en")

    /** Languages offered as the translation target (the Kotlin settings list excludes AUTO), by name. */
    public fun targets(): List<TranslationLanguage> = ALL.filter { it.code != "auto" }.sortedBy { it.name }

    /** Kotlin `getTranslationLanguage()`: an unknown or missing code falls back to English. */
    public fun forCode(code: String?): TranslationLanguage = ALL.firstOrNull { it.code == code } ?: ENGLISH
}
