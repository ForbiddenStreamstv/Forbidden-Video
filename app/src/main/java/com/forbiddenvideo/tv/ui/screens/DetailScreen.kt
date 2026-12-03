package com.forbiddenvideo.tv.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import com.forbiddenvideo.tv.data.MyListItem
import com.forbiddenvideo.tv.ui.TrailerPlayer
import kotlinx.coroutines.delay
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.forbiddenvideo.tv.App
import com.forbiddenvideo.tv.data.AppSettings
import com.forbiddenvideo.tv.data.ContentRating
import com.forbiddenvideo.tv.data.Meta
import com.forbiddenvideo.tv.data.PlaybackRequest
import com.forbiddenvideo.tv.data.RatingInfo
import com.forbiddenvideo.tv.data.StreamResult
import com.forbiddenvideo.tv.data.Video
import com.forbiddenvideo.tv.ui.AgeBadge
import com.forbiddenvideo.tv.ui.Background
import com.forbiddenvideo.tv.ui.CenterMessage
import com.forbiddenvideo.tv.ui.ImdbBadge
import com.forbiddenvideo.tv.ui.Muted
import com.forbiddenvideo.tv.ui.SectionHeader
import kotlinx.coroutines.launch

@Composable
fun DetailScreen(type: String, id: String, onPlay: () -> Unit) {
    val app = App.instance
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile by app.profiles.current.collectAsState()
    val settings by app.settings.settings.collectAsState(initial = AppSettings())
    val addons by app.addons.enabled.collectAsState(initial = null)

    val meta by produceState<Meta?>(null, addons, id) {
        addons?.let { value = app.addons.fetchMeta(it, type, id) ?: Meta(id = id, type = type, name = id) }
    }
    // first = finished loading, second = result (may be null when unknown)
    val ratingLoad by produceState<Pair<Boolean, RatingInfo?>>(false to null, id, settings.omdbApiKey) {
        value = true to app.ratings.lookup(id, settings.omdbApiKey)
    }
    val rating = ratingLoad.second

    val myList by remember(profile?.id) { app.profiles.myList(profile?.id ?: "none").flow }.collectAsState(initial = emptyList())

    // Trailer: full screen from the button, or in the background after the page sits idle.
    var fullTrailer by remember { mutableStateOf(false) }
    var idleTrailer by remember { mutableStateOf(false) }
    var trailerFailed by remember { mutableStateOf(false) }
    var waitForInput by remember { mutableStateOf(false) }   // after an idle trailer ends, wait for a key press
    var lastInput by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var selectedVideo by remember { mutableStateOf<Video?>(null) }
    var streams by remember { mutableStateOf<List<StreamResult>?>(null) }
    var loadingStreams by remember { mutableStateOf(false) }

    val m = meta ?: return CenterMessage("Loading…")
    if (profile?.isKids == true && !ratingLoad.first) return CenterMessage("Checking age rating…")

    // Kids profiles: block anything above the child's age rating.
    if (profile?.isKids == true && !ContentRating.isAllowed(profile, rating?.rated)) {
        CenterMessage("This title isn't available on ${profile?.name}'s profile.")
        return
    }

    val seasons = m.videos.orEmpty().mapNotNull { it.season }.distinct().sorted().let { s -> s.filter { it > 0 } + s.filter { it == 0 } }
    var season by remember(m.id) { mutableStateOf(seasons.firstOrNull()) }
    val isSeries = m.type == "series" && m.videos.orEmpty().isNotEmpty()
    val videoId = if (isSeries) selectedVideo?.id else m.id

    LaunchedEffect(videoId, addons) {
        val list = addons ?: return@LaunchedEffect
        if (videoId == null) { streams = null; return@LaunchedEffect }
        loadingStreams = true
        streams = null
        var result = app.addons.fetchStreams(list, m.type, videoId)
        if (settings.hideUnplayableStreams) result = result.filter { it.stream.canPlay(settings.debridReady) }
        if (settings.sortStreamsByQuality) result = result.sortedByDescending { it.stream.qualityScore }
        streams = result
        loadingStreams = false
    }

    val trailerId = m.trailerYoutubeId

    LaunchedEffect(lastInput, trailerId, settings.trailerAutoplay, settings.trailerDelaySec, fullTrailer, trailerFailed, waitForInput) {
        if (!settings.trailerAutoplay || trailerId == null || fullTrailer || trailerFailed || waitForInput) return@LaunchedEffect
        delay(settings.trailerDelaySec * 1000L)
        idleTrailer = true
    }
    BackHandler(enabled = fullTrailer) { fullTrailer = false }

    val uiAlpha by animateFloatAsState(if (idleTrailer) 0f else 1f, tween(700), label = "uiAlpha")
    val inMyList = myList.any { it.id == m.id }

    fun toggleMyList() {
        val pid = profile?.id ?: return
        scope.launch {
            if (inMyList) app.profiles.removeFromMyList(pid, m.id)
            else app.profiles.addToMyList(pid, MyListItem(m.id, m.type, m.name, m.poster))
            if (settings.traktSyncWatchlist) app.trakt.setWatchlist(pid, m.type, m.id, add = !inMyList)
        }
    }

    fun start(result: StreamResult, party: Boolean) {
        val s = result.stream
        val torrent = s.torrentSource()  // resolved to a direct link by the debrid service in the player
        val url = s.url.orEmpty()
        // Debrid results use the built-in player, which asks the debrid service for the link first.
        if (settings.player == "External" && !party && torrent == null) {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), "video/*")
                    .putExtra("title", m.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { Toast.makeText(context, "No external player installed", Toast.LENGTH_LONG).show() }
            return
        }
        val vid = videoId ?: return
        scope.launch {
            val resume = if (settings.resumePlayback && !party) app.profiles.resumePosition(profile?.id ?: "", vid) else 0L
            app.pendingPlayback = PlaybackRequest(
                meta = m, videoId = vid,
                episodeLabel = selectedVideo?.let { "S${it.season}E${it.episode} · ${it.label}" },
                url = url, headers = s.headers, torrent = torrent, startPositionMs = resume,
                rated = rating?.rated, addonId = result.addon.manifest.id, hostWatchParty = party,
            )
            onPlay()
        }
    }

    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { e ->
            // While the full-screen trailer plays, only Back works (it closes the trailer).
            if (fullTrailer) return@onPreviewKeyEvent e.key != Key.Back
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            lastInput = System.currentTimeMillis()
            waitForInput = false
            if (idleTrailer) { idleTrailer = false; true } else false   // first press only wakes the page
        },
    ) {
        (m.background ?: m.poster)?.let {
            AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        if (idleTrailer && trailerId != null) {
            TrailerPlayer(
                youtubeId = trailerId, muted = !settings.trailerSound, modifier = Modifier.fillMaxSize(),
                onEnded = { idleTrailer = false; waitForInput = true },
            )
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, Color(0xCC000000)))))
            Column(Modifier.align(Alignment.BottomStart).padding(48.dp)) {
                Text(m.name, style = MaterialTheme.typography.headlineMedium)
                Text("Press any button to return", color = Muted, fontSize = 12.sp)
            }
        }
        Box(Modifier.fillMaxSize().alpha(uiAlpha).background(Brush.horizontalGradient(listOf(Background, Background.copy(alpha = 0.92f), Background.copy(alpha = 0.6f)))))

        Row(Modifier.fillMaxSize().alpha(uiAlpha).padding(48.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            // Left: info + episodes
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Text(m.name, style = MaterialTheme.typography.displaySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    (m.imdbRating ?: rating?.imdbRating)?.let { ImdbBadge(it) }
                    rating?.rated?.let { AgeBadge(it) }
                    listOfNotNull(m.releaseInfo, m.runtime, m.genres?.take(3)?.joinToString(", ")).forEach {
                        Text(it, color = Muted, fontSize = 14.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                m.description?.let { Text(it, maxLines = if (isSeries) 3 else 6, overflow = TextOverflow.Ellipsis, color = com.forbiddenvideo.tv.ui.TextMain) }
                m.cast?.takeIf { it.isNotEmpty() }?.let {
                    Text("Cast: " + it.take(5).joinToString(", "), color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                }
                Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (trailerId != null) {
                        OutlinedButton(onClick = { idleTrailer = false; fullTrailer = true }) { Text("▶  Trailer") }
                    }
                    if (inMyList) Button(onClick = { toggleMyList() }) { Text("✓  In My List") }
                    else OutlinedButton(onClick = { toggleMyList() }) { Text("+  My List") }
                }

                if (isSeries) {
                    SectionHeader("Seasons")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(seasons) { s ->
                            val label = if (s == 0) "Specials" else "Season $s"
                            if (s == season) Button(onClick = {}) { Text(label) }
                            else OutlinedButton(onClick = { season = s; selectedVideo = null }) { Text(label) }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(Modifier.weight(1f)) {
                        items(m.videos.orEmpty().filter { it.season == season }.sortedBy { it.episode ?: 0 }, key = { it.id }) { v ->
                            ListItem(
                                selected = v.id == selectedVideo?.id,
                                onClick = { selectedVideo = v },
                                headlineContent = { Text("${v.episode ?: "?"}. ${v.label}", maxLines = 1) },
                                supportingContent = { Text(v.released?.take(10) ?: "", color = Muted, fontSize = 12.sp) },
                            )
                        }
                    }
                }
            }

            // Right: streams
            Column(Modifier.width(460.dp).fillMaxHeight()) {
                SectionHeader(if (isSeries && selectedVideo == null) "Pick an episode" else "Streams")
                when {
                    isSeries && selectedVideo == null -> Text("Choose an episode on the left to see its streams.", color = Muted)
                    loadingStreams -> Text("Asking your addons for streams…", color = Muted)
                    streams.isNullOrEmpty() -> Text(
                        "No streams found. Install an addon that provides streams for this title in Addons.",
                        color = Muted,
                    )
                    else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                        items(streams.orEmpty()) { r -> StreamRow(r, settings.debridReady, settings.debridService, onPlay = { start(r, false) }, onParty = { start(r, true) }) }
                    }
                }
            }
        }
        if (fullTrailer && trailerId != null) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                TrailerPlayer(
                    youtubeId = trailerId, muted = false, modifier = Modifier.fillMaxSize(),
                    onEnded = { fullTrailer = false; lastInput = System.currentTimeMillis() },
                )
                Text("Back to close", Modifier.align(Alignment.TopEnd).padding(24.dp), color = Muted, fontSize = 12.sp)
            }
        }
    }

}

@Composable
private fun StreamRow(r: StreamResult, debridReady: Boolean, debridService: String, onPlay: () -> Unit, onParty: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(com.forbiddenvideo.tv.ui.Panel.copy(alpha = 0.85f), androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).padding(12.dp)) {
        Text(r.addon.manifest.name + if (!r.stream.isTorrent) "" else if (debridReady) "  ·  via ${debridService.uppercase()}" else "  ·  TORRENT", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
        Text(r.stream.displayTitle, fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        if (r.stream.canPlay(debridReady)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPlay) { Text("Play") }
                OutlinedButton(onClick = onParty) { Text("Watch Party") }
            }
        } else {
            Text(
                if (r.stream.isTorrent) "Torrent result: needs a debrid service. Add one in Settings → Debrid."
                else "Not a video link this app can play (external page).",
                color = Muted, fontSize = 12.sp,
            )
        }
    }
}
