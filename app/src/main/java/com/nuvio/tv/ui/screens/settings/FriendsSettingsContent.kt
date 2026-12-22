package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import com.nuvio.tv.ui.screens.account.InputField
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.launch

private sealed interface FriendAction {
    data object Add : FriendAction
    data class Incoming(val name: String) : FriendAction
    data class Outgoing(val name: String) : FriendAction
    data class Friend(val name: String) : FriendAction
    data class Rename(val name: String) : FriendAction
    data object ChooseName : FriendAction
}

/** Forbidden Video: Settings → Friends (add by username, answer requests, remove friends). */
@Composable
internal fun FriendsSettingsContent(
    initialFocusRequester: FocusRequester? = null,
    // Friends page in the dock: each friend's recommendations under their name.
    onOpenTitle: ((id: String, type: String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var lists by remember { mutableStateOf<Friends.Lists?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var action by remember { mutableStateOf<FriendAction?>(null) }
    var busy by remember { mutableStateOf(false) }

    var recs by remember { mutableStateOf<List<Friends.Rec>>(emptyList()) }
    var sentRecs by remember { mutableStateOf<List<Friends.Rec>>(emptyList()) }
    LaunchedEffect(Unit) {
        Friends.list(context).onSuccess { lists = it }.onFailure { message = it.message; lists = Friends.Lists() }
        if (onOpenTitle != null) {
            Friends.recommendations(context).onSuccess { recs = it }
            Friends.sent(context).onSuccess { sentRecs = it }
        }
    }

    fun run(block: suspend () -> Result<Friends.Lists>, done: String? = null) {
        busy = true
        scope.launch {
            block().onSuccess { lists = it; message = done }.onFailure { message = it.message }
            busy = false
            action = null
        }
    }

    val firstModifier = if (initialFocusRequester != null) Modifier.focusRequester(initialFocusRequester) else Modifier
    val current = lists ?: Friends.Lists()

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
    ) {
        SettingsDetailHeader(
            title = "Friends",
            subtitle = "Add friends by their Forbidden Video username. Movies and shows your friends send you show up under their name on the Friends page.",
        )
        // Forbidden Video: each adult profile has its own friends. A non-main profile first chooses
        // the name its friends add it by.
        if (current.needsName) {
            SettingsGroupCard {
                SettingsActionRow(
                    title = "Choose your friends name",
                    subtitle = message ?: "This profile has its own friends. Pick the name friends add you by.",
                    onClick = { action = FriendAction.ChooseName },
                    leadingIcon = Icons.Default.Person,
                    modifier = firstModifier,
                )
            }
        } else SettingsGroupCard {
            SettingsActionRow(
                title = "Add a friend",
                subtitle = message ?: "Send a friend request by username",
                onClick = { action = FriendAction.Add },
                leadingIcon = Icons.Default.PersonAdd,
                modifier = firstModifier,
            )
            if (current.me.isNotBlank()) {
                val main = Friends.isMainProfile(context)
                SettingsActionRow(
                    title = "Your friends name: ${current.me}",
                    subtitle = if (main) "Friends add this profile by your account username" else "Friends add this profile by this name. Select to change it.",
                    onClick = { if (!main) action = FriendAction.ChooseName },
                    leadingIcon = Icons.Default.Person,
                )
            }
        }
        if (lists == null) {
            Text("Loading…", color = NuvioTheme.colors.TextSecondary)
        }
        if (current.incoming.isNotEmpty()) {
            SettingsGroupCard(title = "Friend requests") {
                current.incoming.forEach { name ->
                    SettingsActionRow(
                        title = name,
                        subtitle = "Wants to be your friend",
                        value = "Answer",
                        onClick = { action = FriendAction.Incoming(name) },
                        leadingIcon = Icons.Default.PersonAdd,
                    )
                }
            }
        }
        if (current.friends.isNotEmpty() || lists != null) {
            SettingsGroupCard(title = "Your friends (${current.friends.size})") {
                if (current.friends.isEmpty()) {
                    Text("No friends yet.", color = NuvioTheme.colors.TextSecondary)
                }
                current.friends.forEach { name ->
                    val fromFriend = recs.filter { it.from.equals(name, ignoreCase = true) }
                    val shown = current.displayName(name)
                    SettingsActionRow(
                        title = shown,
                        subtitle = listOfNotNull(
                            name.takeIf { shown != name }?.let { "@$it" },
                            if (onOpenTitle != null && fromFriend.isNotEmpty()) "${fromFriend.size} recommended" else null,
                        ).joinToString(" · ").ifBlank { null },
                        onClick = { action = FriendAction.Friend(name) },
                        leadingIcon = Icons.Default.Person,
                    )
                    if (onOpenTitle != null) {
                        FriendRecommendationRows(
                            recs = fromFriend,
                            onOpenTitle = onOpenTitle,
                            onRemove = { rec ->
                                scope.launch {
                                    Friends.dismiss(context, rec.rid)
                                        .onSuccess { recs = recs.filter { it.rid != rec.rid } }
                                        .onFailure { message = it.message }
                                }
                            },
                            onReact = { rec, reaction ->
                                recs = recs.map { if (it.rid == rec.rid) it.copy(reaction = reaction) else it }
                                scope.launch {
                                    Friends.react(context, rec.rid, reaction).onFailure { message = it.message }
                                }
                            },
                        )
                        SentToFriendRow(
                            sent = sentRecs.filter { it.to.equals(name, ignoreCase = true) },
                            onOpenTitle = onOpenTitle,
                        )
                    }
                }
            }
        }
        if (current.outgoing.isNotEmpty()) {
            SettingsGroupCard(title = "Waiting for an answer") {
                current.outgoing.forEach { name ->
                    SettingsActionRow(
                        title = name,
                        subtitle = "Request sent",
                        onClick = { action = FriendAction.Outgoing(name) },
                        leadingIcon = Icons.Default.HourglassEmpty,
                    )
                }
            }
        }
    }

    when (val a = action) {
        null -> Unit
        FriendAction.Add -> AddFriendDialog(
            busy = busy,
            onDismiss = { action = null },
            onSend = { username ->
                busy = true
                scope.launch {
                    Friends.request(context, username)
                        .onSuccess { (status, l) ->
                            lists = l
                            message = if (status == "friends") "You and ${username.trim().lowercase()} are now friends"
                            else "Request sent to ${username.trim().lowercase()}"
                            action = null
                        }
                        .onFailure { message = it.message; action = null }
                    busy = false
                }
            },
        )
        is FriendAction.Incoming -> ChoiceDialog(
            title = a.name,
            subtitle = "${a.name} wants to be your friend.",
            options = listOf(
                "Accept" to { run({ Friends.respond(context, a.name, true) }, "You and ${a.name} are now friends") },
                "Decline" to { run({ Friends.respond(context, a.name, false) }) },
            ),
            onDismiss = { action = null },
        )
        is FriendAction.Outgoing -> ChoiceDialog(
            title = a.name,
            subtitle = "Your friend request hasn't been answered yet.",
            options = listOf("Cancel request" to { run({ Friends.remove(context, a.name) }) }),
            onDismiss = { action = null },
        )
        is FriendAction.Friend -> ChoiceDialog(
            title = current.displayName(a.name),
            subtitle = if (current.displayName(a.name) != a.name) "Username: ${a.name}" else "What do you want to do?",
            options = listOf(
                "Change name" to { action = FriendAction.Rename(a.name) },
                "Remove friend" to { run({ Friends.remove(context, a.name) }, "Removed ${current.displayName(a.name)}") },
            ),
            onDismiss = { action = null },
        )
        FriendAction.ChooseName -> ChooseNameDialog(
            current = current.me.takeIf { !current.needsName }.orEmpty(),
            busy = busy,
            onDismiss = { action = null },
            onSave = { name ->
                busy = true
                scope.launch {
                    Friends.setHandle(context, name)
                        .onSuccess {
                            message = "Your friends name is $it"
                            action = null
                            Friends.list(context).onSuccess { l -> lists = l }
                        }
                        .onFailure { message = it.message; action = null }
                    busy = false
                }
            },
        )
        is FriendAction.Rename -> RenameFriendDialog(
            username = a.name,
            current = current.nicknames[a.name].orEmpty(),
            busy = busy,
            onDismiss = { action = null },
            onSave = { nickname -> run({ Friends.setNickname(context, a.name, nickname) }) },
        )
    }
}

@Composable
private fun AddFriendDialog(busy: Boolean, onDismiss: () -> Unit, onSend: (String) -> Unit) {
    var username by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocusAfterFrames() }
    NuvioDialog(onDismiss = onDismiss, title = "Add a friend", subtitle = "Type their Forbidden Video username.", width = 520.dp) {
        InputField(
            value = username,
            onValueChange = { username = it.take(32) },
            placeholder = "Username",
            onImeAction = { if (username.isNotBlank() && !busy) onSend(username) },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            Button(onClick = { if (username.isNotBlank() && !busy) onSend(username) }, enabled = username.isNotBlank() && !busy) {
                Text(if (busy) "Sending…" else "Send request")
            }
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, contentColor = NuvioTheme.colors.TextPrimary),
            ) { Text("Cancel") }
        }
    }
}

@Composable
private fun ChooseNameDialog(current: String, busy: Boolean, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(current) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocusAfterFrames() }
    NuvioDialog(
        onDismiss = onDismiss,
        title = "Your friends name",
        subtitle = "Friends add this profile by this name. 3–32 letters, numbers, dots, dashes or underscores.",
        width = 520.dp,
    ) {
        InputField(
            value = name,
            onValueChange = { name = it.take(32) },
            placeholder = "Name",
            onImeAction = { if (name.isNotBlank() && !busy) onSave(name) },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            Button(onClick = { if (name.isNotBlank() && !busy) onSave(name) }, enabled = name.isNotBlank() && !busy) {
                Text(if (busy) "Saving…" else "Save")
            }
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, contentColor = NuvioTheme.colors.TextPrimary),
            ) { Text("Cancel") }
        }
    }
}

@Composable
private fun RenameFriendDialog(
    username: String,
    current: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var nickname by remember { mutableStateOf(current) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocusAfterFrames() }
    NuvioDialog(
        onDismiss = onDismiss,
        title = "Change name",
        subtitle = "The name you see for $username in the app. Only you see it. Leave it empty to use their username.",
        width = 520.dp,
    ) {
        InputField(
            value = nickname,
            onValueChange = { nickname = it.take(40) },
            placeholder = username,
            onImeAction = { if (!busy) onSave(nickname) },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            Button(onClick = { if (!busy) onSave(nickname) }, enabled = !busy) { Text(if (busy) "Saving…" else "Save") }
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, contentColor = NuvioTheme.colors.TextPrimary),
            ) { Text("Cancel") }
        }
    }
}

@Composable
private fun ChoiceDialog(title: String, subtitle: String, options: List<Pair<String, () -> Unit>>, onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocusAfterFrames() }
    NuvioDialog(onDismiss = onDismiss, title = title, subtitle = subtitle, width = 460.dp) {
        options.forEachIndexed { index, (label, onClick) ->
            Button(
                onClick = onClick,
                modifier = Modifier.fillMaxWidth().then(if (index == 0) Modifier.focusRequester(focus) else Modifier),
            ) { Text(label) }
        }
        Button(
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard, contentColor = NuvioTheme.colors.TextPrimary),
        ) { Text("Back") }
    }
}
