package com.forbiddenvideo.tv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.tv.material3.ListItem
import androidx.tv.material3.Text
import com.forbiddenvideo.tv.App
import com.forbiddenvideo.tv.Routes
import com.forbiddenvideo.tv.data.AppSettings
import com.forbiddenvideo.tv.data.ContentRating
import com.forbiddenvideo.tv.debrid.DebridResolver
import com.forbiddenvideo.tv.ui.AccentColors
import com.forbiddenvideo.tv.ui.ActionRow
import com.forbiddenvideo.tv.ui.ChoiceRow
import com.forbiddenvideo.tv.ui.Muted
import com.forbiddenvideo.tv.ui.ScreenTitle
import com.forbiddenvideo.tv.ui.SectionHeader
import com.forbiddenvideo.tv.ui.TextSettingRow
import com.forbiddenvideo.tv.ui.ToggleRow
import kotlinx.coroutines.launch

private val Sections = listOf("Profiles", "Appearance", "Home", "Playback", "Streams", "Addons", "Debrid", "Trakt", "Integrations", "Watch Party", "Parental", "About")


private val Languages = listOf("en", "es", "fr", "de", "it", "pt", "nl", "ar", "hi", "ja", "ko", "zh")

/** Two-pane settings like Nuvio: categories on the left, options on the right. */
@Composable
fun SettingsScreen(onEditProfile: (String) -> Unit, onOpen: (String) -> Unit) {
    val app = App.instance
    val scope = rememberCoroutineScope()
    val s by app.settings.settings.collectAsState(initial = AppSettings())
    var section by remember { mutableStateOf(Sections.first()) }
    fun update(f: (AppSettings) -> AppSettings) { scope.launch { app.settings.update(f) } }

    Row(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 32.dp)) {
        Column(Modifier.width(260.dp).fillMaxHeight()) {
            ScreenTitle("Settings")
            LazyColumn(Modifier.padding(top = 16.dp)) {
                items(Sections.size) { i ->
                    val name = Sections[i]
                    ListItem(selected = section == name, onClick = { section = name }, headlineContent = { Text(name) })
                }
            }
        }
        LazyColumn(Modifier.weight(1f).padding(start = 40.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            when (section) {
                "Profiles" -> {
                    item { SectionHeader("Profiles") }
                    item { ProfilesList(onEditProfile) }
                    item { ActionRow("Add profile", "Create an adult or kids profile") { onEditProfile("new") } }
                    item { ActionRow("Switch profile", "Back to \"Who's watching?\"") { onOpen(Routes.PROFILES) } }
                }
                "Appearance" -> {
                    item { SectionHeader("Appearance") }
                    item {
                        val current = AccentColors.entries.firstOrNull { it.value == s.accentColor }?.key ?: AccentColors.keys.first()
                        ChoiceRow("Accent colour", current, AccentColors.keys.toList()) { n -> update { it.copy(accentColor = AccentColors.getValue(n)) } }
                    }
                    item { ToggleRow("IMDb rating on posters", null, s.showRatingBadges) { v -> update { it.copy(showRatingBadges = v) } } }
                    item { ChoiceRow("Poster size", s.posterSize, listOf("Small", "Medium", "Large")) { v -> update { it.copy(posterSize = v) } } }
                }
                "Home" -> {
                    item { SectionHeader("Home screen") }
                    item { ToggleRow("Continue Watching row", null, s.showContinueWatching) { v -> update { it.copy(showContinueWatching = v) } } }
                    item { CatalogToggles(s) { key, show -> update { it.copy(hiddenCatalogs = if (show) it.hiddenCatalogs - key else it.hiddenCatalogs + key) } } }
                    item {
                        ActionRow("Clear watch history", "For the current profile") {
                            app.profiles.current.value?.let { p -> scope.launch { app.profiles.history(p.id).update { emptyList() } } }
                        }
                    }
                }
                "Playback" -> {
                    item { SectionHeader("Playback") }
                    item { ChoiceRow("Video player", s.player, listOf("Internal", "External")) { v -> update { it.copy(player = v) } } }
                    item { ToggleRow("Loading screen", "Backdrop and filling logo while a stream starts", s.showLoadingScreen) { v -> update { it.copy(showLoadingScreen = v) } } }
                    item { ToggleRow("Show loading status", "Off: just the backdrop, logo and episode. On: adds the debrid status line", s.showLoadingStatus) { v -> update { it.copy(showLoadingStatus = v) } } }
                    item { ToggleRow("Autoplay next episode", null, s.autoplayNextEpisode) { v -> update { it.copy(autoplayNextEpisode = v) } } }
                    item { ToggleRow("Resume where you left off", null, s.resumePlayback) { v -> update { it.copy(resumePlayback = v) } } }
                    item { ChoiceRow("Skip forward / back", "${s.seekSeconds}s", listOf("5s", "10s", "15s", "30s")) { v -> update { it.copy(seekSeconds = v.removeSuffix("s").toInt()) } } }
                    item { ChoiceRow("Preferred audio language", s.preferredAudioLanguage, Languages) { v -> update { it.copy(preferredAudioLanguage = v) } } }
                    item { ToggleRow("Subtitles on by default", null, s.subtitlesEnabled) { v -> update { it.copy(subtitlesEnabled = v) } } }
                    item { ChoiceRow("Subtitle language", s.preferredSubtitleLanguage, Languages) { v -> update { it.copy(preferredSubtitleLanguage = v) } } }
                    item { ChoiceRow("Subtitle size", s.subtitleSize, listOf("Small", "Normal", "Large")) { v -> update { it.copy(subtitleSize = v) } } }
                    item { ToggleRow("Subtitles from addons", "Adds subtitles from addons like OpenSubtitles to the player", s.addonSubtitles) { v -> update { it.copy(addonSubtitles = v) } } }
                    item { SectionHeader("Skipping") }
                    item {
                        ChoiceRow("Skip intro & recap", s.skipSegments, listOf("Show button", "Skip automatically", "Off")) { v ->
                            update { it.copy(skipSegments = v) }
                        }
                    }
                    item { ToggleRow("Next episode button at credits", null, s.nextEpisodeAtCredits) { v -> update { it.copy(nextEpisodeAtCredits = v) } } }
                    item { Text("Intro data provided by IntroDB (introdb.app)", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(16.dp)) }
                    item { SectionHeader("Trailers") }
                    item { ToggleRow("Play trailer when idle", "On a movie or series page, after a few seconds without pressing anything", s.trailerAutoplay) { v -> update { it.copy(trailerAutoplay = v) } } }
                    item { ChoiceRow("Start trailer after", "${s.trailerDelaySec}s", listOf("5s", "8s", "12s", "20s")) { v -> update { it.copy(trailerDelaySec = v.removeSuffix("s").toInt()) } } }
                    item { ToggleRow("Trailer sound", null, s.trailerSound) { v -> update { it.copy(trailerSound = v) } } }
                }
                "Streams" -> {
                    item { SectionHeader("Streams") }
                    item { ToggleRow("Sort by quality", "4K first, then 1080p, 720p…", s.sortStreamsByQuality) { v -> update { it.copy(sortStreamsByQuality = v) } } }
                    item { ToggleRow("Hide streams that can't play", "Torrent-only and external links", s.hideUnplayableStreams) { v -> update { it.copy(hideUnplayableStreams = v) } } }
                }
                "Addons" -> {
                    item { SectionHeader("Addons") }
                    item { ActionRow("Manage addons", "Install, reorder, turn off or remove addons") { onOpen(Routes.ADDONS) } }
                }
                "Debrid" -> {
                    item { SectionHeader("Debrid") }
                    item {
                        Text("Torrent results from your addons only play through a debrid service. The service fetches them on its own " +
                            "servers and gives this app a normal streaming link, so your TV never connects to other people (no peer-to-peer). " +
                            "Without a debrid service, torrent results are hidden.",
                            color = Muted, modifier = Modifier.padding(16.dp))
                    }
                    item { ChoiceRow("Service", s.debridService, DebridResolver.SERVICES) { v -> update { it.copy(debridService = v) } } }
                    item {
                        TextSettingRow("API key", s.debridApiKey, hint = "From your debrid account page", secret = true) { v ->
                            update { it.copy(debridApiKey = v) }
                        }
                    }
                    item {
                        ToggleRow("Cached results only", "Starts instantly. Off: waits while the service downloads it first", s.debridCachedOnly) { v ->
                            update { it.copy(debridCachedOnly = v) }
                        }
                    }
                    item {
                        Text(
                            when (s.debridService) {
                                "Real-Debrid" -> "API key: real-debrid.com/apitoken"
                                "AllDebrid" -> "API key: alldebrid.com/apikeys"
                                "Premiumize" -> "API key: premiumize.me/account (Premiumize plays cached results only)"
                                "TorBox" -> "API key: torbox.app/settings"
                                else -> "Pick a service to see where to find its API key."
                            },
                            color = Muted, modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                "Trakt" -> {
                    item { SectionHeader("Trakt") }
                    item { TraktConnectRow() }
                    item { ToggleRow("Scrobble what I watch", "Trakt marks it watched once you pass 80%", s.traktScrobble) { v -> update { it.copy(traktScrobble = v) } } }
                    item { ToggleRow("Sync My List with Trakt watchlist", null, s.traktSyncWatchlist) { v -> update { it.copy(traktSyncWatchlist = v) } } }
                }
                "Integrations" -> {
                    item { SectionHeader("IMDb ratings") }
                    item {
                        Text("IMDb scores and age ratings are built in and work for everyone. You only need your own OMDb key " +
                            "(free at omdbapi.com/apikey.aspx) if ratings ever stop loading.", color = Muted, modifier = Modifier.padding(16.dp))
                    }
                    item { TextSettingRow("Your own OMDb key (optional)", s.omdbApiKey, hint = "e.g. a1b2c3d4", secret = true) { v -> update { it.copy(omdbApiKey = v) } } }
                    item { ActionRow("Clear ratings cache") { app.ratings.clearCache() } }
                }
                "Watch Party" -> {
                    item { SectionHeader("Watch Party") }
                    item { ActionRow("Join a watch party", "Type the code a friend gives you") { onOpen(Routes.PARTY) } }
                    item {
                        Text("Everyone in a party must use the same server. Run the server from the project's /server folder.",
                            color = Muted, modifier = Modifier.padding(16.dp))
                    }
                    item { TextSettingRow("Server address", s.watchPartyServer, hint = "ws://192.168.1.100:8080 or wss://party.example.com") { v -> update { it.copy(watchPartyServer = v) } } }
                    item { TextSettingRow("Your display name", s.displayName, hint = "Shown to others in the party") { v -> update { it.copy(displayName = v) } } }
                }
                "Parental" -> {
                    item { SectionHeader("Parental controls") }
                    item {
                        TextSettingRow("Parental PIN", s.parentalPin, hint = "4+ digits", secret = true, numeric = true) { v ->
                            if (v.isEmpty() || (v.length >= 4 && v.all(Char::isDigit))) update { it.copy(parentalPin = v) }
                        }
                    }
                    item { ToggleRow("PIN to open adult profiles", "Stops kids switching to an adult profile", s.lockAdultProfiles) { v -> update { it.copy(lockAdultProfiles = v) } } }
                    item {
                        Text(
                            "Kids profiles see titles by age:\n" +
                                "• Under 7: ${ContentRating.describe(5)}\n• 7–12: ${ContentRating.describe(10)}\n• 13–16: ${ContentRating.describe(14)}\n" +
                                "The PIN is also needed for Addons and Settings while a kids profile is active.",
                            color = Muted, modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                "About" -> {
                    item { SectionHeader("About") }
                    item { UpdateRows(s.autoCheckUpdates) { v -> update { it.copy(autoCheckUpdates = v) } } }
                    item { ActionRow("Forbidden Video", "Version ${com.forbiddenvideo.tv.BuildConfig.VERSION_NAME} · Stremio-compatible addon player for Android TV") {} }
                    item {
                        Text("This app doesn't host or provide any content. Only install addons for content you have the rights to watch.",
                            color = Muted, modifier = Modifier.padding(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfilesList(onEdit: (String) -> Unit) {
    val profiles by App.instance.profiles.profiles.collectAsState(initial = emptyList())
    Column(Modifier.fillMaxWidth()) {
        profiles.forEach { p ->
            ActionRow(p.name, if (p.isKids) "Kids · age ${p.age} · ${ContentRating.describe(p.age)}" else "Adult", "Edit") { onEdit(p.id) }
        }
    }
}

@Composable
private fun CatalogToggles(s: AppSettings, onChange: (String, Boolean) -> Unit) {
    val app = App.instance
    val addons by app.addons.enabled.collectAsState(initial = emptyList())
    Column(Modifier.fillMaxWidth()) {
        SectionHeader("Catalogs shown on Home")
        app.addons.homeRows(addons).forEach { row ->
            ToggleRow(row.title, row.addon.manifest.name, row.key !in s.hiddenCatalogs) { onChange(row.key, it) }
        }
    }
}


/** Connect / disconnect Trakt for the current profile with a code shown on screen. */
@Composable
private fun TraktConnectRow() {
    val app = App.instance
    val scope = rememberCoroutineScope()
    val profile by app.profiles.current.collectAsState()
    val pid = profile?.id ?: return
    val auth by remember(pid) { app.trakt.auth(pid).flow }.collectAsState(initial = com.forbiddenvideo.tv.trakt.TraktAuth())
    var code by remember { mutableStateOf<com.forbiddenvideo.tv.trakt.DeviceCode?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    when {
        !app.trakt.configured -> Text(
            "Trakt isn't set up in this build yet: add your Trakt app's Client ID and Secret to gradle.properties (see README), then rebuild.",
            color = Muted, modifier = Modifier.padding(16.dp),
        )
        auth.connected -> ActionRow(
            "Connected to Trakt" + if (auth.username.isNotBlank()) " as ${auth.username}" else "",
            "For ${profile?.name}'s profile. Press to disconnect.",
        ) { scope.launch { app.trakt.disconnect(pid) } }
        else -> ActionRow("Connect Trakt", "Sign in with a code on your phone or computer") {
            message = null
            scope.launch {
                val c = runCatching { app.trakt.startDeviceAuth() }.getOrElse { message = "Couldn't reach Trakt."; return@launch }
                code = c
                val ok = app.trakt.waitForApproval(pid, c)
                code = null
                message = if (ok) "Connected!" else "The code expired or was denied. Try again."
            }
        }
    }
    message?.let { Text(it, color = Muted, modifier = Modifier.padding(horizontal = 16.dp)) }

    code?.let { c ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { code = null }) {
            Column(
                Modifier.background(com.forbiddenvideo.tv.ui.Panel, androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).padding(32.dp),
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            ) {
                Text("Go to", color = Muted)
                Text(c.verificationUrl, fontSize = 22.sp)
                Text("and enter this code", color = Muted, modifier = Modifier.padding(top = 12.dp))
                Text(c.userCode, fontSize = 40.sp, color = androidx.tv.material3.MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp))
                Text("Waiting for you to approve…", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 16.dp))
            }
        }
    }
}

/** "Check for updates" + the automatic check switch. */
@Composable
private fun UpdateRows(autoCheck: Boolean, onAutoCheck: (Boolean) -> Unit) {
    val app = App.instance
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<com.forbiddenvideo.tv.update.UpdateInfo?>(null) }
    Column {
        ActionRow("Check for updates", status ?: "You have version ${com.forbiddenvideo.tv.BuildConfig.VERSION_NAME}") {
            status = "Checking…"
            scope.launch {
                val info = app.updater.check()
                status = if (info == null) "You're up to date" else "Version ${info.versionName} is available"
                found = info
            }
        }
        ToggleRow("Check for updates automatically", "Each time the app opens", autoCheck, onAutoCheck)
    }
    found?.let { com.forbiddenvideo.tv.update.UpdateDialog(it, onDismiss = { found = null }) }
}
