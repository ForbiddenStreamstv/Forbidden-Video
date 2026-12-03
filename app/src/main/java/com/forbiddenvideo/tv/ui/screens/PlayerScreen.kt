package com.forbiddenvideo.tv.ui.screens

import android.view.ViewGroup
import android.net.Uri
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.media3.common.MimeTypes
import androidx.tv.material3.Button
import com.forbiddenvideo.tv.data.AddonSubtitle
import com.forbiddenvideo.tv.data.Segments
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import androidx.tv.material3.Text
import com.forbiddenvideo.tv.App
import com.forbiddenvideo.tv.data.AppSettings
import com.forbiddenvideo.tv.data.HistoryItem
import com.forbiddenvideo.tv.data.PlaybackRequest
import com.forbiddenvideo.tv.party.PartyCommand
import com.forbiddenvideo.tv.party.PartyMedia
import com.forbiddenvideo.tv.party.PartyState
import com.forbiddenvideo.tv.ui.Muted
import com.forbiddenvideo.tv.debrid.LoadProgress
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.math.abs

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(onExit: () -> Unit) {
    val app = App.instance
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val start = remember { app.pendingPlayback }
    if (start == null) {
        LaunchedEffect(Unit) { onExit() }
        return
    }
    val settings: AppSettings = remember { runBlocking { app.settings.get() } }
    val profile by app.profiles.current.collectAsState()
    val partyState by app.party.state.collectAsState()
    val party = app.party

    var current by remember { mutableStateOf(start) }
    var notice by remember { mutableStateOf<String?>(null) }
    var debridProgress by remember { mutableStateOf<LoadProgress?>(null) }
    var torrentError by remember { mutableStateOf<String?>(null) }
    /** True from the moment a stream is handed to the player until its first frame shows. */
    var starting by remember { mutableStateOf(true) }
    /** Meta with backdrop + logo for the loading screen (Continue Watching / party entries only carry the poster). */
    var displayMeta by remember { mutableStateOf(start.meta) }
    /** Skip timestamps for the current episode / movie (IntroDB). */
    var segments by remember { mutableStateOf<Segments?>(null) }
    /** Which skip button is showing: "intro", "recap", "outro" or null. */
    var activeSkip by remember { mutableStateOf<String?>(null) }
    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    val skipFocus = remember { FocusRequester() }

    val exo = remember {
        ExoPlayer.Builder(context)
            .setSeekBackIncrementMs(settings.seekSeconds * 1000L)
            .setSeekForwardIncrementMs(settings.seekSeconds * 1000L)
            .build().apply {
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setPreferredAudioLanguage(settings.preferredAudioLanguage)
                    .setPreferredTextLanguage(settings.preferredSubtitleLanguage)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !settings.subtitlesEnabled)
                    .build()
            }
    }

    /** Player handed to the on-screen controls: user actions are also sent to the watch party. */
    val controlled = remember {
        object : ForwardingPlayer(exo) {
            override fun play() { super.play(); party.sendPlay(exo.currentPosition) }
            override fun pause() { super.pause(); party.sendPause(exo.currentPosition) }
            override fun setPlayWhenReady(playWhenReady: Boolean) {
                super.setPlayWhenReady(playWhenReady)
                if (playWhenReady) party.sendPlay(exo.currentPosition) else party.sendPause(exo.currentPosition)
            }
            override fun seekTo(positionMs: Long) { super.seekTo(positionMs); party.sendSeek(positionMs) }
            override fun seekTo(mediaItemIndex: Int, positionMs: Long) { super.seekTo(mediaItemIndex, positionMs); party.sendSeek(positionMs) }
            override fun seekBack() { super.seekBack(); party.sendSeek(exo.currentPosition) }
            override fun seekForward() { super.seekForward(); party.sendSeek(exo.currentPosition) }
        }
    }

    fun load(r: PlaybackRequest, autoplay: Boolean = true, subtitles: List<AddonSubtitle> = emptyList()) {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent("ForbiddenVideo/1.0")
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(r.headers)
        // Subtitles from addons are side-loaded; the player's subtitle button lists them by language.
        val subtitleConfigs = subtitles.map { s ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(s.url))
                .setMimeType(subtitleMime(s.url))
                .setLanguage(s.lang)
                .setLabel(languageLabel(s.lang))
                .build()
        }
        val item = MediaItem.Builder().setUri(r.url).setSubtitleConfigurations(subtitleConfigs).build()
        val source = DefaultMediaSourceFactory(http).createMediaSource(item)
        starting = true
        exo.setMediaSource(source, r.startPositionMs)
        exo.prepare()
        exo.playWhenReady = autoplay
    }

    /** Plays a request; torrent results are first turned into a direct link by the user's debrid service (no peer-to-peer). */
    suspend fun open(r: PlaybackRequest, autoplay: Boolean = true): Unit = coroutineScope {
        segments = null
        activeSkip = null
        // Fetched alongside the stream so they never delay playback by more than a few seconds.
        val subs = async { if (settings.addonSubtitles) pickSubtitles(app, r, settings) else emptyList() }
        scope.launch { segments = app.introDb.segments(r.videoId, isMovie = r.meta.type != "series") }

        val torrent = r.torrent
        if (torrent == null) { load(r, autoplay, subs.await()); return@coroutineScope }
        torrentError = null
        debridProgress = LoadProgress("Checking ${settings.debridService}…")
        try {
            val directUrl = app.debrid.resolve(torrent, settings) { p -> debridProgress = p }
            debridProgress = null
            load(r.copy(url = directUrl), autoplay, subs.await())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            debridProgress = null
            torrentError = e.message ?: "Your debrid service couldn't play this stream."
        }
        Unit
    }

    fun saveProgress() {
        val r = current
        if (exo.duration <= 0) return
        val item = HistoryItem(
            metaId = r.meta.id, type = r.meta.type, name = r.meta.name, poster = r.meta.poster,
            videoId = r.videoId, episodeLabel = r.episodeLabel, streamUrl = r.url, torrent = r.torrent, headers = r.headers,
            positionMs = exo.currentPosition, durationMs = exo.duration,
        )
        val profileId = profile?.id ?: return
        app.appScope.launch { app.profiles.saveProgress(profileId, item) }
    }

    /** Finds the next episode, asks addons for streams and keeps playing (same addon preferred). */
    suspend fun playNextEpisode(): Boolean {
        val r = current
        if (r.meta.type != "series") return false
        val episodes = (r.meta.videos ?: displayMeta.videos).orEmpty()
            .filter { (it.season ?: 0) > 0 }
            .sortedWith(compareBy({ it.season }, { it.episode }))
        val idx = episodes.indexOfFirst { it.id == r.videoId }
        val next = episodes.getOrNull(idx + 1) ?: return false
        notice = "Up next: S${next.season}E${next.episode} · ${next.label}"
        val addons = app.addons.enabled.first()
        val streams = app.addons.fetchStreams(addons, "series", next.id).filter { it.stream.canPlay(settings.debridReady) }
        val pick = streams.firstOrNull { it.addon.manifest.id == r.addonId } ?: streams.firstOrNull() ?: return false
        current = r.copy(
            videoId = next.id, episodeLabel = "S${next.season}E${next.episode} · ${next.label}",
            url = pick.stream.url.orEmpty(), torrent = pick.stream.torrentSource(), headers = pick.stream.headers,
            startPositionMs = 0, addonId = pick.addon.manifest.id,
        )
        open(current)
        delay(4000); notice = null
        return true
    }

    LaunchedEffect(start.meta.id) {
        if (start.meta.logo == null || start.meta.background == null) {
            val full = runCatching { app.addons.fetchMeta(app.addons.enabled.first(), start.meta.type, start.meta.id) }.getOrNull()
            if (full != null) displayMeta = full
        }
    }

    // Start playback (and the watch party room when hosting).
    LaunchedEffect(Unit) {
        val guestRoom = party.inRoom
        if (start.isPartyGuest && guestRoom != null) {
            open(start, autoplay = guestRoom.playing)
        } else {
            open(start)
        }
        if (start.hostWatchParty) {
            party.create(
                serverUrl = settings.watchPartyServer,
                name = settings.displayName.ifBlank { profile?.name ?: "Host" },
                media = PartyMedia(
                    metaId = start.meta.id, type = start.meta.type, name = start.meta.name, poster = start.meta.poster,
                    videoId = start.videoId, episodeLabel = start.episodeLabel, url = start.url,
                    torrent = start.torrent, headers = start.headers, rated = start.rated,
                ),
            )
        }
    }

    // Apply play/pause/seek coming from other people in the party (on the raw player, so nothing is echoed back).
    LaunchedEffect(Unit) {
        party.commands.collect { cmd ->
            when (cmd) {
                is PartyCommand.Play -> { if (abs(exo.currentPosition - cmd.positionMs) > 1500) exo.seekTo(cmd.positionMs); exo.play() }
                is PartyCommand.Pause -> { exo.pause(); exo.seekTo(cmd.positionMs) }
                is PartyCommand.Seek -> exo.seekTo(cmd.positionMs)
                is PartyCommand.Heartbeat -> {
                    if (abs(exo.currentPosition - cmd.positionMs) > 2500) exo.seekTo(cmd.positionMs)
                    if (cmd.playing != exo.playWhenReady) exo.playWhenReady = cmd.playing
                }
            }
        }
    }

    // Host sends its position every 5 s so guests stay in sync; everyone saves progress every 15 s.
    LaunchedEffect(Unit) {
        var tick = 0
        while (isActive) {
            delay(5000)
            party.sendHeartbeat(exo.currentPosition, exo.playWhenReady)
            if (++tick % 3 == 0) saveProgress()
        }
    }

    // Watches the position for intro / recap / credits (IntroDB timestamps).
    LaunchedEffect(Unit) {
        val autoSkipped = mutableSetOf<String>()
        while (isActive) {
            delay(500)
            val seg = segments
            val pos = exo.currentPosition
            val kind = when {
                seg == null || settings.skipSegments == "Off" && settings.nextEpisodeAtCredits.not() -> null
                settings.skipSegments != "Off" && seg.intro != null && pos in seg.intro -> "intro"
                settings.skipSegments != "Off" && seg.recap != null && pos in seg.recap -> "recap"
                settings.nextEpisodeAtCredits && current.meta.type == "series" && party.inRoom == null &&
                    seg.outro != null && pos in seg.outro -> "outro"
                else -> null
            }
            if (kind != null && kind != "outro" && settings.skipSegments == "Skip automatically") {
                val key = current.videoId + kind
                if (key !in autoSkipped) {
                    autoSkipped += key
                    val end = if (kind == "intro") seg!!.intro!!.endMs else seg!!.recap!!.endMs
                    controlled.seekTo(end)
                    notice = if (kind == "intro") "Skipped intro" else "Skipped recap"
                    launch { delay(2500); notice = null }
                }
                continue
            }
            if (kind != activeSkip) {
                activeSkip = kind
                if (kind == null) playerView?.requestFocus()
            }
        }
    }

    DisposableEffect(Unit) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    saveProgress()
                    if (settings.autoplayNextEpisode && party.inRoom == null) {
                        scope.launch { if (!playNextEpisode()) onExit() }
                    }
                }
            }
            override fun onRenderedFirstFrame() { starting = false }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                // Trakt: "start" when playing, "pause" when paused.
                val pid = profile?.id ?: return
                if (!settings.traktScrobble || exo.duration <= 0) return
                val pct = exo.currentPosition * 100.0 / exo.duration
                val vid = current.videoId
                scope.launch { app.trakt.scrobble(pid, if (isPlaying) "start" else "pause", vid, pct) }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                starting = false
                notice = "Playback error: ${error.errorCodeName}. Try a different stream."
            }
        }
        exo.addListener(listener)
        onDispose {
            saveProgress()
            // Trakt: "stop" — at 80%+ Trakt marks it as watched.
            val pid = profile?.id
            if (pid != null && settings.traktScrobble && exo.duration > 0) {
                val pct = exo.currentPosition * 100.0 / exo.duration
                val vid = current.videoId
                app.appScope.launch { app.trakt.scrobble(pid, "stop", vid, pct) }
            }
            exo.removeListener(listener)
            exo.release()
        }
    }

    BackHandler {
        saveProgress()
        if (party.inRoom != null) party.leave()
        onExit()
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    player = controlled
                    keepScreenOn = true
                    useController = true
                    setShowSubtitleButton(true)
                    controllerShowTimeoutMs = 4000
                    subtitleView?.setFractionalTextSize(
                        when (settings.subtitleSize) {
                            "Small" -> SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 0.8f
                            "Large" -> SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 1.35f
                            else -> SubtitleView.DEFAULT_TEXT_SIZE_FRACTION
                        }
                    )
                    isFocusable = true
                    isFocusableInTouchMode = true
                    post { requestFocus() }
                    playerView = this
                }
            },
        )

        // Skip intro / recap, or "Next episode" when the credits start.
        activeSkip?.let { kind ->
            Button(
                onClick = {
                    val seg = segments
                    when (kind) {
                        "intro" -> seg?.intro?.let { controlled.seekTo(it.endMs) }
                        "recap" -> seg?.recap?.let { controlled.seekTo(it.endMs) }
                        "outro" -> scope.launch { saveProgress(); playNextEpisode() }
                    }
                    activeSkip = null
                },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = 110.dp).focusRequester(skipFocus),
            ) {
                Text(
                    when (kind) { "intro" -> "Skip Intro"; "recap" -> "Skip Recap"; else -> "Next Episode" },
                    fontSize = 16.sp,
                )
            }
            LaunchedEffect(kind) { runCatching { skipFocus.requestFocus() } }
        }

        (partyState as? PartyState.InRoom)?.let { room ->
            Column(
                Modifier.align(Alignment.TopEnd).padding(24.dp)
                    .background(Color(0xB3000000), RoundedCornerShape(10.dp)).padding(12.dp),
            ) {
                Text("Watch Party · code ${room.code}", fontSize = 16.sp)
                Text(if (room.isHost) "You're hosting" else "Joined as guest", color = Muted, fontSize = 12.sp)
                Text(room.members.joinToString(", "), color = Muted, fontSize = 12.sp)
            }
        }
        if (partyState is PartyState.Connecting) {
            Text("Creating watch party…", Modifier.align(Alignment.TopEnd).padding(24.dp))
        }
        (partyState as? PartyState.Error)?.let {
            Text(it.message, Modifier.align(Alignment.TopEnd).padding(24.dp), color = com.forbiddenvideo.tv.ui.Hazard)
        }
        val tp = debridProgress
        when {
            tp != null -> StreamLoadingScreen(current, displayMeta, tp, settings.showLoadingStatus)
            starting && torrentError == null && settings.showLoadingScreen ->
                StreamLoadingScreen(current, displayMeta, null, settings.showLoadingStatus)
        }
        torrentError?.let {
            Column(Modifier.align(Alignment.Center).background(com.forbiddenvideo.tv.ui.Panel, RoundedCornerShape(14.dp)).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Couldn't play this stream", fontSize = 20.sp)
                Text(it, color = Muted, modifier = Modifier.padding(top = 8.dp))
                Text("Press Back and pick another stream.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp))
            }
        }
        notice?.let {
            Text(it, Modifier.align(Alignment.BottomCenter).padding(48.dp)
                .background(Color(0xB3000000), RoundedCornerShape(8.dp)).padding(12.dp))
        }
    }
}


/** Subtitles from addons: preferred language first, at most 3 per language and 30 in total. */
private suspend fun pickSubtitles(app: App, r: PlaybackRequest, s: AppSettings): List<AddonSubtitle> {
    val all = withTimeoutOrNull(6_000) {
        app.addons.fetchSubtitles(app.addons.enabled.first(), r.meta.type, r.videoId)
    }.orEmpty()
    val preferred = s.preferredSubtitleLanguage
    return all.groupBy { it.lang }
        .flatMap { (_, list) -> list.take(3) }
        .sortedByDescending { java.util.Locale(it.lang).language == java.util.Locale(preferred).language || it.lang.startsWith(preferred) }
        .take(30)
}

private fun subtitleMime(url: String): String = when (url.substringBefore('?').substringAfterLast('.').lowercase()) {
    "vtt" -> MimeTypes.TEXT_VTT
    "ass", "ssa" -> MimeTypes.TEXT_SSA
    "ttml", "dfxp", "xml" -> MimeTypes.APPLICATION_TTML
    else -> MimeTypes.APPLICATION_SUBRIP   // OpenSubtitles links have no extension and serve SRT
}

private fun languageLabel(code: String): String =
    java.util.Locale(code).displayLanguage.takeIf { it.isNotBlank() && it != code }?.replaceFirstChar { it.uppercase() } ?: code
