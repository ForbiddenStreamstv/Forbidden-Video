package com.nuvio.tv.data.repository

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.profile.KidsContentFilter
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.EpisodeScheduleResult
import com.nuvio.tv.domain.repository.MetaRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Forbidden Video: blocks title pages above a kids profile's age, however the title was reached
 * (catalog, search, recommendations, links).
 */
@Singleton
class KidsFilteringMetaRepository @Inject constructor(
    private val inner: MetaRepositoryImpl,
    private val kids: KidsContentFilter,
) : MetaRepository {

    private fun Flow<NetworkResult<Meta>>.guarded(id: String): Flow<NetworkResult<Meta>> = map { result ->
        if (result is NetworkResult.Success && kids.activeKidsProfile != null &&
            !kids.isAllowed(result.data.imdbId ?: id, result.data.ageRating)
        ) {
            NetworkResult.Error("This title isn't available on this kids profile.")
        } else {
            result
        }
    }

    override fun getMeta(addonBaseUrl: String, type: String, id: String) =
        inner.getMeta(addonBaseUrl, type, id).guarded(id)

    override fun getMetaFromAllAddons(type: String, id: String, sourceAddonBaseUrl: String?) =
        inner.getMetaFromAllAddons(type, id, sourceAddonBaseUrl).guarded(id)

    override fun getMetaFromPrimaryAddon(type: String, id: String) =
        inner.getMetaFromPrimaryAddon(type, id).guarded(id)

    override suspend fun getEpisodeSchedule(type: String, id: String): EpisodeScheduleResult =
        inner.getEpisodeSchedule(type, id)

    override fun getCachedMeta(type: String, id: String): Meta? = inner.getCachedMeta(type, id)

    override fun clearCache() = inner.clearCache()
}
