package com.nuvio.tv.core.player

import android.content.Context
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Forbidden Video: debrid sources that turn out not to be playable.
 *
 * Debrid addons (Torrentio and friends) hand out a "resolve" link. Only when it is opened does the
 * debrid service find out whether the torrent can be streamed; if not, the addon redirects to a
 * short error video of its own (e.g. torrentio's `videos/failed_rar_v3.mp4`: "only rar is
 * available"). Before playing such a link we follow its redirects ourselves: an error video is
 * skipped (the next source is tried) and, when it can never work, remembered so that source is
 * left out of the list from then on. Same rules as the phone app.
 */
class UnplayableSources private constructor(context: Context) {
    enum class Outcome { Playable, Broken, NotReady, AccountProblem }

    data class Result(val outcome: Outcome, val message: String? = null)

    private val prefs = context.getSharedPreferences("forbidden_bad_sources", Context.MODE_PRIVATE)
    private val remembered: MutableSet<String> =
        prefs.getString(KEY, "").orEmpty().split('\n').filter { it.isNotBlank() }.toMutableSet()

    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun shouldCheck(url: String): Boolean {
        val path = url.toHttpUrlOrNull()?.encodedPath?.lowercase() ?: return false
        return "/resolve/" in path || "/playback/" in path || "/streaming_provider/" in path
    }

    /** Follows the link's redirects (without downloading the video) and says whether it will play. */
    suspend fun check(url: String, headers: Map<String, String>?): Result = withContext(Dispatchers.IO) {
        withTimeoutOrNull(20_000L) {
            var current = url
            repeat(6) {
                classify(current)?.let { return@withTimeoutOrNull it }
                val request = runCatching {
                    Request.Builder().url(current).get().header("Range", "bytes=0-0").apply {
                        headers?.forEach { (k, v) -> runCatching { header(k, v) } }
                    }.build()
                }.getOrNull() ?: return@withTimeoutOrNull Result(Outcome.Playable)
                val next = runCatching {
                    http.newCall(request).execute().use { response ->
                        if (response.isRedirect) response.header("Location")?.let { loc ->
                            response.request.url.resolve(loc)?.toString()
                        } else null
                    }
                }.getOrNull() ?: return@withTimeoutOrNull Result(Outcome.Playable)
                current = next
            }
            classify(current) ?: Result(Outcome.Playable)
        } ?: Result(Outcome.Playable)
    }

    private fun classify(url: String): Result? {
        val path = url.toHttpUrlOrNull()?.encodedPath?.lowercase() ?: return null
        val file = path.substringAfterLast('/')
        if (!file.endsWith(".mp4")) return null
        if (!("/videos/" in path || "/static/" in path || "/assets/" in path || "/exceptions/" in path)) return null
        return when {
            BROKEN.any { it in file } -> Result(
                Outcome.Broken,
                if ("rar" in file) "That source only has a RAR archive and can't be played. Trying the next one."
                else "That source can't be played. Trying the next one."
            )
            NOT_READY.any { it in file } -> Result(Outcome.NotReady, "That source isn't ready on your debrid service yet. Trying the next one.")
            ACCOUNT.any { it in file } -> Result(Outcome.AccountProblem, "Your debrid service refused this (account limit or access problem). Check your debrid account.")
            "failed" in file || "error" in file -> Result(Outcome.Broken, "That source can't be played. Trying the next one.")
            else -> null
        }
    }

    fun keyOf(stream: Stream): String? {
        val text = listOfNotNull(stream.url, stream.externalUrl).joinToString(" ")
        val hash = (stream.infoHash ?: HASH.find(text)?.value)?.lowercase()
        if (hash != null) {
            val file = stream.fileIdx?.toString() ?: stream.behaviorHints?.filename ?: ""
            return "h:$hash:$file"
        }
        val url = stream.url ?: return null
        return "u:" + url.substringBefore('?')
    }

    @Synchronized
    fun isRemembered(stream: Stream): Boolean = keyOf(stream)?.let { it in remembered } == true

    @Synchronized
    fun remember(stream: Stream) {
        val key = keyOf(stream) ?: return
        if (!remembered.add(key)) return
        val trimmed = remembered.toList().takeLast(MAX)
        remembered.retainAll(trimmed.toSet())
        prefs.edit().putString(KEY, trimmed.joinToString("\n")).apply()
    }

    companion object {
        private const val KEY = "keys"
        private const val MAX = 500
        private val HASH = Regex("(?i)\\b[a-f0-9]{40}\\b")
        private val BROKEN = listOf(
            "failed_rar", "download_failed", "failed_download", "failed_too_big", "failed_opening",
            "failed_unexpected", "failed_infringement", "failed_unavailable", "infringement"
        )
        private val NOT_READY = listOf("downloading", "not_cached", "uncached")
        private val ACCOUNT = listOf("limits_exceeded", "blocked_access", "failed_access", "no_premium", "expired")

        @Volatile private var instance: UnplayableSources? = null

        fun get(context: Context): UnplayableSources =
            instance ?: synchronized(this) {
                instance ?: UnplayableSources(context.applicationContext).also { instance = it }
            }
    }
}
