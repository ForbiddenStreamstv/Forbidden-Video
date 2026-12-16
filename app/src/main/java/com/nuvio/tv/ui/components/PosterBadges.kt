package com.nuvio.tv.ui.components

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Text
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.domain.model.MetaPreview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Forbidden Video poster badges: a tag on top ("#8 Today", "In Cinema", "New Movie"/"New Show")
 * and, along the bottom, the age rating plus "Genre · ★ 6.7". Works on any addon's posters.
 *
 * Facts the addon already sends (age rating, genre, IMDb rating) are used first; the rest come from
 * the website (`POST /api/badges`, needs the Forbidden Video account), asked for in batches and kept
 * on the TV for a day. Can be turned off in Settings → Layout ("Poster badges").
 */
object PosterBadgeStore {
    data class Badge(val cert: String, val rating: Float?, val genre: String, val year: String, val tag: String?)

    private const val PREFS = "forbidden_poster_badges"
    // Off by default since posters come styled from Posters+ (FORBIDDEN_POSTER_PATTERN).
    private const val KEY_ENABLED = "enabled_v2"
    private const val KEEP_MS = 24L * 3600 * 1000
    private const val BATCH = 40

    private val badges = mutableStateMapOf<String, Badge>()
    private val asked: MutableSet<String> = java.util.Collections.newSetFromMap(ConcurrentHashMap())
    private val queue = Channel<Pair<String, String>>(Channel.UNLIMITED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var app: Context? = null
    @Volatile private var http: OkHttpClient? = null

    var enabled by mutableStateOf(false)
        private set

    fun init(context: Context) {
        if (app != null) return
        synchronized(this) {
            if (app != null) return
            val c = context.applicationContext
            enabled = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)
            http = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .addInterceptor(com.nuvio.tv.core.fvaccount.SiteAuthInterceptor(c))
                .build()
            app = c
            scope.launch { worker() }
        }
    }

    fun setEnabled(context: Context, on: Boolean) {
        init(context)
        enabled = on
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, on).apply()
    }

    fun badge(id: String): Badge? = badges[id]

    /** Asks for [id]'s badge (once per app run) unless it's already known. */
    fun request(id: String, type: String) {
        if (!isLookupId(id) || badges.containsKey(id) || !asked.add(id)) return
        queue.trySend(id to type)
    }

    private suspend fun worker() {
        while (true) {
            val first = queue.receive()
            val batch = mutableListOf(first)
            // Gather the rest of the row that's being drawn right now.
            withTimeoutOrNull(250) {
                while (batch.size < BATCH) batch += queue.receive()
            }
            val fromDisk = batch.filter { (id, _) -> loadFromDisk(id) }
            val missing = batch - fromDisk.toSet()
            if (missing.isNotEmpty()) fetch(missing)
        }
    }

    private fun prefs() = app?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun loadFromDisk(id: String): Boolean {
        val raw = prefs()?.getString("b_$id", null) ?: return false
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return false
        if (System.currentTimeMillis() - o.optLong("at") > KEEP_MS) return false
        badges[id] = parse(o)
        return true
    }

    private suspend fun fetch(items: List<Pair<String, String>>) {
        val client = http ?: return
        val site = BuildConfig.ACCOUNT_SITE_URL.trimEnd('/')
        if (!site.startsWith("http")) return
        val body = JSONObject().put("items", JSONArray().apply {
            items.forEach { (id, type) -> put(JSONObject().put("id", id).put("type", type)) }
        }).toString()
        val answer = withContext(Dispatchers.IO) {
            runCatching {
                client.newCall(
                    Request.Builder().url("$site/api/badges")
                        .post(body.toRequestBody("application/json".toMediaType())).build()
                ).execute().use { r -> if (r.isSuccessful) JSONObject(r.body?.string().orEmpty()) else null }
            }.getOrNull()
        }
        val found = answer?.optJSONObject("badges")
        val now = System.currentTimeMillis()
        val edit = prefs()?.edit()
        items.forEach { (id, _) ->
            val o = found?.optJSONObject(id)
            if (o != null) {
                badges[id] = parse(o)
                edit?.putString("b_$id", JSONObject(o.toString()).put("at", now).toString())
            } else {
                // Not looked up yet (or no answer): try again in a minute.
                scope.launch { delay(60_000); asked.remove(id) }
            }
        }
        edit?.apply()
    }

    private fun parse(o: JSONObject) = Badge(
        cert = o.optString("cert"),
        rating = if (o.isNull("rating")) null else o.optDouble("rating").toFloat().takeIf { !it.isNaN() && it > 0f },
        genre = o.optString("genre"),
        year = o.optString("year"),
        tag = if (o.isNull("tag")) null else o.optString("tag").ifBlank { null },
    )

    private fun isLookupId(id: String) = id.matches(Regex("tt\\d{3,10}")) || id.matches(Regex("tmdb:\\d{1,10}"))
}

private val RIBBON_BLUE = Color(0xFF6FB2FF)
private val YEAR_REGEX = Regex("(19|20)\\d{2}")

/**
 * Draws the badges over a poster (call inside the poster's Box, after the image): age rating as an
 * outlined chip top-left, the tag as a black ribbon with blue edges across the top-right corner, and
 * "Genre · Year" along the bottom.
 */
@Composable
fun BoxScope.PosterBadgeOverlay(item: MetaPreview) {
    val context = LocalContext.current
    PosterBadgeStore.init(context)
    if (!PosterBadgeStore.enabled) return
    val id = item.imdbId?.takeIf { it.startsWith("tt") } ?: item.id
    LaunchedEffect(id) { PosterBadgeStore.request(id, item.apiType) }
    val b = PosterBadgeStore.badge(id)

    val cert = item.ageRating?.takeIf { it.isNotBlank() } ?: b?.cert?.takeIf { it.isNotBlank() }
    val genre = item.genres.firstOrNull()?.takeIf { it.isNotBlank() } ?: b?.genre?.takeIf { it.isNotBlank() }
    val year = item.releaseInfo?.let { YEAR_REGEX.find(it)?.value } ?: b?.year?.takeIf { it.length == 4 }
    val tag = b?.tag
    val bottomLine = listOfNotNull(genre, year).joinToString(" · ")
    if (tag == null && cert == null && bottomLine.isEmpty()) return

    BoxWithConstraints(modifier = Modifier.matchParentSize().zIndex(1.7f)) {
        val w = maxWidth
        if (bottomLine.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val gradient = Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Transparent,
                                0.66f to Color.Transparent,
                                1.0f to Color.Black.copy(alpha = 0.82f)
                            )
                        )
                        onDrawBehind { drawRect(gradient) }
                    }
            )
            Text(
                text = bottomLine,
                color = Color(0xFFE4E4E4),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 6.dp, bottom = 10.dp)
            )
        }
        if (cert != null) {
            Text(
                text = cert,
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 7.dp, top = 7.dp)
                    .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(5.dp))
                    .border(1.5.dp, Color.White, RoundedCornerShape(5.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            )
        }
        if (tag != null) {
            // Ribbon across the top-right corner, like a "Blockbuster" sash.
            val corner = w * 0.7f
            val band = 20.dp
            val inset = corner * 0.40f
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(corner)
                    .clipToBounds()
            ) {
                val length = corner * 1.8f
                Box(
                    modifier = Modifier
                        .offset(x = corner - inset - length / 2, y = inset - band / 2)
                        .requiredWidth(length)
                        .height(band)
                        .rotate(45f)
                        .drawBehind {
                            drawRect(Color.Black.copy(alpha = 0.92f))
                            val line = 1.5.dp.toPx()
                            drawRect(RIBBON_BLUE, size = androidx.compose.ui.geometry.Size(size.width, line))
                            drawRect(
                                RIBBON_BLUE,
                                topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - line),
                                size = androidx.compose.ui.geometry.Size(size.width, line)
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tag,
                        color = Color.White,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
