package app.echo.source.hanime

import app.echo.core.rules.ContentRules
import app.echo.core.text.JsText.WORD_END
import app.echo.core.text.JsText.WORD_START
import java.text.Normalizer
import java.util.Locale

/** hanime.tv's addresses, content rules and tag groups (`extension/hanime/constants.ts`). */
public object HanimeConstants {
    public const val SITE: String = "https://hanime.tv"

    /** The whole catalog in one answer (`window.AppConfig.search_hvs_url` on the site). */
    public const val CATALOG_URL: String = "https://guest.freeanimehentai.net/api/v11/search_hvs"

    /** Hosts the catalog address may move to. A new address found on the home page must be on one. */
    public val CATALOG_HOSTS: List<String> = listOf("guest.freeanimehentai.net", "hanime.tv")

    /** Posters, covers, storyboards and tag pictures. Nothing else is passed on. */
    public const val IMAGE_PREFIX: String = "https://hanime-cdn.com/images/"

    public fun titleUrl(slug: String): String = "$SITE/videos/hentai/$slug"

    /**
     * Content rule: these series present their characters as children (the "LO" magazine titles, Kodomo no Jikan,
     * Gaki ni Modotte). They are matched by name in every language the site gives and are never listed. This is a
     * fixed list, not a setting. Other titles are not filtered by words in their names: across five languages that
     * blocked many unrelated titles (エロリーマン, "Adventure Kid").
     */
    public val BLOCKED_SERIES: Regex = Regex(
        "kodomo no jikan|こどもの時間|${WORD_START}lo re$WORD_END|lolipaco|gaki ni modotte|ガキにもどって|ガ○にもどって",
        RegexOption.IGNORE_CASE,
    )

    /** Content rule: a tag naming a blocked kind (`loli`, `shota`, `toddler`). The site has none today. */
    public fun isBlockedTag(tag: String): Boolean = ContentRules.BLOCKED_WORD.containsMatchIn(tag)

    public data class TagGroup(val group: String, val tags: List<String>)

    /** The site's tags, grouped for the Tags page and the filter sheet. Tags not listed go into [OTHER_TAG_GROUP]. */
    public val TAG_GROUPS: List<TagGroup> = listOf(
        TagGroup("Format", listOf("hd", "censored", "uncensored", "3d", "filmed", "pov", "x-ray", "softcore")),
        TagGroup(
            "Story",
            listOf("plot", "comedy", "horror", "fantasy", "vanilla", "harem", "ntr", "incest", "mind break", "mind control"),
        ),
        TagGroup(
            "Characters",
            listOf(
                "school girl", "milf", "teacher", "nurse", "maid", "glasses", "dark skin", "nekomimi", "tsundere",
                "futanari", "trap", "monster", "ugly bastard", "2000-year-old dragon girl", "big boobs", "pregnant",
            ),
        ),
        TagGroup("Pairing", listOf("yuri", "yaoi", "threesome", "orgy", "gangbang", "virgin")),
        TagGroup(
            "Acts",
            listOf(
                "blow job", "boob job", "hand job", "foot job", "rimjob", "anal", "creampie", "facial", "masturbation",
                "public sex", "lactation", "ahegao",
            ),
        ),
        TagGroup(
            "Fetish",
            listOf("bondage", "bdsm", "toys", "tentacle", "cosplay", "swimsuit", "watersports", "scat", "inflation"),
        ),
    )
    public const val OTHER_TAG_GROUP: String = "Other"

    /** Format tags aren't used for Home's tag shelves or for "similar". */
    public val FORMAT_TAGS: Set<String> = TAG_GROUPS[0].tags.toSet()

    private val MARKS = Regex("[\\u0300-\\u036f]")
    private val NOT_SLUG = Regex("[^a-z0-9]+")
    private val DASH_EDGES = Regex("^-+|-+$")

    /** `blow job` → `blow-job`; `Pink Pineapple` → `pink-pineapple`. */
    public fun slugify(name: String): String = Normalizer.normalize(name, Normalizer.Form.NFKD)
        .replace(MARKS, "")
        .lowercase(Locale.ROOT)
        .replace(NOT_SLUG, "-")
        .replace(DASH_EDGES, "")
}
