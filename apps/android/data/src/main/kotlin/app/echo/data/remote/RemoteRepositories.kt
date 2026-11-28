package app.echo.data.remote

import app.echo.data.model.Gallery
import app.echo.data.model.GenreGroup
import app.echo.data.model.HentaiDetails
import app.echo.data.model.HentaiFilter
import app.echo.data.model.HentaiTag
import app.echo.data.model.HentaiTitle
import app.echo.data.model.Idol
import app.echo.data.model.IdolFilter
import app.echo.data.model.Movie
import app.echo.data.model.MovieList
import app.echo.data.model.NewsCategory
import app.echo.data.model.NewsPost
import app.echo.data.model.PageImage
import app.echo.data.model.Paged
import app.echo.data.model.Shelf
import app.echo.data.model.Tag
import app.echo.data.model.TagKind
import app.echo.data.model.TagSort
import app.echo.data.model.VideoStream
import app.echo.data.repository.HentaiRepository
import app.echo.data.repository.JavRepository
import app.echo.data.repository.Load
import app.echo.data.repository.MangaRepository
import kotlinx.coroutines.flow.Flow

/*
 * The real catalogue (CatalogMode.REAL): adapters from the :services scrapers to the UI models, so ViewModels and
 * screens keep their shape. Each section is filled in its phase of docs/android/coding.md (ASMR 3, Manga 4, JAV 5,
 * Hentai 6; ASMR is RemoteAsmrRepository); until then a call reports UNSUPPORTED, which screens show as "not available from this source".
 */

/** Manga: 3hentai. */
class RemoteMangaRepository : MangaRepository {
    override fun browse(tab: Int): Flow<Load<List<Gallery>>> = unsupported("manga browse")
    override fun gallery(id: String): Flow<Load<Gallery>> = unsupported("manga gallery")
    override fun search(query: String): Flow<Load<List<Gallery>>> = unsupported("manga search")
    override fun tags(): Flow<Load<List<Tag>>> = unsupported("manga tags")
    override fun byTag(tagId: String): Flow<Load<List<Gallery>>> = unsupported("manga by tag")
    override fun byArtist(name: String): Flow<Load<List<Gallery>>> = unsupported("manga by artist")
    override fun artists(): Flow<Load<List<Tag>>> = unsupported("manga artists")
    override fun pages(galleryId: String): Flow<Load<List<PageImage>>> = unsupported("manga pages")
    override fun tagIndex(kind: TagKind, letter: Char?, sort: TagSort, page: Int): Flow<Load<Paged<Tag>>> =
        unsupported("manga index")
}

/** JAV: javdatabase for the catalogue, jav.guru for streams. */
class RemoteJavRepository : JavRepository {
    override fun news(category: NewsCategory?): Flow<Load<List<NewsPost>>> = unsupported("jav news")
    override fun newsPost(id: String): Flow<Load<NewsPost>> = unsupported("jav news post")
    override fun latest(): Flow<Load<List<Movie>>> = unsupported("jav latest")
    override fun movies(page: Int): Flow<Load<List<Movie>>> = unsupported("jav movies")
    override fun movie(id: String): Flow<Load<Movie>> = unsupported("jav movie")
    override fun idols(): Flow<Load<List<Idol>>> = unsupported("jav idols")
    override fun idol(id: String): Flow<Load<Pair<Idol, List<Movie>>>> = unsupported("jav idol")
    override fun genres(): Flow<Load<List<Tag>>> = unsupported("jav genres")
    override fun genreGroups(): Flow<Load<List<GenreGroup>>> = unsupported("jav genre groups")
    override fun movieList(filter: String): Flow<Load<MovieList>> = unsupported("jav movie list")
    override fun search(query: String): Flow<Load<List<Movie>>> = unsupported("jav search")
    override fun idols(filter: IdolFilter, page: Int): Flow<Load<Paged<Idol>>> = unsupported("jav idols filtered")
    override fun stream(movieId: String): Flow<Load<VideoStream>> = unsupported("jav stream")
}

/** Hentai: hanime's catalogue, hentaibros' videos. */
class RemoteHentaiRepository : HentaiRepository {
    override fun home(): Flow<Load<List<Shelf<HentaiTitle>>>> = unsupported("hentai home")
    override fun titles(page: Int): Flow<Load<List<HentaiTitle>>> = unsupported("hentai titles")
    override fun title(id: String): Flow<Load<HentaiTitle>> = unsupported("hentai title")
    override fun search(query: String): Flow<Load<List<HentaiTitle>>> = unsupported("hentai search")
    override fun seasons(): Flow<Load<List<Shelf<HentaiTitle>>>> = unsupported("hentai seasons")
    override fun catalog(): Flow<Load<List<HentaiTitle>>> = unsupported("hentai catalog")
    override fun tags(): Flow<Load<List<HentaiTag>>> = unsupported("hentai tags")
    override fun studios(): Flow<Load<List<Tag>>> = unsupported("hentai studios")
    override fun details(id: String): Flow<Load<HentaiDetails>> = unsupported("hentai details")
    override fun filtered(filter: HentaiFilter, page: Int): Flow<Load<Paged<HentaiTitle>>> = unsupported("hentai filtered")
    override fun stream(id: String, episode: Int): Flow<Load<VideoStream>> = unsupported("hentai stream")
}
