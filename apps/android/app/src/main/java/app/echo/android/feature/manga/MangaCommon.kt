package app.echo.android.feature.manga

import app.echo.data.model.ContinueItem
import app.echo.data.model.MangaRange
import app.echo.data.repository.MangaRepository
import app.echo.data.repository.map
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import androidx.compose.ui.unit.Dp
import app.echo.data.model.Gallery
import app.echo.designsystem.component.echo.CoverKeys
import app.echo.designsystem.component.echo.CoverSource
import app.echo.designsystem.component.echo.GalleryCard
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import app.echo.android.ui.ErrorState
import app.echo.android.ui.LoadingState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.echo.android.R
import app.echo.data.repository.ErrorKind
import app.echo.data.repository.Load
import app.echo.designsystem.component.echo.EmptyState
import app.echo.designsystem.component.echo.EmptyStateAction
import app.echo.designsystem.component.m3e.ButtonStyle
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.tokens.EchoSpacing

/** The language filter on 2.1 and 2.2. [code] is the language code the catalogue uses; null = all. */
enum class MangaLanguage(val code: String?, @StringRes val label: Int) {
    ALL(null, R.string.manga_all_languages),
    JAPANESE("JP", R.string.manga_lang_japanese),
    ENGLISH("EN", R.string.manga_lang_english),
    CHINESE("ZH", R.string.manga_lang_chinese),
    ;

    fun matches(language: String) = code == null || code == language
}

/**
 * Loading, empty and error states for a [Load] (Figma 0.4 and the Manga screens). Content draws nothing here: the
 * screen draws it. Works inside a grid as an item with a full span.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LoadFallback(load: Load<*>, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    // The shared states (app/ui/LoadContent.kt): same copy and Try again everywhere.
    when (load) {
        Load.Loading -> LoadingState(modifier.padding(top = EchoSpacing.xxl))
        Load.Empty -> EmptyState(
            EchoIcons.Search, stringResource(R.string.state_empty_title), stringResource(R.string.state_empty_body),
            modifier.padding(top = EchoSpacing.xxl),
        )
        is Load.Error -> ErrorState(load.kind, onRetry, modifier.padding(top = EchoSpacing.xxl))
        is Load.Content -> Unit
    }
}

/** The items of a loaded list, or nothing while it isn't loaded. */
fun <T> Load<List<T>>.itemsOrEmpty(): List<T> = (this as? Load.Content)?.value.orEmpty()

/** "1,204 galleries" style count for a number. */
fun formatCount(count: Int): String = "%,d".format(count)

/** Page numbers as rows of [columns] for a lazy list of thumbnails. */
fun pageRows(pageCount: Int, columns: Int): List<List<Int>> = (1..pageCount).chunked(columns)

/** "JP" → "Japanese", as the gallery meta line shows it. */
@Composable
fun languageName(code: String): String = when (code) {
    "JP" -> stringResource(R.string.manga_lang_japanese)
    "EN" -> stringResource(R.string.manga_lang_english)
    "ZH" -> stringResource(R.string.manga_lang_chinese)
    else -> code
}

/** A gallery's cover, with the other addresses to try. */
fun Gallery.cover(): Any? = cover(coverUrl, coverFallbacks)

/** A history item's cover, with the other addresses to try. */
fun ContinueItem.cover(): Any? = cover(coverUrl, coverFallbacks)

private fun cover(url: String?, fallbacks: List<String>): Any? = url?.let { if (fallbacks.isEmpty()) it else CoverSource(listOf(it) + fallbacks) }

/** A gallery in a grid or row. Lists don't say how many pages there are, and sometimes not the language. */
@Composable
fun MangaCard(gallery: Gallery, onClick: () -> Unit, modifier: Modifier = Modifier, width: Dp? = null) = GalleryCard(
    title = gallery.title, artist = gallery.artist, image = gallery.cover(), onClick = onClick, modifier = modifier,
    pages = gallery.pageCount.takeIf { it > 0 }, language = gallery.language.ifEmpty { null }, width = width,
    sharedKey = CoverKeys.gallery(gallery.id),
)

/** The gallery's page on 3hentai (2.5 Share / Open, 2.6 ⋮). */
fun galleryUrl(id: String): String = "https://3hentai.to/d/$id/"

/** A tag's or artist's list on 3hentai (2.4 Open). */
fun tagUrl(tagId: String): String = "https://3hentai.to/${tagId.substringBefore(':')}/${tagId.substringAfter(':')}/"

/** "More by …" (2.5, 2.10): the other galleries of a gallery's first artist, or of its group. */
fun MangaRepository.moreBy(load: Load<Gallery>): Flow<Load<List<Gallery>>> {
    val gallery = (load as? Load.Content)?.value
    val by = gallery?.artists?.firstOrNull() ?: gallery?.groups?.firstOrNull()
    return when {
        by != null -> byTag(by.id, MangaRange.NEW, 1).map { found -> found.map { page -> page.galleries.items.filter { it.id != gallery?.id }.take(MORE_BY) } }
        load is Load.Loading -> flowOf(Load.Loading)
        else -> flowOf(Load.Empty)
    }
}

private const val MORE_BY = 8
