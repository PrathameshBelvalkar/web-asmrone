package app.echo.source.javdatabase

import app.echo.core.model.jav.JavIdolSort
import app.echo.core.model.jav.JavKind
import app.echo.core.model.jav.JavListBy
import app.echo.core.model.jav.JavMovieSort
import app.echo.core.rules.ContentRules
import app.echo.core.text.JsText

/** javdatabase.com (`extension/javdatabase/constants.ts`). Used under licence from the site. */
public object JavdatabaseConstants {
    public const val SITE: String = "https://www.javdatabase.com"

    /**
     * Content rules. Movies with any of these genres are never listed, opened or searched for, and the genres never
     * appear in the genre browser. This is a fixed list, not a setting.
     */
    public val BLOCKED_GENRES: List<String> =
        listOf("shotacon", "schoolgirl", "school", "school-uniform", "school-swimsuits", "sailor-uniform")

    /** Path segment of each kind's list and movie pages (`/movies/{slug}/`, `/uncensored/{slug}/`). */
    public val JavKind.path: String
        get() = when (this) {
            JavKind.CENSORED -> "movies"
            JavKind.UNCENSORED -> "uncensored"
        }

    public val JavListBy.path: String
        get() = when (this) {
            JavListBy.GENRE -> "genres"
            JavListBy.STUDIO -> "studios"
            JavListBy.DIRECTOR -> "directors"
        }

    /** NekoHub's sort → the site's `_sort_` value (null: the site's default order). */
    public val JavMovieSort.siteValue: String?
        get() = when (this) {
            JavMovieSort.RELEASE -> null
            JavMovieSort.MOST_FAVORITED -> "most_favorited"
            JavMovieSort.TOP_RATED -> "top_rated"
        }

    /** On the idol list the site labels `oldest` as "Name"; the default is the newest debut. */
    public val JavIdolSort.siteValue: String?
        get() = when (this) {
            JavIdolSort.DEBUT -> null
            JavIdolSort.NAME -> "oldest"
            JavIdolSort.TOP_RATED -> "top_rated"
            JavIdolSort.MOST_FAVORITED -> "most_favorited"
            JavIdolSort.NEWEST -> "newest"
        }

    /**
     * "Only her" on an idol page: the site's Featured Actress genre marks single-actress releases. The idol page
     * filters by it (`?_genre=featured-actress`) and pages the result with `ipage`.
     */
    public const val SOLO_GENRE: String = "featured-actress"

    /**
     * Featured Actress releases whose title says they have a cast of several: "49 Women", "Omnibus", "Harem",
     * "Threesome". The site gives no cast count in its lists, so this catches the ones the genre lets through. Her own
     * best-of collections stay, since she is still alone in them.
     */
    public val MULTI_CAST_TITLE: Regex = Regex(
        ContentRules.asciiBoundaries(
            "\\b(?:[0-9]+${JsText.SPACE}*(?:women|girls|actresses|ladies|idols|people|performers)\\b|omnibus|harem|orgy|" +
                "gangbang|threesome|foursome|lesbian|co-?star(?:ring)?|all[- ]stars?|several (?:women|girls|actresses))",
        ),
        RegexOption.IGNORE_CASE,
    )
}
