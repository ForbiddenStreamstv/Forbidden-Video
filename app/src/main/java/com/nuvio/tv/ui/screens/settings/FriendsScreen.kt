package com.nuvio.tv.ui.screens.settings

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import com.nuvio.tv.core.friends.Friends
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Forbidden Video: the Friends page opened from the side dock. */
@Composable
fun FriendsScreen(onOpenTitle: (id: String, type: String) -> Unit) {
    val badgeContext = LocalContext.current
    LaunchedEffect(Unit) { com.nuvio.tv.core.friends.FriendsBadge.markSeen(badgeContext) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocusAfterFrames(3) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(NuvioTheme.colors.Background)
            .padding(horizontal = 48.dp, vertical = 32.dp),
        contentAlignment = Alignment.TopStart,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            FriendsSettingsContent(initialFocusRequester = focus, onOpenTitle = onOpenTitle)
        }
    }
}

/**
 * Forbidden Video: when the app opens (or the profile changes), a pop-up for each friend request
 * the profile hasn't been shown yet: Accept, Decline or Later. Later keeps it in Friends.
 */
@Composable
fun FriendRequestPopup(profileKey: Any?, enabled: Boolean, onOpenFriends: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var queue by remember { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }

    // Forbidden Video: keep the dock's Friends bubble up to date (now, then every 5 minutes).
    LaunchedEffect(profileKey, enabled) {
        if (!enabled) return@LaunchedEffect
        delay(3000)
        while (true) {
            com.nuvio.tv.core.friends.FriendsBadge.refresh(context)
            delay(5 * 60_000L)
        }
    }
    LaunchedEffect(profileKey, enabled) {
        queue = emptyList()
        if (!enabled || !Friends.isAvailable(context)) return@LaunchedEffect
        delay(2500) // let Home settle first
        val incoming = Friends.list(context).getOrNull()?.incoming.orEmpty()
        val seen = seenRequests(context)
        queue = incoming.filter { it !in seen }
    }

    val name = queue.firstOrNull() ?: return
    fun next() {
        markSeen(context, name)
        queue = queue.drop(1)
    }
    val focus = remember(name) { FocusRequester() }
    LaunchedEffect(name) { focus.requestFocusAfterFrames() }
    NuvioDialog(
        onDismiss = { next() },
        title = "New friend request",
        subtitle = "$name wants to be your friend on Forbidden Video.",
        width = 520.dp,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            Button(
                onClick = {
                    if (busy) return@Button
                    busy = true
                    scope.launch { Friends.respond(context, name, true); busy = false; next() }
                },
                modifier = Modifier.focusRequester(focus),
            ) { Text("Accept") }
            Button(
                onClick = {
                    if (busy) return@Button
                    busy = true
                    scope.launch { Friends.respond(context, name, false); busy = false; next() }
                },
                colors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, contentColor = NuvioTheme.colors.TextPrimary),
            ) { Text("Decline") }
            Button(
                onClick = { next() },
                colors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, contentColor = NuvioTheme.colors.TextPrimary),
            ) { Text("Later") }
        }
        Button(
            onClick = { next(); onOpenFriends() },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, contentColor = NuvioTheme.colors.TextSecondary),
        ) { Text("Open Friends") }
    }
}

private const val PREFS = "forbidden_friends"
private const val KEY_SEEN = "seen_requests"
private fun seenRequestsKey(context: Context): String =
    com.nuvio.tv.core.friends.Friends.activeProfileId(context).let { if (it <= 1) KEY_SEEN else "${KEY_SEEN}_p$it" }

private fun seenRequests(context: Context): Set<String> =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(seenRequestsKey(context), emptySet()).orEmpty()

private fun markSeen(context: Context, name: String) {
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val next = (prefs.getStringSet(seenRequestsKey(context), emptySet()).orEmpty() + name).toList().takeLast(300).toSet()
    prefs.edit().putStringSet(seenRequestsKey(context), next).apply()
}
