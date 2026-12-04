package com.nuvio.tv.core.profile

import android.content.Context
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.UserProfile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Forbidden Video kids profiles: hides titles rated above the child's age.
 *
 *  Child's age | Allowed movie ratings | Allowed TV ratings
 *  under 7     | G                     | TV-Y, TV-G
 *  7 – 12      | + PG                  | + TV-Y7, TV-Y7-FV, TV-PG
 *  13 – 16     | + PG-13               | + TV-14
 *  17+         | everything            | everything
 *
 * Ratings come from the addon when it sends one, otherwise from IMDb through OMDb (built-in key),
 * cached on the TV for 30 days. When no rating can be found, family/kids genres are let through
 * (never horror, thriller, crime or war); anything else without a rating stays hidden.
 */
@Singleton
class KidsContentFilter @Inject constructor(
    @ApplicationContext context: Context,
    private val profileManager: ProfileManager,
) {
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    private val memory = ConcurrentHashMap<String, String>()
    private val disk = context.getSharedPreferences("forbidden_kids_ratings", Context.MODE_PRIVATE)
    private val limit = Semaphore(6)

    val activeKidsProfile: UserProfile? get() = profileManager.activeProfile?.takeIf { it.isKids }

    suspend fun filter(items: List<MetaPreview>): List<MetaPreview> {
        val kid = activeKidsProfile ?: return items
        val maxTier = maxTierForAge(kid.kidsAge ?: return items)
        return coroutineScope {
            items.map { item ->
                async {
                    val rating = ratingFor(item)
                    item.takeIf {
                        if (rank(rating) == UNKNOWN) allowedByGenre(item.genres, maxTier)
                        else isAllowed(rating, maxTier)
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    /** True when the active profile may open this title (adults: always). */
    suspend fun isAllowed(imdbOrId: String, knownRating: String?): Boolean {
        val kid = activeKidsProfile ?: return true
        val rating = knownRating?.takeIf { it.isNotBlank() } ?: lookup(imdbOrId)
        return isAllowed(rating, maxTierForAge(kid.kidsAge ?: return true))
    }

    private suspend fun ratingFor(item: MetaPreview): String? =
        item.ageRating?.takeIf { rank(it) != UNKNOWN } ?: lookup(item.imdbId ?: item.id)

    private suspend fun lookup(rawId: String): String? {
        val id = rawId.substringBefore(':').takeIf { it.startsWith("tt") } ?: return null
        memory[id]?.let { return it.ifBlank { null } }
        val saved = disk.getString(id, null)
        if (saved != null && System.currentTimeMillis() - disk.getLong("$id#t", 0) < 30L * 24 * 3600 * 1000) {
            memory[id] = saved; return saved.ifBlank { null }
        }
        val key = BuildConfig.OMDB_API_KEY
        if (key.isBlank()) return null
        val rated = limit.withPermit {
            withContext(Dispatchers.IO) {
                runCatching {
                    http.newCall(Request.Builder().url("https://www.omdbapi.com/?i=$id&apikey=$key").build()).execute().use { r ->
                        val o = JSONObject(r.body?.string().orEmpty())
                        if (o.optString("Response") == "True") o.optString("Rated").takeUnless { it == "N/A" }.orEmpty() else null
                    }
                }.getOrNull()
            }
        } ?: return null
        memory[id] = rated
        disk.edit().putString(id, rated).putLong("$id#t", System.currentTimeMillis()).apply()
        return rated.ifBlank { null }
    }

    companion object {
        const val UNKNOWN = 99

        fun rank(rated: String?): Int {
            val r = rated?.trim()?.uppercase()?.replace(' ', '-') ?: return UNKNOWN
            return when (r) {
                "G", "TV-Y", "TV-G", "U", "E", "0", "0+", "ALL" -> 0
                "PG", "TV-Y7", "TV-Y7-FV", "TV-PG", "GP", "APPROVED", "PASSED", "7", "7+" -> 1
                "PG-13", "TV-14", "M", "12", "12A", "12+", "13", "13+" -> 2
                "R", "NC-17", "TV-MA", "X", "15", "16", "16+", "18", "18+" -> 3
                else -> UNKNOWN
            }
        }

        fun maxTierForAge(age: Int): Int = when {
            age < 7 -> 0
            age < 13 -> 1
            age < 17 -> 2
            else -> 3
        }

        fun isAllowed(rated: String?, maxTier: Int): Boolean {
            val r = rank(rated)
            return r != UNKNOWN && r <= maxTier
        }

        private val familyGenres = setOf("family", "kids", "children", "children's")
        private val blockedGenres = setOf("horror", "thriller", "crime", "war", "mystery", "adult")

        /** Fallback for titles with no rating anywhere. */
        fun allowedByGenre(genres: List<String>, maxTier: Int): Boolean {
            val g = genres.map { it.trim().lowercase() }
            if (g.any { it in blockedGenres }) return false
            if (g.any { it in familyGenres }) return true
            // Unrated animation is fine for older kids, not for the youngest.
            return maxTier >= 1 && g.any { it == "animation" }
        }

        fun describe(age: Int): String = when (maxTierForAge(age)) {
            0 -> "G, TV-Y and TV-G"
            1 -> "up to PG and TV-PG"
            2 -> "up to PG-13 and TV-14"
            else -> "all ratings"
        }

        /** Ages offered in the profile menu. Null = adult profile. */
        val AgeChoices: List<Int?> = listOf(null, 4, 6, 8, 10, 12, 14, 16)
    }
}
