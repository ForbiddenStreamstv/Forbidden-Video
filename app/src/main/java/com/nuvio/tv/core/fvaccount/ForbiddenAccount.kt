package com.nuvio.tv.core.fvaccount

import android.content.Context
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.domain.repository.AddonRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Forbidden Video account: username + password against the Forbidden Video website
 * (a free Cloudflare Worker, see /site in the repo). The website is where people make an account
 * and manage their addons; the TV signs in and pulls that addon list.
 */
@Singleton
class ForbiddenAccount @Inject constructor(
    @ApplicationContext context: Context,
    private val addonRepository: AddonRepository,
    private val addonPreferences: com.nuvio.tv.data.local.AddonPreferences,
    private val profileBackup: ProfileBackup,
    private val localPins: com.nuvio.tv.core.profile.LocalProfilePinStore,
    private val profileLockStates: com.nuvio.tv.data.local.ProfileLockStateDataStore,
) {
    data class State(
        val username: String? = null,
        val busy: Boolean = false,
        val message: String? = null,
        /** "Not now" was chosen on the full-screen sign-in (this app session only). */
        val skipped: Boolean = false,
        /** Just signed in: the account's profiles are still coming down (keep the sign-in screen up). */
        val restoring: Boolean = false,
    ) {
        val signedIn: Boolean get() = username != null
    }

    private val prefs = context.getSharedPreferences("forbidden_account", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    private val json = "application/json; charset=utf-8".toMediaType()

    private val _state = MutableStateFlow(
        State(username = prefs.getString(KEY_USER, null))
    )
    val state: StateFlow<State> = _state.asStateFlow()

    /** Website address baked in at build time, e.g. https://forbidden-video.example.workers.dev */
    val siteUrl: String get() = BuildConfig.ACCOUNT_SITE_URL.trimEnd('/')
    val isConfigured: Boolean get() = siteUrl.startsWith("http")

    private val token: String? get() = prefs.getString(KEY_TOKEN, null)

    suspend fun signIn(username: String, password: String): Boolean {
        if (!isConfigured) {
            _state.value = _state.value.copy(message = "The account website isn't set up in this build yet.")
            return false
        }
        _state.value = _state.value.copy(busy = true, message = null)
        val body = JSONObject().put("username", username.trim()).put("password", password).toString()
        val result = call("POST", "/api/login", body, auth = false)
        val obj = result.getOrNull()
        val newToken = obj?.optString("token").orEmpty()
        if (newToken.isBlank()) {
            val msg = obj?.optString("error")?.takeIf { it.isNotBlank() }
                ?: result.exceptionOrNull()?.let { "Couldn't reach the website. Check your connection." }
                ?: "Wrong username or password."
            _state.value = State(username = null, busy = false, message = msg)
            return false
        }
        val name = obj?.optString("username", username.trim()) ?: username.trim()
        // A different account than last time starts with its own fresh profiles and data.
        runCatching { profileBackup.startFreshIfNewAccount(name) }
        prefs.edit().putString(KEY_TOKEN, newToken).putString(KEY_USER, name).apply()
        // "Forgot PIN? → Reset" on the PIN screen: the account password was just entered, so clear those PINs.
        val resetPins = runCatching { localPins.applyResetsAfterSignIn() }.getOrDefault(emptyList())
        _state.value = State(username = name, busy = true, message = null, restoring = true)
        val synced = syncAddons()
        // Bring back this account's profiles and their data (Library, watch progress, settings …).
        profileBackup.syncAfterSignIn()
        resetPins.forEach { id -> runCatching { profileLockStates.setPinEnabled(id, false) } }
        profileBackup.start()
        _state.value = _state.value.copy(busy = false, message = synced, restoring = false)
        return true
    }

    /** "Not now" on the full-screen sign-in: hide it until the app is next opened. */
    fun skipSignIn() {
        _state.value = _state.value.copy(skipped = true, message = null)
    }

    fun signOut() {
        val t = token
        val u = prefs.getString(KEY_USER, null)
        // Profiles stay on the account: save this TV's latest changes before signing out.
        if (t != null && u != null && isConfigured) profileBackup.saveBeforeSignOut(t, u)
        prefs.edit().remove(KEY_TOKEN).remove(KEY_USER).apply()
        // Back to the full-screen sign-in.
        _state.value = State(message = "Signed out.", skipped = false)
        if (t != null && isConfigured) {
            // Best effort: end the session on the website too.
            Thread {
                runCatching { Thread.sleep(8000) } // let the profile backup finish first
                runCatching {
                    http.newCall(
                        Request.Builder().url("$siteUrl/api/logout")
                            .header("Authorization", "Bearer $t")
                            .post("{}".toRequestBody(json)).build()
                    ).execute().close()
                }
            }.start()
        }
    }

    /** Called on app start; quietly pulls the latest addon list. */
    suspend fun syncIfSignedIn() {
        if (token == null || !isConfigured) return
        syncAddons()
        profileBackup.start()
    }

    suspend fun syncNow() {
        _state.value = _state.value.copy(busy = true, message = null)
        val msg = syncAddons()
        _state.value = _state.value.copy(busy = false, message = msg)
    }

    /**
     * Makes this TV's addons match the website. If the website has no addons yet,
     * this TV's current addons are uploaded instead, so nothing is lost on first sign-in.
     */
    private suspend fun syncAddons(): String {
        val result = call("GET", "/api/addons", null, auth = true)
        val obj = result.getOrElse { return "Couldn't reach the website. Check your connection." }
        if (obj.optInt("status") == 401) {
            prefs.edit().remove(KEY_TOKEN).remove(KEY_USER).apply()
            _state.value = State(message = "Your session ended. Please sign in again.")
            return "Your session ended. Please sign in again."
        }
        val remote = obj.optJSONArray("addons") ?: JSONArray()
        val remoteUrls = (0 until remote.length()).mapNotNull { i ->
            remote.optJSONObject(i)?.optString("url")?.takeIf { it.isNotBlank() }
        }
        val builtIns = (listOf("$siteUrl/catalogs/manifest.json") + EXTRA_BUILT_IN_ADDONS).map { key(it) }.toSet()
        val installed = addonRepository.getInstalledAddons().first()
            .filterNot { key(manifestUrl(it.baseUrl)) in builtIns || isRetired(it.baseUrl) }

        if (remoteUrls.isEmpty()) {
            if (installed.isEmpty()) return "Signed in. Add addons on the website, then press Sync."
            val upload = JSONArray()
            installed.forEach { addon ->
                upload.put(JSONObject().put("url", manifestUrl(addon.baseUrl)).put("name", addon.name))
            }
            call("PUT", "/api/addons", JSONObject().put("addons", upload).toString(), auth = true)
            return "Uploaded ${installed.size} addons from this TV to your account."
        }

        // Written to the main profile's list directly: every profile uses it, and the normal
        // add/remove calls are ignored while a non-main profile is active.
        // Plus the website's "Streaming Services" catalogs: they only feed the previews on top of
        // Home (never Home rows or the Movies / TV Shows browse lists; see isCatalogDisabled and
        // effectiveHeroKeys). Kids profiles load their age-filtered lists from the website too.
        val builtIn = "$siteUrl/catalogs/manifest.json"
        // Also on every account automatically (owner's choice): Forbidden Posters, OpenSubtitles v3.
        // BetterPosters was replaced by Forbidden Posters (Dec 18): removed from every account.
        val addons = remoteUrls.filterNot { key(it) in builtIns || isRetired(it) } + builtIn + EXTRA_BUILT_IN_ADDONS
        addonPreferences.replaceMainProfileAddons(addons)
        return "Addons synced (${addons.size})."
    }

    private suspend fun call(method: String, path: String, body: String?, auth: Boolean): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            runCatching {
                val builder = Request.Builder().url(siteUrl + path)
                if (auth) builder.header("Authorization", "Bearer ${token.orEmpty()}")
                when (method) {
                    "GET" -> builder.get()
                    else -> builder.method(method, (body ?: "{}").toRequestBody(json))
                }
                http.newCall(builder.build()).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    val obj = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
                    obj.put("status", response.code)
                }
            }
        }

    private fun isRetired(url: String): Boolean = RETIRED_ADDON_HOSTS.any { url.contains(it, ignoreCase = true) }

    private companion object {
        /** Addons taken off every account (owner's choice). */
        val RETIRED_ADDON_HOSTS = listOf("btttr.cc")
        val EXTRA_BUILT_IN_ADDONS = listOf(
            "https://forbiddentv.com/posters/manifest.json",
            "https://opensubtitles-v3.strem.io/manifest.json",
        )
        const val KEY_TOKEN = "token"
        const val KEY_USER = "username"

        fun key(url: String): String = url.trim().lowercase()
            .replace("/manifest.json", "")
            .trimEnd('/')

        fun manifestUrl(baseUrl: String): String {
            val q = baseUrl.indexOf('?')
            val path = if (q >= 0) baseUrl.substring(0, q) else baseUrl
            val query = if (q >= 0) baseUrl.substring(q) else ""
            return if (path.endsWith("/manifest.json")) baseUrl else path.trimEnd('/') + "/manifest.json" + query
        }
    }
}
