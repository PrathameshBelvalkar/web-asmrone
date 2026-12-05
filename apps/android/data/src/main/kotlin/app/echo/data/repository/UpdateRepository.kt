package app.echo.data.repository

import app.echo.data.model.UpdateFeed
import kotlinx.coroutines.flow.StateFlow

/** The app's versions: what is installed and what GitHub offers on the chosen channel (S.11, S.13, S.14). */
interface UpdateRepository {
    val feed: StateFlow<UpdateFeed>

    /** Asks GitHub now. Failures land in [UpdateFeed.error]; the last good answer stays. */
    suspend fun check()
}
