package com.nuvio.tv.data.repository

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.poster.CustomPosterScreen
import com.nuvio.tv.core.profile.KidsContentFilter
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.repository.CatalogRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Forbidden Video: wraps Nuvio's catalog repository (every catalog row and search result loads
 * through here).
 *  - All profiles: age ratings (G, PG-13, TV-14 …) are attached so cards can show them.
 *  - Kids profiles: titles above the child's age are hidden, and more pages are loaded until the
 *    row has enough titles for that age, so kids rows stay full.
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
    ): Flow<NetworkResult<CatalogRow>> {
        // Our own website catalogs can do the age filtering themselves, so a kids profile gets
        // whole pages of titles for its age instead of a page that is mostly filtered away.
        val kidAge = kids.activeKidsProfile?.kidsAge?.let { com.nuvio.tv.core.profile.KidsContentFilter.maxTierForAge(it) }
        // Other addons' catalogs (Cinemeta and the like) are mostly grown-up titles, so a kids
        // profile gets the website's age-filtered popular / top-rated list in their place.
        val siteBase = KidsSiteCatalogs.siteCatalogsBaseUrl()
        val replaceWithSite = kidAge != null &&
            !isSiteCatalog(addonBaseUrl) &&
            siteBase != null &&
            (type == "movie" || type == "series") &&
            extraArgs.keys.none { it.equals("search", ignoreCase = true) }
        val baseUrl = if (replaceWithSite) siteBase!! else addonBaseUrl
        val id = if (replaceWithSite) KidsSiteCatalogs.kidsFallbackCatalogId(catalogId, catalogName, type) else catalogId
        val step = if (replaceWithSite) SITE_PAGE else skipStep
        val args = if (kidAge != null && (replaceWithSite || isSiteCatalog(addonBaseUrl))) {
            extraArgs + ("age" to kidAge.toString())
        } else extraArgs
        fun load(atSkip: Int) = inner.getCatalog(
            baseUrl, addonId, addonName, id, catalogName, type,
            atSkip, step, args, supportsSkip || replaceWithSite, posterScreen
        )

        if (kids.activeKidsProfile == null) {
            return load(skip).map { result ->
                if (result is NetworkResult.Success) {
                    NetworkResult.Success(result.data.copy(items = kids.attachRatings(result.data.items)))
                } else {
                    result
                }
            }
        }

        return flow {
            emit(NetworkResult.Loading)
            val first = load(skip).first { it !is NetworkResult.Loading }
            if (first !is NetworkResult.Success) {
                emit(first)
                return@flow
            }
            var page: CatalogRow = first.data
            val kept = LinkedHashMap<String, MetaPreview>()
            kids.filter(page.items).forEach { kept["${it.apiType}:${it.id}"] = it }
            var extraPages = 0
            while (
                kids.hasRatingSource &&
                kept.size < TARGET_PER_PAGE &&
                page.supportsSkip && page.hasMore && page.items.isNotEmpty() &&
                extraPages < MAX_EXTRA_PAGES
            ) {
                val nextSkip = if (page.nextSkip > 0) page.nextSkip else skip + (extraPages + 1) * step
                val next = load(nextSkip).first { it !is NetworkResult.Loading }
                if (next !is NetworkResult.Success || next.data.items.isEmpty()) break
                page = next.data
                kids.filter(page.items).forEach { kept.putIfAbsent("${it.apiType}:${it.id}", it) }
                extraPages++
            }
            // The row continues from where these extra pages stopped.
            // Kept under the catalog the row asked for, so the row still finds its next page.
            emit(NetworkResult.Success(page.copy(
                items = kept.values.toList(),
                addonBaseUrl = addonBaseUrl,
                catalogId = catalogId,
                extraArgs = extraArgs
            )))
        }
    }

    private fun isSiteCatalog(addonBaseUrl: String): Boolean = KidsSiteCatalogs.isSiteCatalog(addonBaseUrl)

    private companion object {
        const val TARGET_PER_PAGE = 15
        const val SITE_PAGE = 20
        const val MAX_EXTRA_PAGES = 3
    }
}
