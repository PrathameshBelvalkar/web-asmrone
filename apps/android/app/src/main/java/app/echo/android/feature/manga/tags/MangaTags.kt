package app.echo.android.feature.manga.tags

import app.echo.android.feature.manga.MangaIndexUiState
import app.echo.android.feature.manga.MangaIndexViewModel
import app.echo.android.ui.LoadMoreAtEnd
import app.echo.android.ui.MoreIndicator
import app.echo.android.ui.PagedItems
import app.echo.data.model.TagKind
import app.echo.data.model.TagSort
import app.echo.designsystem.component.m3e.SegmentPosition
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.echo.android.R
import app.echo.android.feature.manga.LoadFallback
import app.echo.android.feature.manga.formatCount
import app.echo.android.navigation.Route
import app.echo.android.navigation.ShellActions
import app.echo.android.ui.echoViewModel
import app.echo.data.model.Source
import app.echo.data.model.Tag
import app.echo.data.repository.Load
import app.echo.designsystem.component.echo.AzFastScroller
import app.echo.designsystem.component.echo.EmptyState
import app.echo.designsystem.component.m3e.ConnectedButtonGroup
import app.echo.designsystem.component.m3e.ConnectedOption
import app.echo.designsystem.component.m3e.EchoSearchAppBar
import app.echo.designsystem.component.m3e.InlineSearchBar
import app.echo.designsystem.component.m3e.SectionTabs
import app.echo.designsystem.component.m3e.SegmentedListItem
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoPreviewTheme
import app.echo.designsystem.preview.EchoPreviewThemes
import app.echo.designsystem.preview.EchoScreenPreviews
import app.echo.designsystem.theme.EchoTheme
import app.echo.designsystem.tokens.EchoSpacing

@Composable
fun MangaTagsRoute(shell: ShellActions, source: Source, contentPadding: PaddingValues) {
    val vm = echoViewModel(key = "tags") { MangaIndexViewModel(TagKind.TAG, it.manga, TagSort.POPULAR) }
    val state by vm.state.collectAsStateWithLifecycle()
    MangaTagsScreen(
        state = state,
        sourceName = source.name,
        sectionIcon = shell.sectionIcon(source.section),
        profileInitial = shell.profileInitial,
        contentPadding = contentPadding,
        onSearch = { shell.open(Route.MangaSearch) },
        onSwitchSource = shell::openSourceSwitcher,
        onProfile = shell::openProfile,
        onSection = { i -> shell.open(if (i == 0) Route.MangaBrowse else Route.MangaArtists) },
        onQuery = vm::setQuery,
        onSort = vm::setSort,
        onRetry = vm::retry,
        onTag = { shell.open(Route.TagList(it)) },
        onLetter = vm::setLetter,
        onMore = vm::more,
        onRetryMore = vm::retryMore,
    )
}

/** Figma 2.3 Tags index (28:1836): the most used tags first; A–Z (2.3b) shows one letter at a time, with a letter rail. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MangaTagsScreen(
    state: MangaIndexUiState,
    sourceName: String,
    sectionIcon: Int,
    profileInitial: String,
    contentPadding: PaddingValues,
    onSearch: () -> Unit,
    onSwitchSource: () -> Unit,
    onProfile: () -> Unit,
    onSection: (Int) -> Unit,
    onQuery: (String) -> Unit,
    onSort: (TagSort) -> Unit,
    onRetry: () -> Unit,
    onTag: (String) -> Unit,
    modifier: Modifier = Modifier,
    onLetter: (Char) -> Unit = {},
    onMore: () -> Unit = {},
    onRetryMore: () -> Unit = {},
) {
    Box(modifier.fillMaxSize().testTag("screen:2.3")) {
        Column(Modifier.fillMaxSize()) {
            EchoSearchAppBar(
                source = sourceName, sectionIcon = sectionIcon, profileInitial = profileInitial,
                onSearch = onSearch, onSwitchSource = onSwitchSource, onProfile = onProfile,
            )
            SectionTabs(
                tabs = listOf(
                    stringResource(R.string.manga_tab_browse),
                    stringResource(R.string.manga_tab_tags),
                    stringResource(R.string.manga_tab_artists),
                ),
                selected = 1,
                onSelect = { if (it != 1) onSection(it) },
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = EchoSpacing.screenMargin, vertical = EchoSpacing.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                InlineSearchBar(
                    query = state.query,
                    onQueryChange = onQuery,
                    placeholder = stringResource(R.string.manga_search_tags_hint),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(EchoSpacing.s))
                ConnectedButtonGroup(
                    options = listOf(
                        ConnectedOption(stringResource(R.string.manga_az)),
                        ConnectedOption(stringResource(R.string.manga_popular)),
                    ),
                    selected = state.sort.ordinal,
                    onSelect = { onSort(TagSort.entries[it]) },
                    equalWidth = false,
                )
            }
            val names = state.names
            val byLetter = state.sort == TagSort.AZ && state.query.isBlank()
            Box(Modifier.fillMaxSize()) {
                if (names.items is Load.Content) {
                    val listState = rememberLazyListState()
                    LoadMoreAtEnd(listState, names.list.size, names.hasMore, onMore)
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(
                            start = EchoSpacing.screenMargin,
                            // Leaves room for the A–Z rail (Figma 2.3).
                            end = if (byLetter) EchoSpacing.screenMargin + EchoSpacing.xl else EchoSpacing.screenMargin,
                            bottom = contentPadding.calculateBottomPadding() + EchoSpacing.l,
                        ),
                        verticalArrangement = Arrangement.spacedBy(EchoSpacing.segmentedGap),
                    ) {
                        if (byLetter) {
                            item(key = "letter") {
                                Text(
                                    state.letter.uppercase(),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = EchoSpacing.m, bottom = EchoSpacing.xs),
                                )
                            }
                        }
                        itemsIndexed(names.list, key = { _, tag -> tag.id }) { i, tag ->
                            SegmentedListItem(
                                headline = tag.name,
                                onClick = { onTag(tag.id) },
                                position = SegmentPosition(i, names.list.size),
                                leading = { Icon(painterResource(EchoIcons.LabelFilled), null) },
                                trailing = {
                                    if (tag.count > 0) {
                                        Text(
                                            formatCount(tag.count),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                },
                            )
                        }
                        if (names.hasMore) item(key = "more") { MoreIndicator(names.moreFailed, onRetryMore) }
                    }
                } else {
                    LoadFallback(names.items, onRetry)
                }
                if (byLetter) {
                    AzFastScroller(
                        selected = state.letter.uppercase(),
                        onLetter = { letter -> onLetter(letter.first().lowercaseChar()) },
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = EchoSpacing.s, end = EchoSpacing.xxs),
                    )
                }
            }
        }
    }
}

@EchoScreenPreviews
@Composable
private fun MangaTagsScreenPreview(@PreviewParameter(EchoPreviewThemes::class) theme: EchoPreviewTheme) = EchoTheme(theme.config) {
    Surface {
        MangaTagsScreen(
            state = MangaIndexUiState(
                sort = TagSort.AZ,
                names = PagedItems(Load.Content(listOf(Tag("tag-A1", "Atag name 1", 1100), Tag("tag-A2", "Atag name 2", 1000)))),
            ),
            sourceName = "3hentai", sectionIcon = app.echo.designsystem.icon.EchoIcons.MenuBook, profileInitial = "P", contentPadding = PaddingValues(),
            onSearch = {}, onSwitchSource = {}, onProfile = {}, onSection = {}, onQuery = {}, onSort = {}, onRetry = {}, onTag = {},
        )
    }
}
