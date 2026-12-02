package app.echo.data.remote

import app.echo.data.model.GenreGroup
import app.echo.data.model.Idol
import app.echo.data.model.IdolFilter
import app.echo.data.model.Movie
import app.echo.data.model.MovieList
import app.echo.data.model.NewsCategory
import app.echo.data.model.NewsPost
import app.echo.data.model.Paged
import app.echo.data.model.Tag
import app.echo.data.model.VideoStream
import app.echo.data.repository.JavRepository
import app.echo.data.repository.Load
import kotlinx.coroutines.flow.Flow

/*
 * The real catalogue (CatalogMode.REAL): adapters from the :services scrapers to the UI models, so ViewModels and
 * screens keep their shape. Each section is filled in its phase of docs/android/coding.md (ASMR 3, Manga 4, JAV 5,
 * Hentai 6; ASMR, Manga and Hentai have their own files); until then a call reports UNSUPPORTED, which screens show as "not available from this source".
 */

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
