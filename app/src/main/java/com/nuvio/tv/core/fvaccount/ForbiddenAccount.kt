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
) {
    data class State(
        val username: String? = null,
        val busy: Boolean = false,
        val message: String? = null,
        /** "Not now" was chosen on the full-screen sign-in (this app session only). */
        val skipped: Boolean = false,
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
        prefs.edit().putString(KEY_TOKEN, newToken).putString(KEY_USER, name).apply()
        _state.value = State(username = name, busy = true, message = null)
        val synced = syncAddons()
        _state.value = _state.value.copy(busy = false, message = synced)
        return true
    }

    /** "Not now" on the full-screen sign-in: hide it until the app is next opened. */
    fun skipSignIn() {
        _state.value = _state.value.copy(skipped = true, message = null)
    }

    fun signOut() {
        val t = token
        prefs.edit().remove(KEY_TOKEN).remove(KEY_USER).apply()
        _state.value = State(message = "Signed out. Your addons stay on this TV.", skipped = true)
        if (t != null && isConfigured) {
            // Best effort: end the session on the website too.
            Thread {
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
        val installed = addonRepository.getInstalledAddons().first()

        if (remoteUrls.isEmpty()) {
            if (installed.isEmpty()) return "Signed in. Add addons on the website, then press Sync."
            val upload = JSONArray()
            installed.forEach { addon ->
                upload.put(JSONObject().put("url", manifestUrl(addon.baseUrl)).put("name", addon.name))
            }
            call("PUT", "/api/addons", JSONObject().put("addons", upload).toString(), auth = true)
            return "Uploaded ${installed.size} addons from this TV to your account."
        }

        val wanted = remoteUrls.map(::key).toSet()
        installed.filter { key(it.baseUrl) !in wanted }.forEach { addonRepository.removeAddon(it.baseUrl) }
        val have = installed.map { key(it.baseUrl) }.toSet()
        remoteUrls.filter { key(it) !in have }.forEach { addonRepository.addAddon(it) }

        val nowInstalled = addonRepository.getInstalledAddons().first()
        val byKey = nowInstalled.associateBy { key(it.baseUrl) }
        val order = remoteUrls.mapNotNull { byKey[key(it)]?.baseUrl }
        if (order.isNotEmpty()) addonRepository.setAddonOrder(order)
        return "Addons synced (${remoteUrls.size})."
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

    private companion object {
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
