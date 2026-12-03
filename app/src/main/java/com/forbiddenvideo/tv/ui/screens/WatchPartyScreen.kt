package com.forbiddenvideo.tv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import com.forbiddenvideo.tv.App
import com.forbiddenvideo.tv.data.AppSettings
import com.forbiddenvideo.tv.data.Meta
import com.forbiddenvideo.tv.data.PlaybackRequest
import com.forbiddenvideo.tv.party.PartyState
import com.forbiddenvideo.tv.ui.Muted
import com.forbiddenvideo.tv.ui.ScreenTitle
import com.forbiddenvideo.tv.ui.TextInputDialog
import com.forbiddenvideo.tv.ui.isAllowedForProfile

@Composable
fun WatchPartyScreen(onStartPlayback: () -> Unit) {
    val app = App.instance
    val party = app.party
    val state by party.state.collectAsState()
    val settings by app.settings.settings.collectAsState(initial = AppSettings())
    val profile by app.profiles.current.collectAsState()
    var entering by remember { mutableStateOf(false) }
    var joinRequested by remember { mutableStateOf(false) }
    var blocked by remember { mutableStateOf<String?>(null) }

    // Once the server confirms we're in the room, check the age rating and open the player.
    LaunchedEffect(state, joinRequested) {
        val room = state as? PartyState.InRoom ?: return@LaunchedEffect
        if (!joinRequested || room.isHost) return@LaunchedEffect
        joinRequested = false
        val m = room.media
        if (!isAllowedForProfile(m.metaId, m.rated, profile, settings.omdbApiKey)) {
            party.leave()
            blocked = "\"${m.name}\" isn't allowed on ${profile?.name}'s profile."
            return@LaunchedEffect
        }
        app.pendingPlayback = PlaybackRequest(
            meta = Meta(id = m.metaId, type = m.type, name = m.name, poster = m.poster),
            videoId = m.videoId, episodeLabel = m.episodeLabel, url = m.url, torrent = m.torrent, headers = m.headers,
            startPositionMs = room.positionMs, rated = m.rated, isPartyGuest = true,
        )
        onStartPlayback()
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 120.dp, vertical = 48.dp)) {
        ScreenTitle("Watch Party")
        Spacer(Modifier.height(16.dp))
        Text(
            "Watch the same movie or episode at the same time as friends on other TVs.\n\n" +
                "Host: open a title, pick a stream and press \"Watch Party\". You'll get a 6-character code.\n" +
                "Guests: press \"Join with code\" below and type the code. Play, pause and seeking stay in sync for everyone.",
            color = Muted, fontSize = 15.sp,
        )
        Spacer(Modifier.height(32.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(onClick = { party.clearError(); blocked = null; entering = true }) { Text("Join with code") }
            if (state is PartyState.InRoom) OutlinedButton(onClick = { party.leave() }) { Text("Leave current party") }
        }
        Spacer(Modifier.height(24.dp))
        when (val st = state) {
            PartyState.Connecting -> Text("Connecting…")
            is PartyState.Error -> Text(st.message, color = com.forbiddenvideo.tv.ui.Hazard)
            is PartyState.InRoom -> Text("In party ${st.code} · ${st.media.name} · ${st.members.size} watching")
            PartyState.Idle -> {}
        }
        blocked?.let { Text(it, color = com.forbiddenvideo.tv.ui.Hazard) }
        Spacer(Modifier.height(24.dp))
        Text("Server: ${settings.watchPartyServer}  (change in Settings → Watch Party)", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.width(1.dp))
    }

    if (entering) {
        TextInputDialog("Enter party code", hint = "e.g. K7P2QX", onDismiss = { entering = false }) { code ->
            entering = false
            if (code.isNotBlank()) {
                joinRequested = true
                party.join(settings.watchPartyServer, settings.displayName.ifBlank { profile?.name ?: "Guest" }, code)
            }
        }
    }
}
