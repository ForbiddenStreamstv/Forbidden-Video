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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Forbidden Video kids profiles: hides titles rated above the child's age.
 *
 *  Age group        | Allowed movie ratings | Allowed TV ratings
 *  Ages 0–4         | G                     | TV-Y
 *  Ages 4–6         | G                     | TV-Y, TV-G
 *  Ages 6–9         | G, PG                 | TV-Y, TV-G, TV-Y7
 *  Tweens (10–12)   | G, PG, PG-13          | TV-Y, TV-G, TV-Y7, TV-PG
 *
 * A profile's saved age is always treated as its group ([maxTierForAge]); the website's
 * catalogs (site/src/catalogs.js RATING_AGE) use the same table.
 *
 * Ratings come from the addon when it sends one, otherwise from IMDb through OMDb (built-in key),
 * cached on the TV for 30 days. Titles whose rating can't be found are hidden.
 */
@Singleton
class KidsContentFilter @Inject constructor(
    @ApplicationContext context: Context,
    private val profileManager: ProfileManager,
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .addInterceptor(com.nuvio.tv.core.fvaccount.SiteAuthInterceptor(context))
        .build()
    private val memory = ConcurrentHashMap<String, String>()
    private val disk = context.getSharedPreferences("forbidden_kids_ratings", Context.MODE_PRIVATE)
    private val limit = Semaphore(6)

    val activeKidsProfile: UserProfile? get() = profileManager.activeProfile?.takeIf { it.isKids }

    suspend fun filter(items: List<MetaPreview>): List<MetaPreview> {
        val kid = activeKidsProfile ?: return items
        val maxTier = maxTierForAge(kid.kidsAge ?: return items)
        // Look up every unknown rating for this row in as few website requests as possible,
        // within a time limit; anything still unknown is hidden now and looked up again later.
        kotlinx.coroutines.withTimeoutOrNull(BATCH_TIME_LIMIT_MS) { resolveRatings(items) }
        return items.filter { item ->
            val known = item.ageRating?.takeIf { rank(it) != UNKNOWN }
                ?: cachedRating(item.imdbId ?: item.id)?.ifBlank { null }
            // Strict: only titles whose rating is known and fits the age limit.
            isAllowed(known, maxTier)
        }
    }

    /** Fills the TV's rating cache for [items] using the website's batch endpoint. */
    private suspend fun resolveRatings(items: List<MetaPreview>) {
        val site = BuildConfig.ACCOUNT_SITE_URL.trimEnd('/')
        var pending = items
            .filter { it.ageRating.isNullOrBlank() || rank(it.ageRating) == UNKNOWN }
            .mapNotNull { item -> cacheKey(item.imdbId ?: item.id)?.let { it to item.apiType } }
            .filter { (id, _) -> cachedRating(id) == null }
            .distinctBy { it.first }
        if (pending.isEmpty()) return
        if (!site.startsWith("http")) {
            // No website: one by one (slower).
            coroutineScope { pending.map { (id, type) -> async { lookup(id, type) } }.awaitAll() }
            return
        }
        repeat(MAX_BATCH_ROUNDS) {
            if (pending.isEmpty()) return
            val body = JSONObject().put("items", org.json.JSONArray().apply {
                pending.take(60).forEach { (id, type) -> put(JSONObject().put("id", id).put("type", type)) }
            }).toString()
            val answered = withContext(Dispatchers.IO) {
                runCatching {
                    http.newCall(
                        Request.Builder().url("$site/api/ratings")
                            .post(body.toRequestBody(JSON_TYPE))
                            .build()
                    ).execute().use { r ->
                        if (!r.isSuccessful) return@use null
                        JSONObject(r.body?.string().orEmpty()).optJSONObject("ratings")
                    }
                }.getOrNull()
            } ?: return
            val now = System.currentTimeMillis()
            val editor = disk.edit()
            answered.keys().forEach { id ->
                val rating = answered.optString(id)
                memory[id] = rating
                editor.putString(id, rating).putLong("$id#t", now)
            }
            editor.apply()
            val before = pending.size
            pending = pending.filter { (id, _) -> !answered.has(id) }
            if (pending.size == before) return // the website couldn't answer any more right now
        }
    }

    /** True when the active profile may open this title (adults: always). */
    suspend fun isAllowed(imdbOrId: String, knownRating: String?): Boolean {
        val kid = activeKidsProfile ?: return true
        val rating = knownRating?.takeIf { it.isNotBlank() } ?: lookup(imdbOrId)
        return isAllowed(rating, maxTierForAge(kid.kidsAge ?: return true))
    }

    private suspend fun ratingFor(item: MetaPreview): String? =
        item.ageRating?.takeIf { rank(it) != UNKNOWN } ?: lookup(item.imdbId ?: item.id, item.apiType)

    private val background = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /**
     * Adds the age rating (G, PG-13, TV-14 …) to items that don't have one, so cards and
     * title pages can show it. Uses ratings already saved on the TV right away and looks up
     * the rest in the background, so rows never wait on it.
     */
    fun attachRatings(items: List<MetaPreview>): List<MetaPreview> {
        if (!hasRatingSource) return items
        val missing = ArrayList<MetaPreview>()
        val out = items.map { item ->
            if (!item.ageRating.isNullOrBlank()) return@map item
            val cached = cachedRating(item.imdbId ?: item.id)
            if (cached == null) { missing += item; item } else item.copy(ageRating = cached.ifBlank { null })
        }
        if (missing.isNotEmpty()) {
            background.launch { runCatching { resolveRatings(missing) } }
        }
        return out
    }

    /** Rating saved on the TV: null = never looked up, "" = looked up, none found. */
    private fun cachedRating(rawId: String): String? {
        val id = cacheKey(rawId) ?: return null
        memory[id]?.let { return it }
        val saved = disk.getString(id, null) ?: return null
        if (System.currentTimeMillis() - disk.getLong("$id#t", 0) > 30L * 24 * 3600 * 1000) return null
        memory[id] = saved
        return saved
    }

    val hasRatingSource: Boolean
        get() = BuildConfig.TMDB_API_KEY.isNotBlank() || BuildConfig.OMDB_API_KEY.isNotBlank()

    private fun cacheKey(rawId: String): String? {
        val raw = rawId.trim()
        return when {
            raw.startsWith("tt") -> raw.substringBefore(':')
            raw.startsWith("tmdb:") -> raw.substringBefore(':', raw) + ":" + raw.removePrefix("tmdb:").substringBefore(':')
            else -> null
        }
    }

    private suspend fun lookup(rawId: String, type: String? = null): String? {
        val id = cacheKey(rawId) ?: return null
        cachedRating(rawId)?.let { return it.ifBlank { null } }
        if (!hasRatingSource) return null
        val rated = limit.withPermit {
            withContext(Dispatchers.IO) {
                runCatching {
                    if (BuildConfig.TMDB_API_KEY.isNotBlank()) tmdbRating(id, type) else omdbRating(id)
                }.getOrNull()
            }
        } ?: return null
        memory[id] = rated
        disk.edit().putString(id, rated).putLong("$id#t", System.currentTimeMillis()).apply()
        return rated.ifBlank { null }
    }

    private fun getJson(url: String): JSONObject? =
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) null else JSONObject(r.body?.string().orEmpty())
        }

    /** US rating from IMDb data via OMDb. "" when OMDb has none. */
    private fun omdbRating(imdbId: String): String? {
        if (!imdbId.startsWith("tt")) return ""
        val o = getJson("https://www.omdbapi.com/?i=$imdbId&apikey=${BuildConfig.OMDB_API_KEY}") ?: return null
        return if (o.optString("Response") == "True") o.optString("Rated").takeUnless { it == "N/A" }.orEmpty() else ""
    }

    /** US certification from TMDB. "" when TMDB has none. */
    private fun tmdbRating(id: String, type: String?): String? {
        val key = BuildConfig.TMDB_API_KEY
        val base = BuildConfig.TMDB_BASE_URL.trimEnd('/')
        var isTv = type.equals("series", true) || type.equals("tv", true)
        val tmdbId: Int = if (id.startsWith("tmdb:")) {
            id.removePrefix("tmdb:").toIntOrNull() ?: return ""
        } else {
            val found = getJson("$base/find/$id?api_key=$key&external_source=imdb_id") ?: return null
            val movie = found.optJSONArray("movie_results")?.optJSONObject(0)
            val tv = found.optJSONArray("tv_results")?.optJSONObject(0)
            when {
                movie != null && !isTv -> movie.optInt("id")
                tv != null -> { isTv = true; tv.optInt("id") }
                movie != null -> { isTv = false; movie.optInt("id") }
                else -> return ""
            }
        }
        return if (isTv) {
            val list = getJson("$base/tv/$tmdbId/content_ratings?api_key=$key")?.optJSONArray("results") ?: return null
            (0 until list.length()).mapNotNull { list.optJSONObject(it) }
                .firstOrNull { it.optString("iso_3166_1") == "US" }
                ?.optString("rating").orEmpty()
        } else {
            val list = getJson("$base/movie/$tmdbId/release_dates?api_key=$key")?.optJSONArray("results") ?: return null
            val us = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
                .firstOrNull { it.optString("iso_3166_1") == "US" }
                ?.optJSONArray("release_dates") ?: return ""
            (0 until us.length()).mapNotNull { us.optJSONObject(it)?.optString("certification") }
                .firstOrNull { it.isNotBlank() }.orEmpty()
        }
    }

    companion object {
        private const val BATCH_TIME_LIMIT_MS = 12_000L
        private const val MAX_BATCH_ROUNDS = 4
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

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

        /**
         * Youngest age each rating is suitable for. A kids profile of age N sees a title only when
         * its rating's minimum age is N or less (e.g. TV-14 needs 14, PG-13 needs 13, TV-Y7 needs 7).
         */
        fun minimumAge(rated: String?): Int? {
            val r = rated?.trim()?.uppercase()?.replace(' ', '-') ?: return null
            return when (r) {
                "G", "TV-Y", "U", "E", "0", "0+", "ALL" -> 0
                "TV-G" -> 4
                "TV-Y7", "TV-Y7-FV", "7", "7+", "PG", "GP", "APPROVED", "PASSED" -> 6
                "TV-PG", "PG-13", "12", "12A", "12+", "13", "13+" -> 10
                "TV-14", "M" -> 14
                "15" -> 15
                "16", "16+" -> 16
                "R", "TV-MA" -> 17
                "NC-17", "X", "18", "18+" -> 18
                else -> null
            }
        }

        /** The age groups a kids profile can have: saved age -> label. */
        val AgeGroups: List<Pair<Int, String>> = listOf(
            3 to "Ages 0–4",
            5 to "Ages 4–6",
            8 to "Ages 6–9",
            11 to "Tweens (10–12)",
        )

        /** Any saved age -> its group's age (older profiles may have other numbers saved). */
        fun maxTierForAge(age: Int): Int = when {
            age <= 3 -> 3
            age <= 5 -> 5
            age <= 9 -> 8
            else -> 11
        }

        fun groupLabel(age: Int): String {
            val g = maxTierForAge(age)
            return AgeGroups.first { it.first == g }.second
        }

        fun isAllowed(rated: String?, maxTier: Int): Boolean {
            val min = minimumAge(rated) ?: return false
            return min <= maxTier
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
            3 -> "G, TV-Y"
            5 -> "G, TV-Y, TV-G"
            8 -> "G, PG, TV-Y, TV-G, TV-Y7"
            else -> "up to PG-13 and TV-PG"
        }

        /** Choices offered in the profile menu. Null = adult profile. */
        val AgeChoices: List<Int?> = listOf<Int?>(null) + AgeGroups.map { it.first }
    }
}
