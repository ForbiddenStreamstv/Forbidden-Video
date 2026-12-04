package com.forbiddenvideo.tv.data

import android.content.Context
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.OkHttpClient

data class CatalogRow(val addon: InstalledAddon, val def: CatalogDef) {
    val key: String get() = "${addon.manifest.id}/${def.type}/${def.id}"
    val title: String
        get() = "${def.name ?: def.id} · ${def.type.replaceFirstChar { it.uppercase() }}"
}

data class StreamResult(val addon: InstalledAddon, val stream: Stream)

/**
 * Installs, stores and queries user addons.
 * Any addon that speaks the Stremio addon protocol works (manifest.json + catalog/meta/stream resources).
 */
class AddonRepository(context: Context, private val http: OkHttpClient) {

    private val pref = JsonPref(context.dataStore, "installed_addons", ListSerializer(InstalledAddon.serializer())) { emptyList() }

    val all: Flow<List<InstalledAddon>> = pref.flow
    val enabled: Flow<List<InstalledAddon>> = pref.flow.map { list -> list.filter { it.enabled } }

    /** First launch: install Cinemeta so the home screen has catalogs and metadata. */
    suspend fun ensureDefaults() {
        if (!pref.isSet()) {
            runCatching { install(DEFAULT_METADATA_ADDON) }
        }
    }

    suspend fun install(rawUrl: String): Result<InstalledAddon> = runCatching {
        var url = rawUrl.trim()
        if (url.startsWith("stremio://")) url = "https://" + url.removePrefix("stremio://")
        if (!url.startsWith("http")) url = "https://$url"
        if (!url.endsWith("/manifest.json")) url = url.trimEnd('/') + "/manifest.json"

        val manifest = AppJson.decodeFromString(AddonManifest.serializer(), http.getText(url))
        val addon = InstalledAddon(url, manifest)
        pref.update { list -> list.filterNot { it.transportUrl == url || it.manifest.id == manifest.id } + addon }
        addon
    }

    suspend fun remove(url: String) = pref.update { list -> list.filterNot { it.transportUrl == url } }

    suspend fun setEnabled(url: String, enabled: Boolean) =
        pref.update { list -> list.map { if (it.transportUrl == url) it.copy(enabled = enabled) else it } }

    /** Moves an addon up (-1) or down (+1). Order decides which addon answers metadata first and stream order. */
    suspend fun move(url: String, delta: Int) = pref.update { list ->
        val i = list.indexOfFirst { it.transportUrl == url }
        val j = i + delta
        if (i < 0 || j !in list.indices) list
        else list.toMutableList().apply { add(j, removeAt(i)) }
    }

    fun homeRows(addons: List<InstalledAddon>): List<CatalogRow> =
        addons.flatMap { a -> a.manifest.catalogs.filter { it.showOnHome }.map { CatalogRow(a, it) } }

    suspend fun fetchCatalog(row: CatalogRow, skip: Int = 0, genre: String? = null): List<Meta> {
        val extras = listOfNotNull(genre?.let { "genre=${encodeComponent(it)}" }, if (skip > 0) "skip=$skip" else null)
        val extra = if (extras.isEmpty()) "" else "/" + extras.joinToString("&")
        val url = "${row.addon.baseUrl}/catalog/${row.def.type}/${encodeComponent(row.def.id)}$extra.json"
        return AppJson.decodeFromString(CatalogResponse.serializer(), http.getText(url)).metas
    }

    suspend fun search(addons: List<InstalledAddon>, query: String): List<Meta> = coroutineScope {
        addons.flatMap { a -> a.manifest.catalogs.filter { it.supportsSearch }.map { a to it } }
            .map { (a, def) ->
                async {
                    withTimeoutOrNull(15_000) {
                        runCatching {
                            val url = "${a.baseUrl}/catalog/${def.type}/${encodeComponent(def.id)}/search=${encodeComponent(query)}.json"
                            AppJson.decodeFromString(CatalogResponse.serializer(), http.getText(url)).metas
                        }.getOrNull()
                    }.orEmpty()
                }
            }.awaitAll().flatten().distinctBy { it.id }
    }

    suspend fun fetchMeta(addons: List<InstalledAddon>, type: String, id: String): Meta? {
        for (a in addons.filter { it.supports("meta", type, id) }) {
            val meta = runCatching {
                val url = "${a.baseUrl}/meta/$type/${encodeComponent(id)}.json"
                AppJson.decodeFromString(MetaResponse.serializer(), http.getText(url)).meta
            }.getOrNull()
            if (meta != null) return meta
        }
        return null
    }

    /** Asks every addon that serves streams for this id at the same time. */
    suspend fun fetchStreams(addons: List<InstalledAddon>, type: String, id: String): List<StreamResult> = coroutineScope {
        addons.filter { it.supports("stream", type, id) }.map { a ->
            async {
                withTimeoutOrNull(20_000) {
                    runCatching {
                        val url = "${a.baseUrl}/stream/$type/${encodeComponent(id)}.json"
                        AppJson.decodeFromString(StreamResponse.serializer(), http.getText(url)).streams.map { StreamResult(a, it) }
                    }.getOrNull()
                }.orEmpty()
            }
        }.awaitAll().flatten()
    }

    /** Subtitles from every addon that offers them (e.g. OpenSubtitles), fetched in parallel. */
    suspend fun fetchSubtitles(addons: List<InstalledAddon>, type: String, id: String): List<AddonSubtitle> = coroutineScope {
        addons.filter { it.supports("subtitles", type, id) }.map { a ->
            async {
                withTimeoutOrNull(8_000) {
                    runCatching {
                        val url = "${a.baseUrl}/subtitles/$type/${encodeComponent(id)}.json"
                        AppJson.decodeFromString(SubtitlesResponse.serializer(), http.getText(url)).subtitles
                    }.getOrNull()
                }.orEmpty()
            }
        }.awaitAll().flatten().distinctBy { it.url }
    }

    companion object {
        const val DEFAULT_METADATA_ADDON = "https://v3-cinemeta.strem.io/manifest.json"
    }
}
