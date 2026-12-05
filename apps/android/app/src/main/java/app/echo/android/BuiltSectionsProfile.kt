package app.echo.android

import app.echo.data.model.CatalogMode
import app.echo.data.model.Profile
import app.echo.data.repository.ProfileRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The profile as the screens see it. With the real catalogue only [CatalogMode.BUILT] sections are there: the switcher,
 * onboarding, Library, History and Settings follow `visibleSections`. What the user chose stays stored.
 */
class BuiltSectionsProfile(private val stored: ProfileRepository, mode: Flow<CatalogMode>) : ProfileRepository {
    override val profile: Flow<Profile> = combine(stored.profile, mode) { p, m ->
        if (m == CatalogMode.FAKE) p else p.copy(enabledSections = p.enabledSections.intersect(CatalogMode.BUILT).ifEmpty { CatalogMode.BUILT })
    }.distinctUntilChanged()

    /** [transform] gets the stored profile, so hidden choices are kept. */
    override suspend fun update(transform: Profile.() -> Profile) = stored.update(transform)
    override suspend fun clear() = stored.clear()
}
