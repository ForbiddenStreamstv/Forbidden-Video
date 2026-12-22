package com.nuvio.tv.core.friends

import android.content.Context
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.fvaccount.SiteAuthInterceptor
import com.nuvio.tv.core.profile.ProfileManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Forbidden Video: friends between accounts and recommending titles to them (website
 * `/api/friends*`, `/api/recommend`). Recommendations show up as the "Recommended by Friends"
 * row on Home (the website's `fv-friends-movie` catalog). Grown-up profiles only.
 */
object Friends {
    /** A title a friend sent. */
    data class Rec(
        val rid: Long = 0L,
        val from: String,
        val id: String,
        val type: String,
        val name: String,
        val poster: String?,
        val note: String?,
        val at: Long = 0L,
        /** Thumbs on it: 1 = liked, -1 = disliked, 0 = none yet. Friends see the thumbs you give. */
        val reaction: Int = 0,
        /** For titles you sent: who you sent it to (username). */
        val to: String = "",
    )

    private fun parseRecs(json: JSONObject): List<Rec> {
        val arr = json.optJSONArray("items") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Rec(
                rid = o.optLong("rid", 0L),
                from = o.optString("from"),
                id = id,
                type = o.optString("type").ifBlank { "movie" },
                name = o.optString("name"),
                poster = o.optString("poster").takeIf { it.startsWith("http") },
                note = o.optString("note").takeIf { it.isNotBlank() },
                at = o.optLong("at", 0L),
                reaction = o.optInt("reaction", 0).coerceIn(-1, 1),
                to = o.optString("to"),
            )
        }
    }

    /** What you sent to friends, with the thumbs they gave. */
    suspend fun sent(context: Context): Result<List<Rec>> =
        call(context, "/api/recommendations/sent", null).map { parseRecs(it) }

    /** Give a recommendation you got a thumbs up (1), thumbs down (-1) or clear it (0). */
    suspend fun react(context: Context, rid: Long, reaction: Int): Result<Unit> =
        call(context, "/api/recommendations/react", JSONObject().put("rid", rid).put("reaction", reaction)).map { }

    suspend fun recommendations(context: Context): Result<List<Rec>> =
        call(context, "/api/recommendations", null).map { parseRecs(it) }

    /** Take one recommendation off your Friends page. */
    suspend fun dismiss(context: Context, rid: Long): Result<Unit> =
        call(context, "/api/recommendations/dismiss", JSONObject().put("rid", rid)).map { }

    data class Lists(
        val friends: List<String> = emptyList(),
        val incoming: List<String> = emptyList(),
        val outgoing: List<String> = emptyList(),
        /** username -> the name you gave that friend (only you see it). */
        val nicknames: Map<String, String> = emptyMap(),
        /** This profile's friends name (the account username on the main profile). */
        val me: String = "",
        /** A non-main profile that hasn't chosen its friends name yet. */
        val needsName: Boolean = false,
    ) {
        fun displayName(username: String): String = nicknames[username] ?: username
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface FriendsEntryPoint {
        fun profileManager(): ProfileManager
    }

    /** Ready-made notes, so nobody has to type on a TV remote. */
    val QUICK_NOTES = listOf(
        "You'll love this",
        "Must watch!",
        "So funny",
        "Edge of your seat",
        "Great for movie night",
        "Binge-worthy",
    )

    @Volatile private var http: OkHttpClient? = null
    private val site get() = BuildConfig.ACCOUNT_SITE_URL.trimEnd('/')
    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

    private fun client(context: Context): OkHttpClient = http ?: synchronized(this) {
        http ?: OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .addInterceptor(SiteAuthInterceptor(context.applicationContext))
            .build()
            .also { http = it }
    }

    fun isSignedIn(context: Context): Boolean =
        !context.applicationContext.getSharedPreferences("forbidden_account", Context.MODE_PRIVATE)
            .getString("token", null).isNullOrBlank() && site.startsWith("http")

    fun isKidsProfile(context: Context): Boolean = runCatching {
        EntryPointAccessors.fromApplication(context.applicationContext, FriendsEntryPoint::class.java)
            .profileManager().activeProfile?.kidsAge != null
    }.getOrDefault(false)

    fun isAvailable(context: Context): Boolean = isSignedIn(context) && !isKidsProfile(context)

    /** Each adult profile has its own friends: every call says which profile is asking. */
    fun activeProfileId(context: Context): Int = runCatching {
        EntryPointAccessors.fromApplication(context.applicationContext, FriendsEntryPoint::class.java)
            .profileManager().activeProfileId.value
    }.getOrDefault(1)

    fun isMainProfile(context: Context): Boolean = activeProfileId(context) <= 1

    /** A non-main profile picks the name its friends add it by. */
    suspend fun setHandle(context: Context, name: String): Result<String> =
        call(context, "/api/friends/handle", JSONObject().put("name", name.trim())).map { it.optString("me") }

    private suspend fun call(context: Context, path: String, body: JSONObject?): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            runCatching {
                val builder = Request.Builder().url("$site$path")
                    .header("X-FV-Profile", activeProfileId(context).toString())
                if (body != null) builder.post(body.toString().toRequestBody(JSON_TYPE)) else builder.get()
                client(context).newCall(builder.build()).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    val json = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
                    if (!response.isSuccessful) {
                        error(json.optString("error").ifBlank {
                            if (response.code == 401) "Please sign in again." else "Couldn't reach Forbidden Video. Try again."
                        })
                    }
                    json
                }
            }
        }

    private fun JSONObject.toLists(): Lists {
        fun names(key: String): List<String> {
            val arr = optJSONArray(key) ?: return emptyList()
            return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("username")?.takeIf { n -> n.isNotBlank() } }
        }
        val nick = HashMap<String, String>()
        optJSONArray("friends")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val n = o.optString("nickname")
                if (n.isNotBlank()) nick[o.optString("username")] = n
            }
        }
        return Lists(
            names("friends"), names("incoming"), names("outgoing"), nick,
            me = optString("me"),
            needsName = optBoolean("needsName", false),
        )
    }

    suspend fun list(context: Context): Result<Lists> = call(context, "/api/friends", null).map { it.toLists() }

    suspend fun request(context: Context, username: String): Result<Pair<String, Lists>> =
        call(context, "/api/friends/request", JSONObject().put("username", username.trim()))
            .map { it.optString("status") to it.toLists() }

    suspend fun respond(context: Context, username: String, accept: Boolean): Result<Lists> =
        call(context, "/api/friends/respond", JSONObject().put("username", username).put("accept", accept)).map { it.toLists() }

    /** Set the name you see for a friend; blank goes back to their username. */
    suspend fun setNickname(context: Context, username: String, nickname: String): Result<Lists> =
        call(context, "/api/friends/nickname", JSONObject().put("username", username).put("nickname", nickname.trim())).map { it.toLists() }

    suspend fun remove(context: Context, username: String): Result<Lists> =
        call(context, "/api/friends/remove", JSONObject().put("username", username)).map { it.toLists() }

    suspend fun recommend(
        context: Context,
        to: List<String>,
        id: String,
        type: String,
        name: String,
        poster: String?,
        note: String?,
    ): Result<List<String>> {
        val body = JSONObject()
            .put("to", JSONArray(to))
            .put("id", id)
            .put("type", if (type == "series" || type == "tv") "series" else "movie")
            .put("name", name)
        if (!poster.isNullOrBlank() && poster.startsWith("https://")) body.put("poster", poster)
        if (!note.isNullOrBlank()) body.put("note", note)
        return call(context, "/api/recommend", body).map { json ->
            val arr = json.optJSONArray("sent") ?: JSONArray()
            (0 until arr.length()).map { arr.optString(it) }
        }
    }
}
