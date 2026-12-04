package app.echo.android.feature.shared

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import app.echo.android.R
import app.echo.android.feature.asmr.search.Label
import app.echo.designsystem.component.m3e.EchoIconButton
import app.echo.designsystem.component.m3e.SegmentedList
import app.echo.designsystem.component.m3e.SegmentedListItem
import app.echo.designsystem.icon.EchoIcons

/** "Recent" under an empty search field (as 2.2): tap one to search it again, or remove it. */
@Composable
fun RecentSearches(recent: List<String>, bottom: Dp, onPick: (String) -> Unit, onRemove: (String) -> Unit, modifier: Modifier = Modifier) {
    val keyboard = LocalSoftwareKeyboardController.current
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = bottom)) {
        item { Label(stringResource(R.string.search_recent)) }
        item {
            SegmentedList {
                recent.forEach { q ->
                    item {
                        SegmentedListItem(
                            headline = q,
                            onClick = { keyboard?.hide(); onPick(q) },
                            leading = { Icon(painterResource(EchoIcons.History), null) },
                            trailing = { EchoIconButton(EchoIcons.Close, stringResource(R.string.search_remove, q), { onRemove(q) }) },
                        )
                    }
                }
            }
        }
    }
}
