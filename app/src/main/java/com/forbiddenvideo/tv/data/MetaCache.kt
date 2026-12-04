package com.forbiddenvideo.tv.data

import kotlinx.coroutines.flow.first
import java.util.concurrent.ConcurrentHashMap

/**
 * Full metadata (backdrop, logo, genres, description) for titles that catalogs only list briefly.
 * Used by the home hero, the expanding cards and Continue Watching. Kept in memory for the session.
 */
class MetaCache(private val addons: AddonRepository) {
    private val cache = ConcurrentHashMap<String, Meta>()

    fun peek(id: String): Meta? = cache[id]

    suspend fun full(meta: Meta): Meta {
        cache[meta.id]?.let { return it }
        val fetched = runCatching { addons.fetchMeta(addons.enabled.first(), meta.type, meta.id) }.getOrNull()
        // Keep anything the catalog had that the meta response lacks.
        val merged = fetched?.copy(
            poster = fetched.poster ?: meta.poster,
            background = fetched.background ?: meta.background,
            logo = fetched.logo ?: meta.logo,
            imdbRating = fetched.imdbRating ?: meta.imdbRating,
        ) ?: meta
        cache[meta.id] = merged
        return merged
    }
}
