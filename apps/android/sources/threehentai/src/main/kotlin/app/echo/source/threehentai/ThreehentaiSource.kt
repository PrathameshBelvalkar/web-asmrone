package app.echo.source.threehentai

import app.echo.core.Clock
import app.echo.core.Limits
import app.echo.core.SourceError
import app.echo.core.http.EchoHttp
import app.echo.core.model.manga.MangaGallery
import app.echo.core.model.manga.MangaIndex
import app.echo.core.model.manga.MangaIndexQuery
import app.echo.core.model.manga.MangaList
import app.echo.core.model.manga.MangaListQuery
import app.echo.core.model.manga.MangaSort
import app.echo.core.model.manga.MangaSource
import app.echo.core.model.manga.MangaTagKind
import okhttp3.OkHttpClient
import java.net.URLEncoder

/** 3hentai.to as a manga source (`threehentai.extension.ts`): builds the site's addresses and parses what comes back. */
public class ThreehentaiSource(
    http: OkHttpClient,
    times: ThreehentaiTimes = DEFAULT_TIMES,
    clock: Clock = Clock.System,
) : MangaSource {
    private val client = ThreehentaiClient(
        EchoHttp.source(http, Limits.THREEHENTAI_CONNECT_TIMEOUT_MS, Limits.THREEHENTAI_RESPONSE_TIMEOUT_MS),
        times,
        clock,
    )

    override suspend fun list(query: MangaListQuery): MangaList = ThreehentaiParsers.parseListing(client.page(listAddress(query)), query.page)

    override suspend fun index(query: MangaIndexQuery): MangaIndex {
        val params = listOfNotNull(
            query.letter?.let { "letter" to it },
            if (query.sort == MangaIndexQuery.Sort.POPULAR) "sort" to "popular" else null,
            if (query.page > 1) "page" to query.page.toString() else null,
        )
        return ThreehentaiParsers.parseIndexPage(client.page("/${INDEX_PATH.getValue(query.kind)}/${queryString(params)}"), query.page)
    }

    override suspend fun gallery(id: String): MangaGallery {
        if (!GALLERY_ID.matches(id)) throw SourceError.NotFound()
        return ThreehentaiParsers.parseReaderPage(client.page("/d/$id/1/"))
            ?: ThreehentaiParsers.parseGalleryPage(client.page("/d/$id/"), id)
            ?: throw SourceError.Upstream(502, "Could not read this gallery from 3hentai.to.")
    }

    public companion object {
        public val DEFAULT_TIMES: ThreehentaiTimes = ThreehentaiTimes(
            Limits.THREEHENTAI_REQUEST_GAP_MS, Limits.THREEHENTAI_LISTING_TTL_MS, Limits.THREEHENTAI_GALLERY_TTL_MS, Limits.THREEHENTAI_INDEX_TTL_MS,
        )
        private val GALLERY_ID = Regex("^\\d{1,9}$")

        /** What the controller lets through in Node: a slug goes into the address as it is. */
        private val SLUG = Regex("^[A-Za-z0-9_%.-]{1,200}$")
        private val INDEX_PATH = mapOf(
            MangaTagKind.TAG to "tags", MangaTagKind.ARTIST to "artists", MangaTagKind.CHARACTER to "characters",
            MangaTagKind.PARODY to "parodies", MangaTagKind.GROUP to "groups",
        )

        /** The site address for a list query. */
        public fun listAddress(query: MangaListQuery): String {
            val params = mutableListOf<Pair<String, String>>()
            val path = when (query) {
                is MangaListQuery.Browse -> "/kai".also { if (query.sort == MangaSort.POPULAR) params += "sort" to "popular" }
                is MangaListQuery.Search -> "/search/".also { params += "q" to query.q }
                is MangaListQuery.ByTag -> {
                    if (!SLUG.matches(query.slug)) throw SourceError.BadRequest("Not a name on this site.")
                    when (query.sort) {
                        MangaSort.NEW -> Unit
                        MangaSort.POPULAR -> params += "sort" to "popular"
                        MangaSort.DAY -> params += "sort" to "popular-24h"
                        MangaSort.WEEK -> params += "sort" to "popular-7d"
                    }
                    "/${query.kind.id}/${query.slug}/"
                }
            }
            if (query.page > 1) params += "page" to query.page.toString()
            return path + queryString(params)
        }

        /** `URLSearchParams`: space as `+`. */
        private fun queryString(params: List<Pair<String, String>>): String =
            if (params.isEmpty()) "" else params.joinToString("&", "?") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
    }
}
