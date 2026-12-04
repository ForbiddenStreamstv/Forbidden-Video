package com.nuvio.tv.data.repository

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.poster.CustomPosterScreen
import com.nuvio.tv.core.profile.KidsContentFilter
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.repository.CatalogRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Forbidden Video: wraps Nuvio's catalog repository so every catalog row and search result
 * (they all load through here) is filtered by age when a kids profile is active.
 */
@Singleton
class KidsFilteringCatalogRepository @Inject constructor(
    private val inner: CatalogRepositoryImpl,
    private val kids: KidsContentFilter,
) : CatalogRepository {

    override fun getCatalog(
        addonBaseUrl: String,
        addonId: String,
        addonName: String,
        catalogId: String,
        catalogName: String,
        type: String,
        skip: Int,
        skipStep: Int,
        extraArgs: Map<String, String>,
        supportsSkip: Boolean,
        posterScreen: CustomPosterScreen,
    ): Flow<NetworkResult<CatalogRow>> =
        inner.getCatalog(addonBaseUrl, addonId, addonName, catalogId, catalogName, type, skip, skipStep, extraArgs, supportsSkip, posterScreen)
            .map { result ->
                if (result is NetworkResult.Success && kids.activeKidsProfile != null) {
                    NetworkResult.Success(result.data.copy(items = kids.filter(result.data.items)))
                } else {
                    result
                }
            }
}
