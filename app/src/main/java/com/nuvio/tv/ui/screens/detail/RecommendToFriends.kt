package com.nuvio.tv.ui.screens.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.nuvio.tv.core.friends.Friends
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.launch

/** Forbidden Video: pick friends and an optional ready-made note, then send this title to them. */
@Composable
fun RecommendToFriendsDialog(meta: Meta, onDismiss: () -> Unit) =
    RecommendToFriendsDialog(meta.id, meta.apiType, meta.name, meta.poster, onDismiss)

@Composable
fun RecommendToFriendsDialog(item: com.nuvio.tv.domain.model.MetaPreview, onDismiss: () -> Unit) =
    RecommendToFriendsDialog(item.id, item.apiType, item.name, item.poster, onDismiss)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecommendToFriendsDialog(id: String, type: String, name: String, poster: String?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var friends by remember { mutableStateOf<List<String>?>(null) }
    var nicknames by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var error by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var sentTo by remember { mutableStateOf<List<String>?>(null) }
    val picked = remember { mutableStateListOf<String>() }
    var note by remember { mutableStateOf<String?>(null) }
    val firstFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        Friends.list(context)
            .onSuccess { friends = it.friends; nicknames = it.nicknames }
            .onFailure { error = it.message; friends = emptyList() }
    }
    LaunchedEffect(friends, sentTo) {
        if (friends != null) firstFocus.requestFocusAfterFrames()
    }

    val cardColors = ButtonDefaults.colors(
        containerColor = NuvioTheme.colors.BackgroundCard,
        contentColor = NuvioTheme.colors.TextPrimary,
    )
    val pickedColors = ButtonDefaults.colors(
        containerColor = androidx.compose.ui.graphics.Color(0xFF8BFF4A),
        contentColor = androidx.compose.ui.graphics.Color.Black,
    )

    NuvioDialog(
        onDismiss = onDismiss,
        title = "Recommend to friends",
        subtitle = name,
        width = 560.dp,
    ) {
        val list = friends
        when {
            sentTo != null -> {
                Text("Sent to ${sentTo!!.joinToString(", ") { nicknames[it] ?: it }}. It shows up on their Friends page.")
                Button(onClick = onDismiss, modifier = Modifier.focusRequester(firstFocus)) { Text("Done") }
            }
            list == null -> Text("Loading your friends…")
            list.isEmpty() -> {
                Text(error ?: "You don't have any friends added yet. Add them from Friends in the side menu.")
                Button(onClick = onDismiss, modifier = Modifier.focusRequester(firstFocus)) { Text("Close") }
            }
            else -> {
                Column(
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                ) {
                    Text("Send to", color = NuvioTheme.colors.TextSecondary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                    ) {
                        list.forEachIndexed { index, name ->
                            val on = name in picked
                            Button(
                                onClick = { if (on) picked.remove(name) else picked.add(name) },
                                colors = if (on) pickedColors else cardColors,
                                modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (on) Icon(Icons.Default.Check, contentDescription = null)
                                    Text(nicknames[name] ?: name)
                                }
                            }
                        }
                    }
                    Text("Add a note (optional)", color = NuvioTheme.colors.TextSecondary)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                    ) {
                        Friends.QUICK_NOTES.forEach { option ->
                            val on = note == option
                            Button(
                                onClick = { note = if (on) null else option },
                                colors = if (on) pickedColors else cardColors,
                            ) { Text(option) }
                        }
                    }
                    error?.let { Text(it, color = NuvioTheme.colors.Error) }
                    Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                        Button(
                            onClick = {
                                if (sending || picked.isEmpty()) return@Button
                                sending = true
                                error = null
                                scope.launch {
                                    Friends.recommend(
                                        context, picked.toList(), id, type, name, poster, note,
                                    ).onSuccess { sentTo = it }.onFailure { error = it.message }
                                    sending = false
                                }
                            },
                            enabled = picked.isNotEmpty() && !sending,
                        ) { Text(if (sending) "Sending…" else "Send") }
                        Button(onClick = onDismiss, colors = cardColors) { Text("Cancel") }
                    }
                }
            }
        }
    }
}
