package com.forbiddenvideo.tv.data

import android.content.Context
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class RatingInfo(
    /** Age certificate, e.g. "PG-13" or "TV-Y7". Null when unknown. */
    val rated: String? = null,
    /** IMDb user rating, e.g. "7.8". */
    val imdbRating: String? = null,
    val imdbVotes: String? = null,
)

@Serializable
private data class OmdbResponse(
    val Response: String? = null,
    val Rated: String? = null,
    val imdbRating: String? = null,
    val imdbVotes: String? = null,
)

/**
 * IMDb ratings and age certificates, looked up by IMDb id (tt1234567) through the OMDb API.
 * Free key: https://www.omdbapi.com/apikey.aspx — paste it in Settings → Integrations.
 * Results are cached on disk for 14 days so kids-profile filtering stays fast.
 */
class ImdbRatings(context: Context, private val http: OkHttpClient) {
    private val memory = ConcurrentHashMap<String, RatingInfo>()
    private val disk = context.getSharedPreferences("imdb_cache", Context.MODE_PRIVATE)

    /** The user's own key if they added one, otherwise the key built into the app. */
    fun effectiveKey(userKey: String): String = userKey.ifBlank { com.forbiddenvideo.tv.BuildConfig.OMDB_API_KEY }

    suspend fun lookup(rawId: String, userKey: String): RatingInfo? {
        val apiKey = effectiveKey(userKey)
        val id = rawId.substringBefore(':')
        if (!id.startsWith("tt")) return null
        memory[id]?.let { return it }

        disk.getString(id, null)?.let { cached ->
            val time = disk.getLong("$id#t", 0)
            if (System.currentTimeMillis() - time < 14L * 24 * 3600 * 1000) {
                val info = runCatching { AppJson.decodeFromString(RatingInfo.serializer(), cached) }.getOrNull()
                if (info != null) { memory[id] = info; return info }
            }
        }

        if (apiKey.isBlank()) return null
        val info = runCatching {
            val body = http.getText("https://www.omdbapi.com/?i=$id&apikey=${encodeComponent(apiKey)}")
            val r = AppJson.decodeFromString(OmdbResponse.serializer(), body)
            if (r.Response != "True") null
            else RatingInfo(
                rated = r.Rated?.takeUnless { it == "N/A" },
                imdbRating = r.imdbRating?.takeUnless { it == "N/A" },
                imdbVotes = r.imdbVotes?.takeUnless { it == "N/A" },
            )
        }.getOrNull() ?: return null

        memory[id] = info
        disk.edit()
            .putString(id, AppJson.encodeToString(RatingInfo.serializer(), info))
            .putLong("$id#t", System.currentTimeMillis())
            .apply()
        return info
    }

    fun clearCache() {
        memory.clear()
        disk.edit().clear().apply()
    }
}
