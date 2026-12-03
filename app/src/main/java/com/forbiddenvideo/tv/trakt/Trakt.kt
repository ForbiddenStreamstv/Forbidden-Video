package com.forbiddenvideo.tv.trakt

import android.content.Context
import com.forbiddenvideo.tv.BuildConfig
import com.forbiddenvideo.tv.data.AppJson
import com.forbiddenvideo.tv.data.JsonPref
import com.forbiddenvideo.tv.data.dataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable
data class TraktAuth(
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAt: Long = 0,
    val username: String = "",
) {
    val connected: Boolean get() = accessToken.isNotBlank()
}

data class DeviceCode(val deviceCode: String, val userCode: String, val verificationUrl: String, val intervalSec: Int, val expiresInSec: Int)

/** An item on the Trakt watchlist, by IMDb id. */
data class TraktItem(val type: String, val imdbId: String, val title: String)

/**
 * Trakt (trakt.tv) for one profile at a time:
 * - sign in with a code shown on the TV (device flow),
 * - scrobble what you watch (start / pause / stop with progress; 80%+ marks it watched),
 * - read and change the watchlist (synced with My List).
 *
 * Needs your own Trakt API app: put its Client ID and Secret in gradle.properties (see README).
 */
class TraktClient(private val context: Context, private val http: OkHttpClient) {
    private val clientId = BuildConfig.TRAKT_CLIENT_ID
    private val clientSecret = BuildConfig.TRAKT_CLIENT_SECRET
    private val json = "application/json".toMediaType()
    private val base = "https://api.trakt.tv"

    val configured: Boolean get() = clientId.isNotBlank() && clientSecret.isNotBlank()

    fun auth(profileId: String) = JsonPref(context.dataStore, "trakt_$profileId", TraktAuth.serializer()) { TraktAuth() }

    /* ---------- Sign in with a code ---------- */

    suspend fun startDeviceAuth(): DeviceCode = withContext(Dispatchers.IO) {
        val o = send("POST", "/oauth/device/code", buildJsonObject { put("client_id", clientId) }, null).second!!
        DeviceCode(
            deviceCode = o.str("device_code")!!,
            userCode = o.str("user_code")!!,
            verificationUrl = o.str("verification_url") ?: "https://trakt.tv/activate",
            intervalSec = o["interval"]?.jsonPrimitive?.intOrNull ?: 5,
            expiresInSec = o["expires_in"]?.jsonPrimitive?.intOrNull ?: 600,
        )
    }

    /** Polls until the user approves the code on trakt.tv/activate. Returns false if it expired or was denied. */
    suspend fun waitForApproval(profileId: String, code: DeviceCode): Boolean {
        var interval = code.intervalSec
        val deadline = System.currentTimeMillis() + code.expiresInSec * 1000L
        while (System.currentTimeMillis() < deadline) {
            delay(interval * 1000L)
            val (status, body) = withContext(Dispatchers.IO) {
                send("POST", "/oauth/device/token", buildJsonObject {
                    put("code", code.deviceCode); put("client_id", clientId); put("client_secret", clientSecret)
                }, null)
            }
            when (status) {
                200 -> {
                    saveTokens(profileId, body!!)
                    val name = runCatching {
                        withContext(Dispatchers.IO) { get(profileId, "/users/settings")?.get("user")?.jsonObject?.str("username") }
                    }.getOrNull().orEmpty()
                    auth(profileId).update { it.copy(username = name) }
                    return true
                }
                400 -> Unit                     // still waiting for the user
                429 -> interval += 1            // polling too fast
                else -> return false            // 404 invalid, 409 used, 410 expired, 418 denied
            }
        }
        return false
    }

    suspend fun disconnect(profileId: String) = auth(profileId).update { TraktAuth() }

    /* ---------- Scrobbling ---------- */

    /** action: "start", "pause" or "stop". videoId is "tt…" for movies or "tt…:season:episode" for episodes. */
    suspend fun scrobble(profileId: String, action: String, videoId: String, progressPercent: Double) {
        val token = token(profileId) ?: return
        val parts = videoId.split(':')
        val imdb = parts.first().takeIf { it.startsWith("tt") } ?: return
        val isEpisode = parts.size >= 3
        val season = if (isEpisode) parts[parts.size - 2].toIntOrNull() ?: return else 0
        val number = if (isEpisode) parts.last().toIntOrNull() ?: return else 0
        val body = buildJsonObject {
            if (isEpisode) {
                putJsonObject("show") { putJsonObject("ids") { put("imdb", imdb) } }
                putJsonObject("episode") {
                    put("season", season)
                    put("number", number)
                }
            } else {
                putJsonObject("movie") { putJsonObject("ids") { put("imdb", imdb) } }
            }
            put("progress", progressPercent.coerceIn(0.0, 100.0))
        }
        withContext(Dispatchers.IO) { runCatching { send("POST", "/scrobble/$action", body, token) } }
    }

    /* ---------- Watchlist ---------- */

    suspend fun watchlist(profileId: String): List<TraktItem> = withContext(Dispatchers.IO) {
        val token = token(profileId) ?: return@withContext emptyList()
        listOf("movies" to "movie", "shows" to "series").flatMap { (path, type) ->
            runCatching {
                val text = call(request("GET", "/sync/watchlist/$path", null, token)).second
                AppJson.parseToJsonElement(text).jsonArray.mapNotNull { e ->
                    val item = e.jsonObject[if (type == "movie") "movie" else "show"]?.jsonObject ?: return@mapNotNull null
                    val imdb = item["ids"]?.jsonObject?.str("imdb") ?: return@mapNotNull null
                    TraktItem(type, imdb, item.str("title") ?: imdb)
                }
            }.getOrDefault(emptyList())
        }
    }

    suspend fun setWatchlist(profileId: String, type: String, imdbId: String, add: Boolean) {
        val token = token(profileId) ?: return
        if (!imdbId.startsWith("tt")) return
        val key = if (type == "movie") "movies" else "shows"
        val body = buildJsonObject {
            put(key, buildJsonArray { add(buildJsonObject { putJsonObject("ids") { put("imdb", imdbId) } }) })
        }
        withContext(Dispatchers.IO) { runCatching { send("POST", if (add) "/sync/watchlist" else "/sync/watchlist/remove", body, token) } }
    }

    /* ---------- helpers ---------- */

    /** A valid access token for this profile, refreshed when it's about to expire. Null when not connected. */
    private suspend fun token(profileId: String): String? {
        if (!configured) return null
        val a = auth(profileId).get()
        if (!a.connected) return null
        if (System.currentTimeMillis() < a.expiresAt - 24 * 3600 * 1000L) return a.accessToken
        val (status, body) = withContext(Dispatchers.IO) {
            send("POST", "/oauth/token", buildJsonObject {
                put("refresh_token", a.refreshToken); put("client_id", clientId); put("client_secret", clientSecret)
                put("redirect_uri", "urn:ietf:wg:oauth:2.0:oob"); put("grant_type", "refresh_token")
            }, null)
        }
        if (status != 200 || body == null) return a.accessToken
        saveTokens(profileId, body)
        return auth(profileId).get().accessToken
    }

    private suspend fun saveTokens(profileId: String, o: JsonObject) {
        val created = o["created_at"]?.jsonPrimitive?.longOrNull ?: (System.currentTimeMillis() / 1000)
        val expiresIn = o["expires_in"]?.jsonPrimitive?.longOrNull ?: 7776000L
        auth(profileId).update {
            it.copy(
                accessToken = o.str("access_token") ?: "",
                refreshToken = o.str("refresh_token") ?: it.refreshToken,
                expiresAt = (created + expiresIn) * 1000,
            )
        }
    }

    private suspend fun get(profileId: String, path: String): JsonObject? {
        val token = token(profileId) ?: return null
        return send("GET", path, null, token).second
    }

    private fun request(method: String, path: String, body: JsonObject?, token: String?): Request =
        Request.Builder().url(base + path)
            .header("Content-Type", "application/json")
            .header("trakt-api-version", "2")
            .header("trakt-api-key", clientId)
            .apply { if (token != null) header("Authorization", "Bearer $token") }
            .method(method, body?.toString()?.toRequestBody(json) ?: if (method == "POST") "{}".toRequestBody(json) else null)
            .build()

    private fun call(req: Request): Pair<Int, String> = http.newCall(req).execute().use { it.code to (it.body?.string().orEmpty()) }

    private fun send(method: String, path: String, body: JsonObject?, token: String?): Pair<Int, JsonObject?> {
        val (code, text) = call(request(method, path, body, token))
        val obj = runCatching { AppJson.parseToJsonElement(text).jsonObject }.getOrNull()
        return code to obj
    }

    private fun JsonObject.str(k: String): String? = this[k]?.jsonPrimitive?.contentOrNull
}
