package app.echo.android.feature.jav.news

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.echo.android.R
import app.echo.android.feature.jav.JavHeader
import app.echo.android.feature.jav.JavTab
import app.echo.android.feature.jav.label
import app.echo.android.feature.manga.LoadFallback
import app.echo.android.navigation.Route
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.echoViewModel
import app.echo.android.ui.LoadMoreAtEnd
import app.echo.android.ui.MoreIndicator
import app.echo.android.ui.PagedItems
import app.echo.android.ui.PagedLoader
import app.echo.android.feature.jav.loaded
import app.echo.android.feature.jav.movieThumbSize
import app.echo.data.model.RankedEntry
import app.echo.designsystem.component.m3e.SegmentPosition
import app.echo.designsystem.component.m3e.EchoButton
import app.echo.designsystem.component.m3e.ButtonStyle
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import app.echo.data.fake.FakeCatalog
import app.echo.data.model.NewsCategory
import app.echo.data.model.NewsPost
import app.echo.data.model.Source
import app.echo.data.repository.JavRepository
import app.echo.data.repository.Load
import app.echo.designsystem.component.echo.ArticleHero
import app.echo.designsystem.component.echo.CoverImage
import app.echo.designsystem.component.echo.ShelfHeader
import app.echo.designsystem.component.m3e.ChipRow
import app.echo.designsystem.component.m3e.ChipSpec
import app.echo.designsystem.component.m3e.ChipStyle
import app.echo.designsystem.component.m3e.EchoFloatingToolbar
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.component.m3e.IconButtonStyle
import app.echo.designsystem.component.m3e.SegmentedList
import app.echo.designsystem.component.m3e.SegmentedListItem
import app.echo.designsystem.component.m3e.ToolbarAction
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoPreviewTheme
import app.echo.designsystem.preview.EchoPreviewThemes
import app.echo.designsystem.preview.EchoScreenPreviews
import app.echo.designsystem.theme.EchoTheme
import app.echo.designsystem.tokens.EchoSpacing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

// 3.1 News -----------------------------------------------------------------------------------------------------------

/** 3.1: the category chip (null = All) and its stories, a page at a time. */
data class JavNewsUiState(val category: NewsCategory? = null, val news: PagedItems<NewsPost> = PagedItems())

class JavNewsViewModel(private val jav: JavRepository) : ViewModel() {
    private val category = MutableStateFlow<NewsCategory?>(null)
    private val loader = PagedLoader(viewModelScope, NewsPost::id) { page -> jav.news(category.value, page) }

    val state: StateFlow<JavNewsUiState> = combine(category, loader.state) { c, news -> JavNewsUiState(c, news) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JavNewsUiState())

    init { loader.restart() }

    fun setCategory(value: NewsCategory?) {
        if (value == category.value) return
        category.value = value
        loader.restart()
    }
    fun retry() = loader.restart()
    fun more() = loader.more()
    fun retryMore() = loader.retryMore()
}

@Composable
fun JavNewsRoute(shell: ShellActions, source: Source, contentPadding: PaddingValues) {
    val vm = echoViewModel { JavNewsViewModel(it.jav) }
    val state by vm.state.collectAsStateWithLifecycle()
    JavNewsScreen(
        state = state,
        header = { JavHeader(JavTab.NEWS, shell, source) },
        contentPadding = contentPadding,
        onCategory = vm::setCategory,
        onRetry = vm::retry,
        onMore = vm::more,
        onRetryMore = vm::retryMore,
        onPost = { shell.open(Route.NewsPost(it)) },
    )
}

/** 3.1 News: All and the source's five categories, the top story, then the rest as a list that goes on. */
@Composable
fun JavNewsScreen(
    state: JavNewsUiState,
    header: @Composable () -> Unit,
    contentPadding: PaddingValues,
    onCategory: (NewsCategory?) -> Unit,
    onRetry: () -> Unit,
    onPost: (String) -> Unit,
    onMore: () -> Unit = {},
    onRetryMore: () -> Unit = {},
) {
    val categories = listOf(null) + NewsCategory.entries
    Column(Modifier.fillMaxSize().testTag("screen:3.1")) {
        header()
        ChipRow(
            chips = categories.map { ChipSpec(stringResource(it?.label() ?: R.string.jav_all)) },
            onClick = { onCategory(categories[it]) },
            selected = setOf(categories.indexOf(state.category)),
            modifier = Modifier.padding(vertical = EchoSpacing.xs + EchoSpacing.xxs),
        )
        val news = state.news.items
        if (news !is Load.Content) {
            LoadFallback(news, onRetry)
            return@Column
        }
        val posts = news.value
        val top = posts.first()
        val rest = posts.drop(1)
        val list = rememberLazyListState()
        LoadMoreAtEnd(list, posts.size, state.news.hasMore, onMore)
        LazyColumn(
            Modifier.weight(1f),
            state = list,
            contentPadding = PaddingValues(top = EchoSpacing.xs, bottom = contentPadding.calculateBottomPadding() + EchoSpacing.l),
        ) {
            item(key = "top") { TopStory(top) { onPost(top.id) } }
            item(key = "gap") { Box(Modifier.height(EchoSpacing.m)) }
            itemsIndexed(rest, key = { _, it -> it.id }) { i, post ->
                NewsRow(
                    post, SegmentPosition(i, rest.size), { onPost(post.id) },
                    Modifier.padding(horizontal = EchoSpacing.screenMargin, vertical = EchoSpacing.segmentedGap / 2),
                )
            }
            if (state.news.hasMore) item(key = "more") { MoreIndicator(state.news.moreFailed, onRetryMore) }
        }
    }
}

@Composable
private fun NewsCategory?.text(): String = stringResource(this?.label() ?: R.string.jav_tab_news)

/** The top story (Figma "M3E · Card (Elevated) — top story"): 236 dp image, a scrim, then the caption over it. */
@Composable
private fun TopStory(post: NewsPost, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        shape = MaterialTheme.shapes.extraLarge,
        elevation = CardDefaults.elevatedCardElevation(),
        modifier = Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.screenMargin).height(236.dp),
    ) {
        Box(Modifier.fillMaxSize()) {
            CoverImage(post.imageUrl, null, Modifier.fillMaxSize(), shape = null)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.75f))))
            Column(
                Modifier.align(Alignment.BottomStart).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    stringResource(R.string.jav_top_story, post.category.text()).uppercase(),
                    fontSize = 10.sp,
                    style = MaterialTheme.typography.labelSmallEmphasized,
                    color = Color(0xFF1C1C1C),
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color.White).padding(horizontal = 8.dp, vertical = 2.dp),
                )
                Text(post.headline, style = MaterialTheme.typography.titleLargeEmphasized, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(post.published, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.75f))
            }
        }
    }
}

/** A story row: category · date, the headline, the summary, and a 92 × 72 thumbnail. */
@Composable
private fun NewsRow(post: NewsPost, position: SegmentPosition, onClick: () -> Unit, modifier: Modifier) = SegmentedListItem(
    headline = post.headline,
    overline = "${post.category.text().uppercase()} · ${post.published}",
    supporting = post.summary.ifBlank { null },
    onClick = onClick,
    modifier = modifier,
    position = position,
    trailing = {
        val shape = RoundedCornerShape(14.dp)
        CoverImage(
            post.imageUrl, null,
            Modifier.size(92.dp, 72.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
            shape = shape,
        )
    },
)

// 3.2 News post ------------------------------------------------------------------------------------------------------

class JavNewsPostViewModel(id: String, jav: JavRepository) : ViewModel() {
    val post: StateFlow<Load<NewsPost>> = jav.newsPost(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Load.Loading)
}

private const val NEWS_URL = "https://www.javdatabase.com/news/"

@Composable
fun JavNewsPostRoute(id: String, shell: ShellActions, contentPadding: PaddingValues) {
    // Try again builds a fresh ViewModel, which loads again.
    var attempt by rememberSaveable { mutableIntStateOf(0) }
    val vm = echoViewModel(key = "news-$id-$attempt") { JavNewsPostViewModel(id, it.jav) }
    val post by vm.post.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    JavNewsPostScreen(
        onRetry = { attempt++ },
        post = post,
        contentPadding = contentPadding,
        onBack = shell::back,
        onShare = { p ->
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${p.headline}\n${p.url ?: NEWS_URL}")
            context.startActivity(Intent.createChooser(send, null))
        },
        onSource = { p -> uri.openUri(p.url ?: NEWS_URL) },
        onMovie = { shell.open(Route.Movie(it)) },
        onIdol = { shell.open(Route.Idol(it)) },
    )
}

/** Figma "Echo · Article hero": 300 dp. */
private val HERO_HEIGHT = 300.dp

/** Body text scales the Text button steps through. */
private val TextScales = listOf(1f, 1.15f, 1.3f)

/**
 * 3.2 News post: the hero, category, headline and date, the intro, then the weekly ranking as numbered rows that open
 * the movie (3.6) or the idol (3.9). A post with no ranking offers to read it on the source.
 */
@Composable
fun JavNewsPostScreen(
    post: Load<NewsPost>,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onShare: (NewsPost) -> Unit,
    onSource: (NewsPost) -> Unit,
    onMovie: (String) -> Unit,
    onIdol: (String) -> Unit,
    onRetry: () -> Unit = {},
) {
    var saved by rememberSaveable { mutableStateOf(false) }
    var scale by rememberSaveable { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize().testTag("screen:3.2")) {
        if (post !is Load.Content) {
            LoadFallback(post, onRetry = onRetry)
            return@Box
        }
        val p = post.value
        val colors = MaterialTheme.colorScheme
        val bodyStyle = MaterialTheme.typography.bodyLarge.let { it.copy(fontSize = it.fontSize * TextScales[scale], lineHeight = it.lineHeight * TextScales[scale]) }
        val scroll = rememberScrollState()
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll)
                .padding(bottom = contentPadding.calculateBottomPadding() + 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ArticleHero(p.imageUrl, onBack) {
                EchoIconButton(
                    if (saved) EchoIcons.BookmarkFilled else EchoIcons.Bookmark, stringResource(R.string.jav_save), { saved = !saved },
                    style = IconButtonStyle.Tonal,
                )
                EchoIconButton(EchoIcons.Share, stringResource(R.string.jav_share), { onShare(p) }, style = IconButtonStyle.Tonal)
            }
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    p.category.text().uppercase(),
                    style = MaterialTheme.typography.labelSmallEmphasized,
                    color = colors.onPrimary,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(colors.primary).padding(horizontal = 10.dp, vertical = 4.dp),
                )
                Text(p.headline, style = MaterialTheme.typography.headlineMediumEmphasized)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CoverImage(null, null, Modifier.size(32.dp), shape = RoundedCornerShape(16.dp))
                    Column {
                        Text(stringResource(R.string.jav_news_source), style = MaterialTheme.typography.labelLargeEmphasized)
                        Text(p.published, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                }
            }
            p.intro.ifBlank { p.summary }.takeIf { it.isNotBlank() }?.let { Text(it, style = bodyStyle, modifier = Modifier.padding(horizontal = 20.dp)) }
            if (p.ranked.isNotEmpty()) {
                SegmentedList(Modifier.padding(top = EchoSpacing.s)) {
                    p.ranked.forEach { entry -> item { RankedRow(entry, onMovie, onIdol) } }
                }
            } else {
                EchoButton(
                    stringResource(R.string.jav_read_on_site), { onSource(p) },
                    Modifier.padding(horizontal = 20.dp), style = ButtonStyle.Tonal, icon = EchoIcons.OpenInNew,
                )
            }
        }
        // The hero sits under the status bar; once it scrolls away, a surface strip keeps the text off the clock.
        val heroPx = with(androidx.compose.ui.platform.LocalDensity.current) { HERO_HEIGHT.toPx() }
        Box(
            Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars)
                .graphicsLayer { alpha = (scroll.value / heroPx).coerceIn(0f, 1f) }
                .background(colors.surface),
        )
        EchoFloatingToolbar(
            Modifier.align(Alignment.BottomCenter).padding(bottom = contentPadding.calculateBottomPadding() + EchoSpacing.l),
        ) {
            ToolbarAction(stringResource(R.string.jav_share), EchoIcons.Share, { onShare(p) })
            ToolbarAction(
                stringResource(if (saved) R.string.jav_saved else R.string.jav_save),
                if (saved) EchoIcons.BookmarkFilled else EchoIcons.Bookmark, { saved = !saved }, selected = saved,
            )
            ToolbarAction(stringResource(R.string.jav_text_size), EchoIcons.FormatSize, { scale = (scale + 1) % TextScales.size })
            ToolbarAction(stringResource(R.string.jav_source), EchoIcons.OpenInNew, { onSource(p) })
        }
    }
}

/** A ranking row: the place, the cover (or photo), the DVD ID (or name) and the studio (or age). */
@Composable
private fun RankedRow(entry: RankedEntry, onMovie: (String) -> Unit, onIdol: (String) -> Unit) {
    val (headline, supporting, image) = when (entry) {
        is RankedEntry.MovieEntry -> Triple(entry.movie.code.ifBlank { entry.movie.title }, entry.movie.studio.ifBlank { null }, entry.movie.coverUrl)
        is RankedEntry.IdolEntry -> Triple(entry.idol.name, entry.idol.age?.let { stringResource(R.string.jav_age, it) }, entry.idol.imageUrl)
    }
    SegmentedListItem(
        headline = headline,
        supporting = supporting,
        onClick = {
            when (entry) {
                is RankedEntry.MovieEntry -> onMovie(entry.movie.id)
                is RankedEntry.IdolEntry -> onIdol(entry.idol.id)
            }
        },
        leading = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(EchoSpacing.m)) {
                Text(
                    entry.rank.toString(),
                    style = MaterialTheme.typography.titleLargeEmphasized,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.width(28.dp),
                )
                val shape = RoundedCornerShape(10.dp)
                val size = if (entry is RankedEntry.MovieEntry) Modifier.size(movieThumbSize(entry.movie.censored)) else Modifier.size(48.dp, 64.dp)
                CoverImage(image, null, size.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape), shape = shape)
            }
        },
    )
}

// Previews -----------------------------------------------------------------------------------------------------------

@EchoScreenPreviews
@Composable
private fun JavNewsScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        JavNewsScreen(
            state = JavNewsUiState(news = loaded(FakeCatalog.news)),
            header = {
                JavHeader(JavTab.NEWS, "javdatabase", EchoIcons.Movie, "P", onSearch = {}, onSwitchSource = {}, onProfile = {}, onTab = {})
            },
            contentPadding = PaddingValues(), onCategory = {}, onRetry = {}, onPost = {},
        )
    }
}

@EchoScreenPreviews
@Composable
private fun JavNewsPostScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        JavNewsPostScreen(
            post = Load.Content(FakeCatalog.news.first()),
            contentPadding = PaddingValues(), onBack = {}, onShare = {}, onSource = {}, onMovie = {}, onIdol = {},
        )
    }
}
