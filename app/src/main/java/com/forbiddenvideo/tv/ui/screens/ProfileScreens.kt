package com.forbiddenvideo.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.Card
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import com.forbiddenvideo.tv.App
import com.forbiddenvideo.tv.data.AppSettings
import com.forbiddenvideo.tv.data.ContentRating
import com.forbiddenvideo.tv.data.Profile
import com.forbiddenvideo.tv.ui.ChoiceRow
import com.forbiddenvideo.tv.ui.Muted
import com.forbiddenvideo.tv.ui.PinDialog
import com.forbiddenvideo.tv.ui.ScreenTitle
import com.forbiddenvideo.tv.ui.SectionHeader
import com.forbiddenvideo.tv.ui.TextSettingRow
import com.forbiddenvideo.tv.ui.ToggleRow
import kotlinx.coroutines.launch

val ProfileColors = listOf(0xFF5E7D2AL, 0xFF8A3B2EL, 0xFF3E6B5AL, 0xFF9A8432L, 0xFF4A5A6AL, 0xFF6E4A6AL)

@Composable
fun ProfilePickerScreen(onProfileChosen: () -> Unit, onEdit: (String) -> Unit) {
    val app = App.instance
    val profiles by app.profiles.profiles.collectAsState(initial = emptyList())
    val settings by app.settings.settings.collectAsState(initial = AppSettings())
    var manage by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }

    Column(Modifier.fillMaxSize().padding(48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        ScreenTitle(if (manage) "Manage profiles" else "Who's watching?")
        Spacer(Modifier.height(32.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            items(profiles, key = { it.id }) { p ->
                ProfileTile(p) {
                    if (manage) {
                        pending = { onEdit(p.id) }
                    } else if (!p.isKids && settings.lockAdultProfiles) {
                        pending = { app.profiles.select(p); onProfileChosen() }
                    } else {
                        app.profiles.select(p); onProfileChosen()
                    }
                }
            }
            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Card(onClick = { pending = { onEdit("new") } }, modifier = Modifier.size(120.dp)) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("+", fontSize = 48.sp) }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("Add profile")
                }
            }
        }
        Spacer(Modifier.height(40.dp))
        OutlinedButton(onClick = { manage = !manage }) { Text(if (manage) "Done" else "Manage profiles") }
    }

    // Adult profiles and profile management are behind the parental PIN (when one is set).
    pending?.let { action ->
        PinDialog(settings.parentalPin, "continue", onDismiss = { pending = null }) {
            pending = null
            action()
        }
    }
}

@Composable
private fun ProfileTile(p: Profile, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Card(onClick = onClick, modifier = Modifier.size(120.dp)) {
            Box(Modifier.fillMaxSize().background(Color(p.color)), contentAlignment = Alignment.Center) {
                Text(p.name.take(1).uppercase(), fontSize = 52.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(p.name)
        if (p.isKids) Text("Kids · age ${p.age}", color = Muted, fontSize = 12.sp)
    }
}

@Composable
fun ProfileEditScreen(id: String, onDone: () -> Unit) {
    val app = App.instance
    val scope = rememberCoroutineScope()
    val settings by app.settings.settings.collectAsState(initial = AppSettings())
    var profile by remember { mutableStateOf(Profile(id = "", name = "")) }
    var loaded by remember { mutableStateOf(id == "new") }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(id) {
        if (id != "new") app.profiles.get(id)?.let { profile = it }
        loaded = true
    }
    if (!loaded) return

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 120.dp, vertical = 32.dp)) {
        item { ScreenTitle(if (id == "new") "New profile" else "Edit profile") }
        item { SectionHeader("Profile") }
        item { TextSettingRow("Name", profile.name, hint = "e.g. Emma") { profile = profile.copy(name = it) } }
        item {
            ChoiceRow("Colour", "●".repeat(ProfileColors.indexOf(profile.color).coerceAtLeast(0) + 1),
                ProfileColors.indices.map { "●".repeat(it + 1) }) { v -> profile = profile.copy(color = ProfileColors[v.length - 1]) }
        }
        item {
            ToggleRow("Kids profile", "Only shows movies and series rated for the child's age", profile.isKids) {
                profile = profile.copy(isKids = it, age = if (it && profile.age >= 17) 8 else profile.age)
            }
        }
        if (profile.isKids) {
            item {
                ChoiceRow("Child's age", profile.age.toString(), (3..17).map { it.toString() }) {
                    profile = profile.copy(age = it.toInt())
                }
            }
            item {
                Text("Allowed: ${ContentRating.describe(profile.age)}", color = Muted, modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 8.dp))
            }
            item {
                ToggleRow("Allow unrated titles", "Off is safer: titles with no known age rating stay hidden", profile.allowUnrated) {
                    profile = profile.copy(allowUnrated = it)
                }
            }
            if (settings.parentalPin.isBlank()) {
                item {
                    Text("Set a parental PIN so the child can't leave this profile or change settings.",
                        color = Color(0xFFD9B44A), modifier = Modifier.padding(16.dp))
                }
                item {
                    TextSettingRow("Parental PIN", "", hint = "4 digits", secret = true, numeric = true) { pin ->
                        if (pin.length >= 4 && pin.all(Char::isDigit)) scope.launch { app.settings.update { s -> s.copy(parentalPin = pin) } }
                        else message = "PIN must be at least 4 digits"
                    }
                }
            }
        }
        item {
            message?.let { Text(it, color = com.forbiddenvideo.tv.ui.Hazard, modifier = Modifier.padding(16.dp)) }
            Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(onClick = {
                    when {
                        profile.name.isBlank() -> message = "Give the profile a name"
                        profile.isKids && settings.parentalPin.isBlank() -> message = "Set a parental PIN first"
                        else -> scope.launch {
                            app.profiles.save(profile.copy(age = if (profile.isKids) profile.age else 18))
                            onDone()
                        }
                    }
                }) { Text("Save") }
                OutlinedButton(onClick = onDone) { Text("Cancel") }
                if (id != "new") {
                    OutlinedButton(onClick = { scope.launch { app.profiles.delete(id); onDone() } }) { Text("Delete profile") }
                }
            }
            Spacer(Modifier.width(1.dp))
        }
    }
}
