package com.nuvio.tv.core.party

import android.content.Context
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.fvaccount.SiteAuthInterceptor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal data class PartyIdentity(
    val deviceId: String,
    val displayName: String,
    val avatarUrl: String?,
    val avatarColor: String?,
    val profileIndex: Int?,
)

/**
 * Forbidden Video: watch party calls go to the account website (forbiddentv.com, /api/party/…),
 * which runs one room per party. Any signed-in Forbidden Video account can create or join by code.
 */
@Singleton
class PartyApi @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val site = BuildConfig.ACCOUNT_SITE_URL.trimEnd('/')

    internal val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .addInterceptor(SiteAuthInterceptor(context))
        .build()

    /** ws(s)://…/api/party/ws — the live channel; see [PartyChannel]. */
    internal fun socketUrl(partyId: String, memberId: String): String =
        site.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") +
            "/api/party/ws?party=" + java.net.URLEncoder.encode(partyId, "UTF-8") +
            "&member=" + java.net.URLEncoder.encode(memberId, "UTF-8")

    internal val isConfigured: Boolean get() = site.startsWith("http")

    internal suspend fun create(identity: PartyIdentity, media: PartyMedia, playback: PartyPlayback?): PartySnapshot =
        call("create", buildJsonObject {
            putIdentity(identity)
            put("media", json.encodeToJsonElement(media))
            put("playback", playback?.let { json.encodeToJsonElement(it) } ?: JsonNull)
        })

    internal suspend fun join(code: String, identity: PartyIdentity): PartySnapshot =
        call("join", buildJsonObject {
            put("code", code)
            putIdentity(identity)
        })

    internal suspend fun preview(code: String): PartyPreview =
        json.decodeFromString(PartyPreview.serializer(), post("preview", buildJsonObject { put("code", code) }))

    internal suspend fun heartbeat(partyId: String, deviceId: String): PartySnapshot =
        call("heartbeat", buildJsonObject {
            put("party_id", partyId)
            put("device_id", deviceId)
        })

    internal suspend fun update(partyId: String, deviceId: String, media: PartyMedia?, playback: PartyPlayback?): PartySnapshot =
        call("update", buildJsonObject {
            put("party_id", partyId)
            put("device_id", deviceId)
            media?.let { put("media", json.encodeToJsonElement(it)) }
            playback?.let { put("playback", json.encodeToJsonElement(it)) }
        })

    internal suspend fun leave(partyId: String, deviceId: String): PartySnapshot =
        call("leave", buildJsonObject {
            put("party_id", partyId)
            put("device_id", deviceId)
        })

    internal suspend fun end(partyId: String, deviceId: String): PartySnapshot =
        call("end", buildJsonObject {
            put("party_id", partyId)
            put("device_id", deviceId)
        })

    internal suspend fun setHostOnly(partyId: String, deviceId: String, hostOnly: Boolean): PartySnapshot =
        call("set_host_only", buildJsonObject {
            put("party_id", partyId)
            put("device_id", deviceId)
            put("host_only", hostOnly)
        })

    internal suspend fun removeMember(partyId: String, deviceId: String, memberId: String): PartySnapshot =
        call("remove_member", buildJsonObject {
            put("party_id", partyId)
            put("device_id", deviceId)
            put("member_id", memberId)
        })

    internal suspend fun clock(): Long = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url("$site/api/party/clock").get().build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("clock ${r.code}")
            json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject["now"]!!.jsonPrimitive.long
        }
    }

    internal suspend fun enabled(): Boolean = isConfigured

    private suspend fun call(action: String, params: JsonObject): PartySnapshot =
        json.decodeFromString(PartySnapshot.serializer(), post(action, params))

    private suspend fun post(action: String, params: JsonObject): String = withContext(Dispatchers.IO) {
        if (!isConfigured) return@withContext """{"error":"unavailable"}"""
        val request = Request.Builder()
            .url("$site/api/party/$action")
            .post(params.toString().toRequestBody(JSON_TYPE))
            .build()
        http.newCall(request).execute().use { r ->
            val body = r.body?.string().orEmpty()
            when {
                r.code == 401 -> """{"error":"sign_in_required"}"""
                !r.isSuccessful && body.isBlank() -> throw IOException("party $action ${r.code}")
                else -> body
            }
        }
    }

    private fun JsonObjectBuilder.putIdentity(identity: PartyIdentity) {
        put("device_id", identity.deviceId)
        put("display_name", identity.displayName)
        put("avatar_url", identity.avatarUrl)
        put("avatar_color", identity.avatarColor)
    }

    companion object {
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

        val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = true
        }
    }
}
