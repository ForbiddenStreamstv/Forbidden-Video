package com.forbiddenvideo.tv.ui

import com.forbiddenvideo.tv.App
import com.forbiddenvideo.tv.data.ContentRating
import com.forbiddenvideo.tv.data.Meta
import com.forbiddenvideo.tv.data.Profile
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

private val lookupLimit = Semaphore(6)

/**
 * Removes titles a kids profile isn't allowed to see. Adult profiles get the list unchanged.
 * Each title's age certificate comes from IMDb (via OMDb) and is cached.
 */
suspend fun filterForProfile(metas: List<Meta>, profile: Profile?, omdbKey: String): List<Meta> {
    if (profile?.isKids != true) return metas
    return coroutineScope {
        metas.map { meta ->
            async {
                val rated = lookupLimit.withPermit { App.instance.ratings.lookup(meta.id, omdbKey)?.rated }
                meta.takeIf { ContentRating.isAllowed(profile, rated) }
            }
        }.awaitAll().filterNotNull()
    }
}

suspend fun isAllowedForProfile(id: String, knownRated: String?, profile: Profile?, omdbKey: String): Boolean {
    if (profile?.isKids != true) return true
    val rated = knownRated ?: App.instance.ratings.lookup(id, omdbKey)?.rated
    return ContentRating.isAllowed(profile, rated)
}
