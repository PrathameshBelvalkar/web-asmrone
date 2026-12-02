package app.echo.android.testing

import app.echo.data.model.ContinueItem
import app.echo.data.model.Playlist
import app.echo.data.model.Section
import app.echo.data.model.Track
import app.echo.data.repository.LibraryRepository
import app.echo.data.repository.PlaylistRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/** viewModelScope runs on Dispatchers.Main; tests swap in a test dispatcher. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(val dispatcher: TestDispatcher = UnconfinedTestDispatcher()) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

/** In-memory [LibraryRepository] for ViewModel tests. */
class FakeLibrary(items: List<ContinueItem> = emptyList()) : LibraryRepository {
    val items = MutableStateFlow(items)
    val searches = MutableStateFlow<Map<Section, List<String>>>(emptyMap())

    override val continueAll: Flow<List<ContinueItem>> = this.items.map { l -> l.filterNot { it.finished } }
    override fun continueIn(section: Section) = items.map { l -> l.filter { it.section == section && !it.finished } }
    override fun history(section: Section) = items.map { l -> l.filter { it.section == section } }
    override suspend fun clearHistory(section: Section) { items.value = items.value.filterNot { it.section == section } }
    /** Last page saved per gallery id, with whether it was finished. */
    val progress = mutableMapOf<String, Pair<Int, Boolean>>()
    override suspend fun saveReadProgress(gallery: app.echo.data.model.Gallery, page: Int, finished: Boolean) {
        progress[gallery.id] = page to finished
    }
    /** Last position saved per track id, with whether its work was finished. */
    val listened = mutableMapOf<String, Pair<Long, Boolean>>()
    override suspend fun saveListenProgress(track: app.echo.data.model.Track, workTitle: String?, positionMs: Long, durationMs: Long, finished: Boolean) {
        listened[track.id] = positionMs to finished
    }
    override suspend fun listenPosition(track: app.echo.data.model.Track) = listened[track.id]?.takeIf { !it.second }?.first
    val watched = mutableMapOf<String, Long>()
    override suspend fun saveWatchProgress(movie: app.echo.data.model.Movie, positionMs: Long, durationMs: Long, finished: Boolean) {
        watched[movie.id] = positionMs
    }
    override suspend fun saveEpisodeProgress(title: app.echo.data.model.HentaiTitle, episode: Int, positionMs: Long, durationMs: Long, finished: Boolean) {
        watched[title.id] = positionMs
    }
    override suspend fun removeHistory(section: Section, id: String) {
        items.value = items.value.filterNot { it.section == section && it.id == id }
    }
    private val likedTitlesState = MutableStateFlow<List<app.echo.data.model.HentaiTitle>>(emptyList())
    override val likedTitles: Flow<List<app.echo.data.model.HentaiTitle>> = likedTitlesState
    override fun isTitleLiked(titleId: String) = likedTitlesState.map { l -> l.any { it.id == titleId } }
    override suspend fun setTitleLiked(title: app.echo.data.model.HentaiTitle, liked: Boolean) {
        likedTitlesState.value = likedTitlesState.value.filterNot { it.id == title.id } + listOfNotNull(title.takeIf { liked })
    }
    private val marked = MutableStateFlow<List<app.echo.data.model.Gallery>>(emptyList())
    override val bookmarks: Flow<List<app.echo.data.model.Gallery>> = marked
    override fun isBookmarked(galleryId: String) = marked.map { l -> l.any { it.id == galleryId } }
    override suspend fun setBookmarked(gallery: app.echo.data.model.Gallery, bookmarked: Boolean) {
        marked.value = marked.value.filterNot { it.id == gallery.id } + if (bookmarked) listOf(gallery) else emptyList()
    }
    override fun recentSearches(section: Section) = searches.map { it[section].orEmpty() }
    override suspend fun addSearch(section: Section, query: String) {
        searches.value = searches.value + (section to (listOf(query) + searches.value[section].orEmpty().minus(query)))
    }
    override suspend fun removeSearch(section: Section, query: String) {
        searches.value = searches.value + (section to searches.value[section].orEmpty().minus(query))
    }
}

/** In-memory [PlaylistRepository] for ViewModel tests. */
class FakePlaylists : PlaylistRepository {
    private val lists = MutableStateFlow<Map<Long, Pair<Playlist, List<Track>>>>(emptyMap())
    private val likedTracks = MutableStateFlow<List<Track>>(emptyList())
    private var nextId = 1L

    override val playlists = lists.map { m -> m.values.map { (p, t) -> p.copy(trackCount = t.size) } }
    override val liked: Flow<List<Track>> = likedTracks

    override fun tracks(playlistId: Long) = lists.map { it[playlistId]?.second.orEmpty() }
    override fun isLiked(trackId: String) = likedTracks.map { l -> l.any { it.id == trackId } }
    private val likedWorkList = MutableStateFlow<List<app.echo.data.model.Work>>(emptyList())
    override val likedWorks: Flow<List<app.echo.data.model.Work>> = likedWorkList
    override fun isWorkLiked(workId: String) = likedWorkList.map { l -> l.any { it.id == workId } }
    override suspend fun setWorkLiked(work: app.echo.data.model.Work, liked: Boolean) {
        likedWorkList.value = if (liked) likedWorkList.value + work else likedWorkList.value.filterNot { it.id == work.id }
    }
    private val followed = MutableStateFlow<List<app.echo.data.model.Artist>>(emptyList())
    override val following: Flow<List<app.echo.data.model.Artist>> = followed
    override fun isFollowing(artistId: String) = followed.map { l -> l.any { it.id == artistId } }
    override suspend fun setFollowing(artist: app.echo.data.model.Artist, following: Boolean) {
        followed.value = followed.value.filterNot { it.id == artist.id } + if (following) listOf(artist) else emptyList()
    }
    override suspend fun create(name: String): Long {
        val id = nextId++
        lists.value = lists.value + (id to (Playlist(id, name, 0) to emptyList()))
        return id
    }
    override suspend fun rename(id: Long, name: String) {
        lists.value[id]?.let { (p, t) -> lists.value = lists.value + (id to (p.copy(name = name) to t)) }
    }
    override suspend fun delete(id: Long) { lists.value = lists.value - id }
    override suspend fun add(playlistId: Long, track: Track): Boolean {
        if (lists.value[playlistId]?.second.orEmpty().any { it.id == track.id }) return false
        update(playlistId) { it + track }
        return true
    }
    override suspend fun move(playlistId: Long, from: Int, to: Int) = update(playlistId) { it.toMutableList().apply { add(to, removeAt(from)) } }
    override suspend fun remove(playlistId: Long, position: Int) = update(playlistId) { it.filterIndexed { i, _ -> i != position } }
    override suspend fun setLiked(track: Track, liked: Boolean) {
        likedTracks.value = if (liked) likedTracks.value + track else likedTracks.value.filterNot { it.id == track.id }
    }
    private fun update(id: Long, change: (List<Track>) -> List<Track>) {
        lists.value[id]?.let { (p, t) -> lists.value = lists.value + (id to (p to change(t))) }
    }
}
