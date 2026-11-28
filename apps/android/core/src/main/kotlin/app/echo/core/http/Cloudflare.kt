package app.echo.core.http

/**
 * Recognises a block or a bot check, so the client can pause ([BlockBackoff]) instead of parsing it.
 * NekoHub never tries to get past one: no WebView challenge solving, no browser User-Agent.
 *
 * Each Node client has its own marker pattern, and the Kotlin client passes the same one word for word.
 * [CHALLENGE_PAGE] is the strict default (javdatabase, jav.guru): it leaves out `challenge-platform`,
 * because javdatabase loads that script on normal pages too (docs/JAV.md §3.10). Sites that only ever
 * show it on the challenge (3hentai, hentaiasmr, japaneseasmr) use [PLATFORM_OR_JUST_A_MOMENT].
 */
public object Cloudflare {
    /** javdatabase.com, jav.guru. */
    public val CHALLENGE_PAGE: Regex = Regex("""<title>Just a moment|id="challenge-form"|cf-chl-widget""")

    /** hanime.tv: also Cloudflare's "Attention Required" block page. */
    public val CHALLENGE_OR_ATTENTION: Regex =
        Regex("""<title>Just a moment|<title>Attention Required|id="challenge-form"|cf-chl-widget""")

    /** hentaibros.net: also the "Verify you are human" widget. */
    public val CHALLENGE_ATTENTION_OR_VERIFY: Regex =
        Regex("""<title>Just a moment|<title>Attention Required|id="challenge-form"|cf-chl-widget|Verify you are human""")

    /** 3hentai.to, hentaiasmr.moe, japaneseasmr.com. */
    public val PLATFORM_OR_JUST_A_MOMENT: Regex = Regex("""cdn-cgi/challenge-platform|Just a moment""")

    /** The statuses every client treats as "stop asking for a while". */
    public fun isBlockStatus(status: Int): Boolean = status == 403 || status == 429 || status == 503

    /** Cloudflare's own header on a challenge answer. */
    public fun isMitigated(headers: okhttp3.Headers): Boolean = headers["cf-mitigated"] == "challenge"

    /**
     * True for a block or a bot check: a block status, the `cf-mitigated: challenge` header (only when
     * [checkHeader], as in the Node clients that read it), or [pattern] in the first [scanChars] of the
     * body (all of it when null).
     */
    public fun isBlocked(
        response: HttpResponse,
        pattern: Regex,
        checkHeader: Boolean = true,
        scanChars: Int? = null,
    ): Boolean {
        if (isBlockStatus(response.status)) return true
        if (checkHeader && isMitigated(response.headers)) return true
        val body = if (scanChars == null) response.body else response.body.take(scanChars)
        return pattern.containsMatchIn(body)
    }
}
