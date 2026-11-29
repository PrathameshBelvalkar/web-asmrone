package app.echo.designsystem.component.echo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoPreviews
import app.echo.designsystem.preview.EchoThemesPreview
import app.echo.designsystem.theme.EchoShapes
import app.echo.designsystem.tokens.EchoSpacing
import coil3.compose.SubcomposeAsyncImage

/** An artist's round picture; a person on secondaryContainer when there is none, it's loading, or it can't be loaded. */
@Composable
fun ArtistImage(image: Any?, modifier: Modifier = Modifier) {
    val m = modifier.clip(EchoShapes.Full)
    if (image == null || image == "") {
        ArtistPlaceholder(m)
    } else {
        SubcomposeAsyncImage(
            model = image,
            contentDescription = null,
            modifier = m,
            contentScale = ContentScale.Crop,
            loading = { ArtistPlaceholder(Modifier.fillMaxSize()) },
            error = { ArtistPlaceholder(Modifier.fillMaxSize()) },
        )
    }
}

@Composable
private fun ArtistPlaceholder(modifier: Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
        Icon(
            painterResource(EchoIcons.PersonFilled), contentDescription = null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.fillMaxSize(ICON_PART),
        )
    }
}

private const val ICON_PART = 0.5f

@EchoPreviews
@Composable
private fun ArtistImagePreview() = EchoThemesPreview {
    Row(Modifier.padding(horizontal = EchoSpacing.screenMargin), horizontalArrangement = Arrangement.spacedBy(EchoSpacing.m)) {
        ArtistImage(null, Modifier.size(96.dp))
        ArtistImage(null, Modifier.size(48.dp))
    }
}
