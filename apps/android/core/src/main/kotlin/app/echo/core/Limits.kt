package app.echo.core

/**
 * Fixed limits and timeouts, the same numbers as `web/backend-express/src/config/limits.ts`. Change both
 * together. The proxy and paging-registry limits of the Node server have no phone counterpart and are left out.
 */
public object Limits {
    private const val SECOND = 1_000L
    private const val MINUTE = 60 * SECOND
    private const val HOUR = 60 * MINUTE
    private const val DAY = 24 * HOUR

    /** asmr.one: connect and response-header timeouts. Track lists take about 20 s upstream. */
    public const val ASMR_CONNECT_TIMEOUT_MS: Long = 10 * SECOND
    public const val ASMR_RESPONSE_TIMEOUT_MS: Long = 60 * SECOND

    /** japaneseasmr.com: timeouts, and how long fetched pages are kept. */
    public const val JASMR_CONNECT_TIMEOUT_MS: Long = 10 * SECOND
    public const val JASMR_RESPONSE_TIMEOUT_MS: Long = 30 * SECOND
    public const val JASMR_CACHE_TTL_MS: Long = 30 * MINUTE

    /** japaneseasmr.com's robots.txt `Crawl-delay` (Node: `JASMR_CRAWL_DELAY_MS`, default 10 s). */
    public const val JASMR_CRAWL_DELAY_MS: Long = 10 * SECOND

    /** jasmr.net (JSON API): timeouts, the gap between requests, and how long responses are kept. */
    public const val JNET_CONNECT_TIMEOUT_MS: Long = 10 * SECOND
    public const val JNET_RESPONSE_TIMEOUT_MS: Long = 30 * SECOND
    public const val JNET_REQUEST_GAP_MS: Long = 1 * SECOND
    public const val JNET_CACHE_TTL_MS: Long = 30 * MINUTE

    /** hentaiasmr.moe (HTML pages): timeouts, the gap between requests, and how long pages are kept. */
    public const val HASMR_CONNECT_TIMEOUT_MS: Long = 10 * SECOND
    public const val HASMR_RESPONSE_TIMEOUT_MS: Long = 30 * SECOND
    public const val HASMR_REQUEST_GAP_MS: Long = 3 * SECOND
    public const val HASMR_CACHE_TTL_MS: Long = 30 * MINUTE

    /** 3hentai.to (Manga & Doujinshi): timeouts, the gap between requests, and how long pages are kept. */
    public const val THREEHENTAI_CONNECT_TIMEOUT_MS: Long = 10 * SECOND
    public const val THREEHENTAI_RESPONSE_TIMEOUT_MS: Long = 30 * SECOND
    public const val THREEHENTAI_REQUEST_GAP_MS: Long = 1 * SECOND
    public const val THREEHENTAI_LISTING_TTL_MS: Long = 5 * MINUTE
    public const val THREEHENTAI_GALLERY_TTL_MS: Long = 60 * MINUTE
    public const val THREEHENTAI_INDEX_TTL_MS: Long = 24 * HOUR

    /** javdatabase.com (JAV): timeouts, the gap between requests, and how long pages are kept. */
    public const val JAVDATABASE_CONNECT_TIMEOUT_MS: Long = 10 * SECOND
    public const val JAVDATABASE_RESPONSE_TIMEOUT_MS: Long = 30 * SECOND
    public const val JAVDATABASE_REQUEST_GAP_MS: Long = 1 * SECOND
    public const val JAVDATABASE_LISTING_TTL_MS: Long = 10 * MINUTE
    public const val JAVDATABASE_DETAIL_TTL_MS: Long = 6 * HOUR
    public const val JAVDATABASE_STATIC_TTL_MS: Long = 24 * HOUR

    /** How long the page where released movies start is remembered (Latest and Upcoming). */
    public const val JAV_BOUNDARY_TTL_MS: Long = 60 * MINUTE

    /**
     * jav.guru (JAV streams): timeouts, the gap between requests to jav.guru and to the embed host,
     * and how long each step's answer is kept. Search is rate-limited on the site, so the gap is wide.
     */
    public const val JAVGURU_CONNECT_TIMEOUT_MS: Long = 10 * SECOND
    public const val JAVGURU_RESPONSE_TIMEOUT_MS: Long = 30 * SECOND
    public const val JAVGURU_REQUEST_GAP_MS: Long = 2 * SECOND
    public const val JAVGURU_EMBED_GAP_MS: Long = 1 * SECOND
    public const val JAVGURU_POST_TTL_MS: Long = 7 * DAY
    public const val JAVGURU_MISS_TTL_MS: Long = 24 * HOUR
    public const val JAVGURU_SERVERS_TTL_MS: Long = 24 * HOUR
    public const val JAVGURU_STREAM_TTL_MS: Long = 60 * MINUTE

    /**
     * hanime (catalog): timeouts, how often the catalog is downloaded (Cloudflare keeps it for an hour,
     * so more often only returns the same copy), and the shortest gap between manual refreshes.
     */
    public const val HANIME_CONNECT_TIMEOUT_MS: Long = 10 * SECOND
    public const val HANIME_RESPONSE_TIMEOUT_MS: Long = 60 * SECOND
    public const val HANIME_SYNC_INTERVAL_MS: Long = 30 * MINUTE
    public const val HANIME_MANUAL_SYNC_GAP_MS: Long = 5 * MINUTE

    /** Title pages and the Browse page: one at a time, this far apart, kept a day. */
    public const val HANIME_PAGE_GAP_MS: Long = 1 * SECOND
    public const val HANIME_DETAILS_TTL_MS: Long = 24 * HOUR

    /**
     * hentaibros.net (a title's video): timeouts, the gap between requests, how long its list of posts
     * is used, and how long a title's video, or the lack of one, is remembered.
     */
    public const val HENTAIBROS_CONNECT_TIMEOUT_MS: Long = 10 * SECOND
    public const val HENTAIBROS_RESPONSE_TIMEOUT_MS: Long = 30 * SECOND
    public const val HENTAIBROS_GAP_MS: Long = 1 * SECOND
    public const val HENTAIBROS_POSTS_TTL_MS: Long = 24 * HOUR

    /** After the post list couldn't be read, how long before asking again. */
    public const val HENTAIBROS_POSTS_RETRY_MS: Long = 15 * MINUTE
    public const val HENTAIBROS_STREAM_TTL_MS: Long = 7 * DAY
    public const val HENTAIBROS_MISS_TTL_MS: Long = 6 * HOUR
}
