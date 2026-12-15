package com.nuvio.tv.core.fvaccount

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Forbidden Video: keeps every profile and its data (settings, Library, watch progress,
 * Continue Watching, …) saved on the account website, so signing out, a factory reset or a new
 * TV box doesn't lose anything: signing in brings it all back.
 *
 * Each of the app's settings stores is one "file" on the website (see site/src/backup.js).
 * Sync rule per file: if only the website changed since the last sync, the TV takes it; if the
 * TV changed, the TV's copy is uploaded. A TV that has never synced with this account takes the
 * account's copy, so a reset TV gets everything back.
 */
@Singleton
class ProfileBackup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profileDataStore: ProfileDataStore,
    private val dataStoreFactory: ProfileDataStoreFactory,
) {
    private val accountPrefs = context.getSharedPreferences("forbidden_account", Context.MODE_PRIVATE)
    private val state = context.getSharedPreferences("forbidden_profile_backup", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null

    private val site: String get() = BuildConfig.ACCOUNT_SITE_URL.trimEnd('/')
    private val token: String? get() = accountPrefs.getString("token", null)
    private val username: String? get() = accountPrefs.getString("username", null)

    /** Syncs now and then every few minutes while the app runs. */
    fun start() {
        if (loop?.isActive == true) {
            requestSync()
            return
        }
        loop = scope.launch {
            while (isActive) {
                runCatching { sync() }.onFailure { Log.w(TAG, "Backup sync failed", it) }
                delay(INTERVAL_MS)
            }
        }
    }

    fun requestSync() {
        scope.launch { runCatching { sync() }.onFailure { Log.w(TAG, "Backup sync failed", it) } }
    }

    /** Right after signing in: wait for the account's profiles to come down. */
    suspend fun syncAfterSignIn() {
        // The account's saved copy (profile names, avatars, kids ages, Library, Continue Watching …)
        // always wins when signing in; this TV's own changes were saved when it signed out.
        username?.let { user -> mutex.withLock { state.edit().clear().putString(KEY_ACCOUNT, user).apply() } }
        runCatching { sync() }.onFailure { Log.w(TAG, "Backup sync failed", it) }
    }

    private val notes = ArrayDeque<String>()

    /** A line for the troubleshooting log saved to the account (last 60 lines). */
    fun note(text: String) {
        val line = "${java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())} $text"
        Log.i(TAG, line)
        synchronized(notes) {
            notes.addLast(line)
            while (notes.size > 60) notes.removeFirst()
        }
    }

    /**
     * Signing in to a different account than this TV last used: start fresh, so every account has
     * its own profiles, Continue Watching and Library (the account's own copy is then pulled in).
     */
    suspend fun startFreshIfNewAccount(user: String) = mutex.withLock {
        val last = state.getString(KEY_ACCOUNT, null) ?: return@withLock
        if (last.equals(user, ignoreCase = true)) return@withLock
        note("new account $user (was $last): starting fresh")
        val ids = profileDataStore.profilesList.first().map { it.id }.toSet() + 1
        for (id in ids) {
            for (feature in FEATURES) {
                runCatching { dataStoreFactory.get(id, feature).edit { it.clear() } }
            }
        }
        context.getSharedPreferences("forbidden_kids_ages", Context.MODE_PRIVATE).edit().clear().apply()
        profileDataStore.replaceAllProfiles(
            listOf(
                com.nuvio.tv.domain.model.UserProfile(
                    id = 1,
                    name = context.getString(com.nuvio.tv.R.string.profile_default_name, 1),
                    avatarColorHex = "#1E88E5",
                )
            )
        )
        profileDataStore.setActiveProfile(1)
        state.edit().clear().putString(KEY_ACCOUNT, user).apply()
    }

    /** Signing out: save this TV's latest changes to the account first. */
    fun saveBeforeSignOut(token: String, user: String) {
        scope.launch { runCatching { sync(token, user) }.onFailure { Log.w(TAG, "Backup sync failed", it) } }
    }

    suspend fun sync(tokenArg: String? = token, userArg: String? = username) = mutex.withLock {
        val t = tokenArg ?: return@withLock
        val user = userArg ?: return@withLock
        if (!site.startsWith("http")) return@withLock

        // A different account (or never synced): the account's copy wins for every file it has.
        if (state.getString(KEY_ACCOUNT, null) != user) {
            state.edit().clear().putString(KEY_ACCOUNT, user).apply()
        }

        val index = get(t, "/api/backup") ?: return@withLock
        if (index.optInt("status") == 401) return@withLock
        val remote = HashMap<String, String>() // name -> hash
        // No file list (an error page, a cut-off answer …): don't treat it as "the account has nothing".
        val files = index.optJSONArray("files") ?: run {
            note("backup list missing (status ${index.optInt("status")}): skipped")
            return@withLock
        }
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: continue
            remote[f.optString("name")] = f.optString("hash")
        }

        // 1) The profile list first: it decides which profiles' files exist.
        syncFile(t, PROFILES, remote[PROFILES], ::exportProfiles, ::importProfiles)

        // 2) Every profile's stores.
        val profileIds = profileDataStore.profilesList.first().map { it.id }.toSet()
        val names = LinkedHashSet<String>()
        profileIds.forEach { id -> FEATURES.forEach { feature -> names += fileName(feature, id) } }
        for (name in names) {
            val (feature, id) = parse(name) ?: continue
            syncFile(t, name, remote[name],
                export = { exportStore(feature, id) },
                import = { data -> importStore(feature, id, data) })
        }

        // Troubleshooting log: what happened with profiles on this TV.
        runCatching {
            val list = profileDataStore.profilesList.first()
            val lines = synchronized(notes) { notes.toList() }
            val diag = JSONObject()
                .put("app", BuildConfig.VERSION_NAME)
                .put("profiles", JSONArray(list.map { "${it.id}:${it.name}:kids=${it.kidsAge}" }))
                .put("log", JSONArray(lines))
            val body = JSONObject().put("name", "diag").put("hash", hash(diag)).put("data", diag)
            put(t, "/api/backup/file", body.toString())
        }

        // 3) Files of profiles that were deleted: remove them from the website.
        for (name in remote.keys) {
            if (name == PROFILES || name in names) continue
            val (_, id) = parse(name) ?: continue
            if (id !in profileIds) {
                delete(t, name)
                state.edit().remove("h:$name").remove("r:$name").apply()
            }
        }
    }

    private suspend fun syncFile(
        token: String,
        name: String,
        remoteHash: String?,
        export: suspend () -> JSONObject?,
        import: suspend (JSONObject) -> Unit,
    ) {
        val local = export() ?: return
        val localHash = hash(local)
        if (name == PROFILES) note("sync profiles: local=${localHash.take(8)} remote=${remoteHash?.take(8)} lastLocal=${state.getString("h:$name", null)?.take(8)} lastRemote=${state.getString("r:$name", null)?.take(8)}")
        val lastLocal = state.getString("h:$name", null)
        val lastRemote = state.getString("r:$name", null)
        val neverSynced = lastLocal == null && lastRemote == null
        val localChanged = lastLocal != localHash
        val remoteChanged = remoteHash != null && remoteHash != lastRemote
        // A blank profile list (only the default "Profile 1") never replaces the account's profiles:
        // take the account's copy instead, whatever this TV's sync state says.
        val blankOverAccount = name == PROFILES && remoteHash != null && remoteHash != localHash &&
            isDefaultOnlyProfiles(local)
        when {
            remoteHash != null && remoteHash == localHash -> remember(name, localHash, remoteHash)
            blankOverAccount -> {
                val file = get(token, "/api/backup/file?name=" + URLEncoder.encode(name, "UTF-8")) ?: return
                val data = file.optJSONObject("data") ?: return
                if (isDefaultOnlyProfiles(data)) {
                    // The account also has only the default profile: nothing to protect.
                    remember(name, localHash, remoteHash!!)
                    return
                }
                import(data)
                note("blank profiles on this TV: took the account's profiles")
                val now = export() ?: return
                remember(name, hash(now), remoteHash!!)
            }
            // The website has a newer copy and this TV didn't change it (or this TV never synced
            // with this account, e.g. after a reset): take the website's copy.
            remoteHash != null && (neverSynced || (remoteChanged && !localChanged)) -> {
                val file = get(token, "/api/backup/file?name=" + URLEncoder.encode(name, "UTF-8")) ?: return
                val data = file.optJSONObject("data") ?: return
                import(data)
                if (name == PROFILES) note("took profiles from account")
                val now = export() ?: return
                remember(name, hash(now), remoteHash)
            }
            // This TV changed it, or the website doesn't have it yet: upload.
            localChanged || remoteHash == null -> {
                if (local.length() == 0 && remoteHash == null) return // nothing worth saving
                val body = JSONObject().put("name", name).put("hash", localHash).put("data", local)
                val res = put(token, "/api/backup/file", body.toString()) ?: return
                if (res.optBoolean("ok")) remember(name, localHash, localHash)
                if (name == PROFILES) note("uploaded profiles ok=${res.optBoolean("ok")} status=${res.optInt("status")}")
            }
        }
    }

    private fun remember(name: String, localHash: String, remoteHash: String) {
        state.edit().putString("h:$name", localHash).putString("r:$name", remoteHash).apply()
    }

    // ---- what gets saved ----

    /** True for a profile list that is just the untouched default first profile (a wiped or new TV). */
    private fun isDefaultOnlyProfiles(data: JSONObject): Boolean {
        val arr = runCatching { JSONArray(data.optString("profiles_json")) }.getOrNull() ?: return true
        if (arr.length() == 0) return true
        if (arr.length() > 1) return false
        val p = arr.optJSONObject(0) ?: return true
        val defaultName = context.getString(com.nuvio.tv.R.string.profile_default_name, 1)
        return p.optInt("id", 1) == 1 &&
            p.optString("name") == defaultName &&
            (p.isNull("avatarId") || p.optString("avatarId").isBlank()) &&
            (p.isNull("avatarUrl") || p.optString("avatarUrl").isBlank()) &&
            (p.isNull("kidsAge") || !p.has("kidsAge"))
    }

    private suspend fun exportProfiles(): JSONObject =
        JSONObject().put("profiles_json", profileDataStore.exportProfilesJson())

    private suspend fun importProfiles(data: JSONObject) {
        val json = data.optString("profiles_json").takeIf { it.isNotBlank() } ?: return
        profileDataStore.importProfilesJson(json)
    }

    private suspend fun exportStore(feature: String, profileId: Int): JSONObject {
        val prefs = dataStoreFactory.get(profileId, feature).data.first()
        val out = JSONObject()
        prefs.asMap().entries.sortedBy { it.key.name }.forEach { (key, value) ->
            val encoded = when (value) {
                is String -> JSONObject().put("t", "s").put("v", value)
                is Boolean -> JSONObject().put("t", "b").put("v", value)
                is Int -> JSONObject().put("t", "i").put("v", value)
                is Long -> JSONObject().put("t", "l").put("v", value.toString())
                is Float -> JSONObject().put("t", "f").put("v", value.toDouble())
                is Double -> JSONObject().put("t", "d").put("v", value)
                is Set<*> -> JSONObject().put("t", "ss").put("v", JSONArray(value.map { it.toString() }.sorted()))
                else -> null
            }
            if (encoded != null) out.put(key.name, encoded)
        }
        return out
    }

    private suspend fun importStore(feature: String, profileId: Int, data: JSONObject) {
        dataStoreFactory.get(profileId, feature).edit { prefs ->
            prefs.clear()
            data.keys().forEach { name ->
                val e = data.optJSONObject(name) ?: return@forEach
                when (e.optString("t")) {
                    "s" -> prefs[stringPreferencesKey(name)] = e.optString("v")
                    "b" -> prefs[booleanPreferencesKey(name)] = e.optBoolean("v")
                    "i" -> prefs[intPreferencesKey(name)] = e.optInt("v")
                    "l" -> e.optString("v").toLongOrNull()?.let { prefs[longPreferencesKey(name)] = it }
                    "f" -> prefs[floatPreferencesKey(name)] = e.optDouble("v").toFloat()
                    "d" -> prefs[doublePreferencesKey(name)] = e.optDouble("v")
                    "ss" -> {
                        val arr = e.optJSONArray("v") ?: JSONArray()
                        prefs[stringSetPreferencesKey(name)] = (0 until arr.length()).map { arr.optString(it) }.toSet()
                    }
                }
            }
        }
    }

    // ---- website calls ----

    private suspend fun get(token: String, path: String): JSONObject? = request(token, "GET", path, null)
    private suspend fun put(token: String, path: String, body: String): JSONObject? = request(token, "PUT", path, body)
    private suspend fun delete(token: String, name: String) {
        request(token, "DELETE", "/api/backup/file?name=" + URLEncoder.encode(name, "UTF-8"), null)
    }

    private suspend fun request(token: String, method: String, path: String, body: String?): JSONObject? =
        withContext(Dispatchers.IO) {
            runCatching {
                val builder = Request.Builder().url(site + path).header("Authorization", "Bearer $token")
                when (method) {
                    "GET" -> builder.get()
                    "DELETE" -> builder.delete()
                    else -> builder.method(method, (body ?: "{}").toRequestBody(jsonType))
                }
                http.newCall(builder.build()).execute().use { r ->
                    val text = r.body?.string().orEmpty()
                    if (!r.isSuccessful && r.code != 401) return@use null
                    runCatching { JSONObject(text) }.getOrElse { JSONObject() }.put("status", r.code)
                }
            }.getOrNull()
        }

    private companion object {
        const val TAG = "ProfileBackup"
        const val KEY_ACCOUNT = "account"
        const val PROFILES = "profiles"
        const val INTERVAL_MS = 5 * 60 * 1000L

        /** The per-profile stores that are saved (not caches, sync queues or sign-in tokens). */
        val FEATURES = listOf(
            "theme_settings", "layout_settings", "experience_settings", "player_settings",
            "stream_badge_settings", "plugin_settings", "trailer_settings", "tmdb_settings",
            "mdblist_settings", "trakt_settings", "debrid_settings", "animeskip_settings",
            "track_preference", "ambient_mode_settings", "audio_delay_route_preference",
            "collections", "discover_selection", "episode_shuffle", "library_preferences",
            "search_history", "watch_progress_preferences", "watch_progress_recent_preferences",
            "watch_progress_archive_preferences", "watched_items_preferences",
        )

        fun fileName(feature: String, profileId: Int) = if (profileId == 1) feature else "${feature}_p$profileId"

        fun parse(name: String): Pair<String, Int>? {
            val m = Regex("^(.+?)(?:_p(\\d+))?$").matchEntire(name) ?: return null
            val feature = m.groupValues[1]
            if (feature !in FEATURES) return null
            return feature to (m.groupValues[2].toIntOrNull() ?: 1)
        }

        fun hash(data: JSONObject): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(canonical(data).toByteArray())
            return digest.joinToString("") { "%02x".format(it) }
        }

        private fun canonical(value: Any?): String = when (value) {
            is JSONObject -> value.keys().asSequence().sorted()
                .joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canonical(value.opt(it)) }
            is JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canonical(value.opt(it)) }
            is String -> JSONObject.quote(value)
            null, JSONObject.NULL -> "null"
            else -> value.toString()
        }
    }
}
