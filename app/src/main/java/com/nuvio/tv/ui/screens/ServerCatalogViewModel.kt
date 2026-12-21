package com.nuvio.tv.ui.screens

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.data.mediaserver.ServerCatalog
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.mergeCatalogPage
import com.nuvio.tv.domain.model.nextCatalogSkip
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class ServerCatalogViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val serverCatalog: ServerCatalog,
    private val catalogRepository: com.nuvio.tv.domain.repository.CatalogRepository
) : ViewModel() {
    private val collection = ServerItemRef.parse(savedStateHandle.get<String>("itemId"))
    private val connectionId = savedStateHandle.get<String>("addonId")?.let(ServerCatalog::connectionIdFromAddonId)
    private var catalogId = savedStateHandle.get<String>("catalogId")
    // Forbidden Video: a Popular Networks page (website catalog fvnet-<service>[-movie|-series]).
    private val siteNetwork = catalogId?.startsWith("fvnet-") == true
    private val _networkType = MutableStateFlow(
        catalogId?.let { Regex("^fvnet-[a-z]+-(movie|series)$").find(it)?.groupValues?.get(1) }
    )
    /** "movie" / "series" on a network page (Movies / TV Shows switch under the title); null elsewhere. */
    val networkType: StateFlow<String?> = _networkType.asStateFlow()
    private var loadJob: kotlinx.coroutines.Job? = null

    fun switchNetworkType(type: String) {
        val current = _networkType.value ?: return
        if (type == current) return
        val key = catalogId?.removePrefix("fvnet-")?.substringBeforeLast('-') ?: return
        catalogId = "fvnet-$key-$type"
        _networkType.value = type
        _row.value = null
        _failed.value = false
        loadFirst()
    }
    private val _row = MutableStateFlow<CatalogRow?>(null)
    private val _failed = MutableStateFlow(false)
    val row: StateFlow<CatalogRow?> = _row.asStateFlow()
    val failed: StateFlow<Boolean> = _failed.asStateFlow()

    init {
        loadFirst()
    }

    private fun loadFirst() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _row.value = loadOrNull {
                when {
                    siteNetwork -> siteNetworkPage(0)
                    collection != null -> serverCatalog.collectionRow(collection)
                    connectionId != null && catalogId != null -> serverCatalog.row(connectionId, catalogId!!)
                    else -> null
                }
            }
            _failed.value = _row.value == null
        }
    }

    fun loadMore() {
        val current = _row.value ?: return
        if (current.isLoading || !current.hasMore) return
        _row.value = current.copy(isLoading = true)
        viewModelScope.launch {
            val page = loadOrNull {
                if (siteNetwork) siteNetworkPage(current.nextCatalogSkip()) else serverCatalog.page(current, current.nextCatalogSkip())
            }
            _row.update { row ->
                row ?: return@update null
                page?.let(row::mergeCatalogPage)?.copy(isLoading = false) ?: row.copy(isLoading = false, hasMore = false)
            }
        }
    }

    private suspend fun siteNetworkPage(skip: Int): CatalogRow? {
        val base = com.nuvio.tv.data.repository.KidsSiteCatalogs.siteCatalogsBaseUrl() ?: return null
        val raw = catalogId ?: return null
        // "fvnet-netflix-series" → the website's fv-netflix-series list; plain "fvnet-netflix" → both mixed.
        val typed = Regex("^fvnet-([a-z]+)-(movie|series)$").find(raw)
        val key = typed?.groupValues?.get(1) ?: raw.removePrefix("fvnet-")
        val type = typed?.groupValues?.get(2) ?: "movie"
        val id = if (typed != null) "fv-$key-$type" else raw
        val network = NETWORK_NAMES[key] ?: "Network"
        val name = when {
            typed == null -> network
            type == "series" -> "$network TV Shows"
            else -> "$network Movies"
        }
        val result = catalogRepository.getCatalog(
            addonBaseUrl = base,
            addonId = "com.forbiddenvideo.streaming",
            addonName = "Streaming Services",
            catalogId = id,
            catalogName = name,
            type = type,
            skip = skip,
            skipStep = 100,
            supportsSkip = true
        ).first { it !is com.nuvio.tv.core.network.NetworkResult.Loading }
        return (result as? com.nuvio.tv.core.network.NetworkResult.Success)?.data
    }

    private companion object {
        val NETWORK_NAMES = mapOf(
            "netflix" to "Netflix", "prime" to "Prime Video", "appletv" to "Apple TV+", "disney" to "Disney+",
            "hulu" to "Hulu", "max" to "HBO Max", "paramount" to "Paramount+", "peacock" to "Peacock"
        )
    }

    private suspend fun loadOrNull(block: suspend () -> CatalogRow?): CatalogRow? =
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
}
