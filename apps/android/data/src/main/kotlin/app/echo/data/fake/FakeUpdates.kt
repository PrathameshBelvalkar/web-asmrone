package app.echo.data.fake

import app.echo.data.model.AppRelease
import app.echo.data.model.UpdateFeed
import app.echo.data.repository.UpdateRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The fake catalogue's update feed (previews, UI tests): the installed version and the one offered, with the Figma
 * release notes. The real app reads GitHub releases (UpdateRepository).
 */
object FakeUpdates {
    val installed = AppRelease("0.1.6", 18.1f, "Nov 16")
    val available: AppRelease? = AppRelease(
        "0.1.7", 18.4f, "Nov 20",
        listOf(
            "Lyrics: karaoke highlight and EN / JP toggle",
            "Manga reader: two-page spreads in landscape",
            "Faster search suggestions",
        ),
    )
    /** Newest first, the installed one included. */
    val history = listOf(installed, AppRelease("0.1.5", 17.9f, "Nov 9"), AppRelease("0.1.4", 17.6f, "Nov 2"))

    val feed: UpdateFeed get() = UpdateFeed(installed, available, history)
}

/** The fake catalogue's updates: always offers [FakeUpdates.available]; checking changes nothing. */
class FakeUpdateRepository : UpdateRepository {
    override val feed: StateFlow<UpdateFeed> = MutableStateFlow(FakeUpdates.feed)
    override suspend fun check() = Unit
}
