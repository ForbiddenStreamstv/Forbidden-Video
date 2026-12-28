package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.catalogTypeKey
import com.nuvio.tv.domain.model.catalogRowLegacyKey
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.stableKey
import kotlinx.coroutines.Job

internal fun HomeViewModel.catalogKey(addonId: String, type: String, catalogId: String): String {
    return catalogRowLegacyKey(addonId, type, catalogId)
}

internal fun HomeViewModel.buildHomeCatalogLoadSignature(addons: List<Addon>): String {
    val addonCatalogSignature = addons
        .flatMap { addon ->
            addon.catalogs.map { catalog ->
                val extraSignature = catalog.extra.joinToString(";") { extra ->
                    listOf(
                        extra.name,
                        extra.isRequired.toString(),
                        extra.options.orEmpty().joinToString("|"),
                        extra.defaultValue.orEmpty(),
                        extra.optionsLimit?.toString().orEmpty()
                    ).joinToString(":")
                }
                listOf(
                    addon.id,
                    addon.baseUrl,
                    addon.version,
                    addon.configVersion?.toString().orEmpty(),
                    addon.manifestLanguage.orEmpty(),
                    addon.rawTypes.joinToString("|"),
                    addon.resources.joinToString("|") { resource ->
                        listOf(
                            resource.name,
                            resource.types.joinToString("/"),
                            resource.idPrefixes.orEmpty().joinToString("/")
                        ).joinToString(":")
                    },
                    addon.idPrefixes.joinToString("|"),
                    catalog.apiType,
                    catalog.id,
                    catalog.name,
                    catalog.showInHome.toString(),
                    catalog.hasExplicitShowInHome.toString(),
                    catalog.pageSize?.toString().orEmpty(),
                    catalog.extraSupported.joinToString("|"),
                    catalog.extraRequired.joinToString("|"),
                    extraSignature
                ).joinToString("|")
            }
        }
        .sorted()
        .joinToString(separator = ",")
    val disabledSignature = disabledHomeCatalogKeys
        .asSequence()
        .sorted()
        .joinToString(separator = ",")
    return "$addonCatalogSignature::$disabledSignature"
}

internal fun HomeViewModel.registerCatalogLoadJob(job: Job) {
    synchronized(activeCatalogLoadJobs) {
        activeCatalogLoadJobs.add(job)
    }
    job.invokeOnCompletion {
        synchronized(activeCatalogLoadJobs) {
            activeCatalogLoadJobs.remove(job)
        }
    }
}

internal fun HomeViewModel.cancelInFlightCatalogLoads() {
    val jobsToCancel = synchronized(activeCatalogLoadJobs) {
        activeCatalogLoadJobs.toList().also { activeCatalogLoadJobs.clear() }
    }
    jobsToCancel.forEach { it.cancel() }
}

private fun HomeViewModel.reindexCatalogRow(
    key: String,
    previousRow: CatalogRow?,
    updatedRow: CatalogRow?
) {
    previousRow?.items?.forEach { item ->
        val keys = catalogItemKeyIndex[item.id] ?: return@forEach
        keys.remove(key)
        if (keys.isEmpty()) {
            catalogItemKeyIndex.remove(item.id)
        }
    }

    updatedRow?.items?.forEach { item ->
        catalogItemKeyIndex.getOrPut(item.id) { LinkedHashSet() }.add(key)
    }
}

internal fun HomeViewModel.hasAnyCatalogRows(): Boolean = synchronized(catalogStateLock) {
    catalogsMap.isNotEmpty()
}

internal fun HomeViewModel.isCatalogOrderEmpty(): Boolean = synchronized(catalogStateLock) {
    catalogOrder.isEmpty()
}

internal fun HomeViewModel.hasCatalogOrderEntries(): Boolean = synchronized(catalogStateLock) {
    catalogOrder.isNotEmpty()
}

internal fun HomeViewModel.readCatalogRow(key: String): CatalogRow? = synchronized(catalogStateLock) {
    catalogsMap[key]
}

internal fun HomeViewModel.replaceCatalogRow(key: String, row: CatalogRow) {
    synchronized(catalogStateLock) {
        val previousRow = catalogsMap[key]
        val previousById = previousRow?.items?.associateBy { it.id }
        val mergedItems = if (previousById != null) {
            row.items.map { newItem ->
                val prev = previousById[newItem.id]
                if (prev?.mdbListRatings != null && newItem.mdbListRatings == null) {
                    newItem.copy(
                        mdbListRatings = prev.mdbListRatings,
                        mdbListRatingOrder = prev.mdbListRatingOrder,
                        imdbRating = prev.mdbListRatings.imdb?.toFloat() ?: newItem.imdbRating
                    )
                } else newItem
            }
        } else row.items
        val mergedRow = if (mergedItems !== row.items) row.copy(items = mergedItems) else row
        catalogsMap.put(key, mergedRow)
        reindexCatalogRow(key, previousRow, mergedRow)
    }
}

internal inline fun HomeViewModel.updateCatalogRow(
    key: String,
    transform: (CatalogRow) -> CatalogRow
): CatalogRow? {
    return synchronized(catalogStateLock) {
        val currentRow = catalogsMap[key] ?: return@synchronized null
        val updatedRow = transform(currentRow)
        if (updatedRow != currentRow) {
            catalogsMap[key] = updatedRow
            reindexCatalogRow(key, currentRow, updatedRow)
        }
        updatedRow
    }
}

internal fun HomeViewModel.clearCatalogData() {
    synchronized(catalogStateLock) {
        catalogsMap.clear()
        catalogItemKeyIndex.clear()
        truncatedRowCache.clear()
        pendingLazyCatalogs.clear()
        placeholderDescriptors.clear()
    }
    lazyLoadRequestedKeys.clear()
}

internal fun HomeViewModel.snapshotCatalogKeys(): Set<String> = synchronized(catalogStateLock) {
    catalogsMap.keys.toSet()
}

internal fun HomeViewModel.snapshotCatalogState(): Pair<List<String>, Map<String, CatalogRow>> = synchronized(catalogStateLock) {
    catalogOrder.toList() to catalogsMap.toMap()
}

// A title can be in several rows with different data: prefer the row the user is on.
internal fun HomeViewModel.findCatalogItemById(itemId: String): MetaPreview? = synchronized(catalogStateLock) {
    val rows = catalogItemKeyIndex[itemId]?.toList().orEmpty().mapNotNull { catalogsMap[it] }
    val focusedRow = liveFocusedRowKey?.let { key -> rows.firstOrNull { it.stableKey() == key } }
    (listOfNotNull(focusedRow) + rows).firstNotNullOfOrNull { row ->
        row.items.firstOrNull { it.id == itemId }
    }
}

internal inline fun HomeViewModel.updateIndexedCatalogItem(
    itemId: String,
    transform: (MetaPreview) -> MetaPreview
): Boolean {
    return synchronized(catalogStateLock) {
        val rowKeys = catalogItemKeyIndex[itemId]?.toList().orEmpty()
        var changed = false

        rowKeys.forEach { key ->
            val row = catalogsMap[key] ?: return@forEach
            val itemIndex = row.items.indexOfFirst { it.id == itemId }
            if (itemIndex < 0) return@forEach

            val updatedItem = transform(row.items[itemIndex])
            if (updatedItem == row.items[itemIndex]) return@forEach

            val mutableItems = row.items.toMutableList()
            mutableItems[itemIndex] = updatedItem
            catalogsMap[key] = row.copy(items = mutableItems)
            truncatedRowCache.remove(key)
            changed = true
        }

        changed
    }
}

internal fun HomeViewModel.getTruncatedRowCacheEntry(key: String): HomeViewModel.TruncatedRowCacheEntry? = synchronized(catalogStateLock) {
    truncatedRowCache[key]
}

internal fun HomeViewModel.putTruncatedRowCacheEntry(key: String, entry: HomeViewModel.TruncatedRowCacheEntry) {
    synchronized(catalogStateLock) {
        truncatedRowCache[key] = entry
    }
}

internal fun HomeViewModel.removeTruncatedRowCacheEntry(key: String) {
    synchronized(catalogStateLock) {
        truncatedRowCache.remove(key)
    }
}

internal fun HomeViewModel.rebuildCatalogOrder(addons: List<Addon>) {
    val defaultOrder = buildDefaultCatalogOrder(addons)
    val collectionKeys = collectionsCache.map { "collection_${it.id}" }
    val allAvailable = (defaultOrder + collectionKeys).toSet()

    if (followAddonsOrderEnabled) {
        // In follow addons order mode, addon catalogs always stay in manifest order.
        // Collections are positioned based on their relative position in saved order.
        val savedValid = homeCatalogOrderKeys
            .asSequence()
            .filter { it in allAvailable }
            .distinct()
            .toList()

        val collectionKeysSet = collectionKeys.toSet()

        if (savedValid.isNotEmpty()) {
            val result = mutableListOf<String>()
            var addonPointer = 0

            for (savedKey in savedValid) {
                if (savedKey in collectionKeysSet) {
                    result.add(savedKey)
                } else {
                    // Addon catalog - advance manifest pointer to include all up to this one
                    val targetIdx = defaultOrder.indexOf(savedKey)
                    if (targetIdx >= 0) {
                        while (addonPointer <= targetIdx) {
                            val ak = defaultOrder[addonPointer]
                            if (ak !in result) {
                                result.add(ak)
                            }
                            addonPointer++
                        }
                    }
                }
            }
            // Append remaining addon keys
            while (addonPointer < defaultOrder.size) {
                val ak = defaultOrder[addonPointer]
                if (ak !in result) {
                    result.add(ak)
                }
                addonPointer++
            }
            // Append any collections not in saved order
            for (ck in collectionKeys) {
                if (ck !in result) {
                    result.add(ck)
                }
            }

            // Normalize: push collections that ended up mid-addon-block to the block boundary
            val addonKeyToOwner = buildAddonKeyOwnerMap(addons)
            val normalized = normalizeCollectionBoundaries(result, addonKeyToOwner)

            synchronized(catalogStateLock) {
                catalogOrder.clear()
                catalogOrder.addAll(normalized)
            }
        } else {
            // No saved order - manifest order + collections at end
            synchronized(catalogStateLock) {
                catalogOrder.clear()
                catalogOrder.addAll(defaultOrder + collectionKeys)
            }
        }
    } else {
        val savedValid = homeCatalogOrderKeys
            .asSequence()
            .filter { it in allAvailable }
            .distinct()
            .toList()

        val savedSet = savedValid.toSet()
        val unsavedCatalogs = defaultOrder.filterNot { it in savedSet }
        val unsavedCollections = collectionKeys.filterNot { it in savedSet }
        val mergedOrder = savedValid + unsavedCatalogs + unsavedCollections

        synchronized(catalogStateLock) {
            catalogOrder.clear()
            catalogOrder.addAll(mergedOrder)
        }
    }
    // Forbidden Video: the website's "Top 20 this week" rows always come first on Home,
    // movies then shows, whatever order the other rows are in.
    synchronized(catalogStateLock) {
        // Then the streaming services in a fixed order (movies, then shows), the same on every account.
        val week = catalogOrder
            .filter {
                it.contains("fv-week-") || it.contains("fv-friends-") || FORBIDDEN_SERVICE_ORDER.any { s -> it.contains("_fv-${s}-") } ||
                    com.nuvio.tv.data.repository.SiteRowLayout.rankOf(it) != null
            }
            .sortedBy { forbiddenFixedRowRank(it) }
        if (week.isNotEmpty()) {
            catalogOrder.removeAll(week.toSet())
            catalogOrder.addAll(0, week)
        }
    }
}

private fun HomeViewModel.buildDefaultCatalogOrder(addons: List<Addon>): List<String> {
    val orderedKeys = mutableListOf<String>()
    addons.forEach { addon ->
        addon.catalogs
            .filterNot {
                !it.shouldShowOnHome() || isCatalogDisabled(
                    addonBaseUrl = addon.baseUrl,
                    addonId = addon.id,
                    type = it.apiType,
                    catalogId = it.id,
                    catalogName = it.name
                )
            }
            .forEach { catalog ->
                val key = catalogKey(
                    addonId = addon.id,
                    type = catalog.apiType,
                    catalogId = catalog.id
                )
                if (key !in orderedKeys) {
                    orderedKeys.add(key)
                }
            }
    }
    return orderedKeys
}

internal fun HomeViewModel.isCatalogDisabled(
    addonBaseUrl: String,
    addonId: String,
    type: String,
    catalogId: String,
    catalogName: String
): Boolean {
    // Forbidden Video: kids profiles show only the website's kids rows (fvk-*: pre-built, age-rated);
    // grown-up profiles never see those, and the website's streaming catalogs only feed the
    // previews on top of Home, never Home rows (see effectiveHeroKeys) - except the two
    // "Top 20 this week" rows (fv-week-*), which open Home.
    val site = com.nuvio.tv.data.repository.KidsSiteCatalogs.isSiteCatalog(addonBaseUrl)
    if (profileManager.activeProfile?.kidsAge != null) return !(site && catalogId.startsWith("fvk-"))
    // (Friends' recommendations live on the Friends page, not Home.)
    // Grown-ups: the Top 20 rows and the premium streaming services (Netflix, HBO Max, …) are Home rows.
    // The owner picks these rows and their order at forbiddentv.com/owner/catalogs (SiteRowLayout);
    // until that list has loaded once, the built-in rule applies.
    if (site) {
        com.nuvio.tv.data.repository.SiteRowLayout.order?.let { return catalogId !in it }
        return !(catalogId.startsWith("fv-week-") || FORBIDDEN_SERVICE_ROW.matches(catalogId))
    }
    // Debrid-account rows (Premiumize, TorBox — e.g. Torrentio's "your downloads" catalogs) never show on Home.
    if (listOf(addonId, catalogId, catalogName).any { f -> listOf("premiumize", "torbox").any { f.contains(it, ignoreCase = true) } }) {
        return true
    }
    if (disableCatalogKey(addonBaseUrl, type, catalogId, catalogName) in disabledHomeCatalogKeys) {
        return true
    }
    // Backward compatibility with previously stored keys.
    return catalogKey(addonId, type, catalogId) in disabledHomeCatalogKeys
}

internal fun HomeViewModel.disableCatalogKey(
    addonBaseUrl: String,
    type: String,
    catalogId: String,
    catalogName: String
): String {
    return "${addonBaseUrl}_${catalogTypeKey(type)}_${catalogId}_${catalogName}"
}

internal fun CatalogDescriptor.shouldShowOnHome(): Boolean {
    if (isSearchOnlyCatalog()) return false
    return !hasExplicitShowInHome || showInHome
}

internal fun MetaPreview.hasHeroArtwork(): Boolean {
    return !background.isNullOrBlank()
}

internal fun HomeViewModel.extractYear(releaseInfo: String?): String? {
    if (releaseInfo.isNullOrBlank()) return null
    return Regex("\\b(19|20)\\d{2}\\b").find(releaseInfo)?.value
}

private fun buildAddonKeyOwnerMap(addons: List<Addon>): Map<String, String> {
    val map = mutableMapOf<String, String>()
    addons.forEach { addon ->
        addon.catalogs.forEach { catalog ->
            val key = catalogRowLegacyKey(addon.id, catalog.apiType, catalog.id)
            map[key] = addon.id
        }
    }
    return map
}

private fun normalizeCollectionBoundaries(
    order: List<String>,
    addonKeyToOwner: Map<String, String>
): List<String> {
    val result = order.toMutableList()
    var changed = true
    while (changed) {
        changed = false
        var i = 0
        while (i < result.size) {
            val key = result[i]
            if (!key.startsWith("collection_")) {
                i++
                continue
            }
            val prevOwner = findOwnerBefore(result, i, addonKeyToOwner)
            val nextOwner = findOwnerAfter(result, i, addonKeyToOwner)
            if (prevOwner != null && nextOwner != null && prevOwner == nextOwner) {
                // Collection is mid-block, push to end of this addon block
                result.removeAt(i)
                var insertPos = i
                while (insertPos < result.size &&
                    !result[insertPos].startsWith("collection_") &&
                    addonKeyToOwner[result[insertPos]] == prevOwner
                ) {
                    insertPos++
                }
                result.add(insertPos, key)
                if (insertPos != i) changed = true
                i++
            } else {
                i++
            }
        }
    }
    return result
}

private fun findOwnerBefore(order: List<String>, index: Int, owners: Map<String, String>): String? {
    for (j in index - 1 downTo 0) {
        if (!order[j].startsWith("collection_")) return owners[order[j]]
    }
    return null
}

private fun findOwnerAfter(order: List<String>, index: Int, owners: Map<String, String>): String? {
    for (j in index + 1 until order.size) {
        if (!order[j].startsWith("collection_")) return owners[order[j]]
    }
    return null
}

/**
 * Forbidden Video: the previews on top of Home come from the website's streaming catalogs
 * whenever they're installed; otherwise from the catalogs picked in Layout settings.
 */
internal fun effectiveHeroKeys(addons: List<Addon>, selected: List<String>, kids: Boolean = false): List<String> {
    // Kids: the Popular kids rows. Everyone else: the streaming-service catalogs.
    val site = addons
        .filter { com.nuvio.tv.data.repository.KidsSiteCatalogs.isSiteCatalog(it.baseUrl) }
        .flatMap { addon ->
            addon.catalogs
                .filter { (it.apiType == "movie" || it.apiType == "series") && !it.isSearchOnlyCatalog() }
                .filter { if (kids) it.id.startsWith("fvk-popular-") else !it.id.startsWith("fvk-") && !it.id.startsWith("fv-week-") && !it.id.startsWith("fv-friends-") && !it.id.startsWith("fv-networks-") && !it.id.startsWith("fvnet-") }
                .map { catalog -> catalogRowLegacyKey(addon.id, catalog.apiType, catalog.id) }
        }
    // Speed: grown-ups' previews come from 4 lists that are already Home rows (the first ones in the
    // owner's order). Before, every website list (30+, up to 300 titles each) was loaded just for the previews.
    if (!kids) {
        val order = com.nuvio.tv.data.repository.SiteRowLayout.order
        if (order != null) {
            val onHome = site.filter { key -> order.any { id -> key.endsWith("_$id") } }
                .sortedBy { key -> order.indexOfFirst { id -> key.endsWith("_$id") } }
                .take(4)
            if (onHome.isNotEmpty()) return onHome
        }
    }
    return site.ifEmpty { selected }
}

/** Forbidden Video: the website's premium streaming-service catalogs, shown as Home rows for grown-ups. */
private val FORBIDDEN_SERVICE_ROW =
    Regex("^fv-(netflix|netflixkids|disney|prime|max|hulu|paramount|appletv|peacock)-(movie|series)$")

private val FORBIDDEN_SERVICE_ORDER =
    listOf("netflix", "netflixkids", "max", "disney", "prime", "hulu", "paramount", "appletv", "peacock")

/** Fixed Home order on every account: Top 20 movies, Top 20 shows, then each service (movies, shows). */
private fun forbiddenFixedRowRank(key: String): Int {
    if (key.contains("fv-friends-")) return 0
    // The owner's order from the website, when it has loaded.
    com.nuvio.tv.data.repository.SiteRowLayout.rankOf(key)?.let { return 10 + it }
    if (com.nuvio.tv.data.repository.SiteRowLayout.order != null) return 1000
    if (key.contains("fv-week-movie")) return 1
    if (key.contains("fv-week-series")) return 2
    val i = FORBIDDEN_SERVICE_ORDER.indexOfFirst { key.contains("_fv-${it}-") }
    if (i < 0) return 1000
    return 10 + i * 2 + if (key.endsWith("-series") || key.contains("-series_")) 1 else 0
}
