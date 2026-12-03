package com.forbiddenvideo.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import com.forbiddenvideo.tv.App
import com.forbiddenvideo.tv.Routes
import com.forbiddenvideo.tv.data.AppSettings
import com.forbiddenvideo.tv.data.CatalogRow
import com.forbiddenvideo.tv.data.ContentRating
import com.forbiddenvideo.tv.data.HistoryItem
import com.forbiddenvideo.tv.data.Meta
import com.forbiddenvideo.tv.data.MyListItem
import kotlinx.coroutines.flow.first
import com.forbiddenvideo.tv.data.PlaybackRequest
import com.forbiddenvideo.tv.data.Profile
import com.forbiddenvideo.tv.ui.Muted
import com.forbiddenvideo.tv.ui.Panel
import com.forbiddenvideo.tv.ui.PinDialog
import com.forbiddenvideo.tv.ui.PosterCard
import com.forbiddenvideo.tv.ui.SectionHeader
import com.forbiddenvideo.tv.ui.filterForProfile
import com.forbiddenvideo.tv.ui.posterWidth

@Composable
fun HomeScreen(
    onOpen: (type: String, id: String) -> Unit,
    onResume: () -> Unit,
    onNavigate: (String) -> Unit,
    onSwitchProfile: () -> Unit,
) {
    val app = App.instance
    val profile by app.profiles.current.collectAsState()
    val settings by app.settings.settings.collectAsState(initial = AppSettings())
    val addons by app.addons.enabled.collectAsState(initial = emptyList())
    val history by remember(profile?.id) { app.profiles.history(profile?.id ?: "none").flow }.collectAsState(initial = emptyList())
    val myList by remember(profile?.id) { app.profiles.myList(profile?.id ?: "none").flow }.collectAsState(initial = emptyList())

    // Trakt: merge the Trakt watchlist into My List (and send local-only items up) when Home opens.
    LaunchedEffect(profile?.id, settings.traktSyncWatchlist) {
        val pid = profile?.id ?: return@LaunchedEffect
        if (settings.traktSyncWatchlist) syncWatchlist(app, pid)
    }
    // Kids profiles only see My List titles allowed for their age.
    val visibleMyList by produceState(emptyList<Meta>(), myList, profile?.id, settings.omdbApiKey) {
        value = filterForProfile(myList.map { Meta(id = it.id, type = it.type, name = it.name, poster = it.poster) }, profile, settings.omdbApiKey)
    }
    var pinFor by remember { mutableStateOf<String?>(null) }

    val rows = app.addons.homeRows(addons).filterNot { it.key in settings.hiddenCatalogs }
    val isKids = profile?.isKids == true

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 24.dp, bottom = 48.dp),
    ) {
        item {
            TopBar(profile, isKids, onSwitchProfile) { route ->
                // Kids can search and join parties, but addons and settings need the parental PIN.
                if (isKids && (route == Routes.ADDONS || route == Routes.SETTINGS)) pinFor = route else onNavigate(route)
            }
        }
        if (isKids) {
            item {
                Text(
                    "Kids profile · showing ${ContentRating.describe(profile!!.age)}" +
                        if (settings.omdbApiKey.isBlank()) " · add an OMDb key in Settings so ratings can be checked" else "",
                    color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        if (settings.showContinueWatching && history.isNotEmpty()) {
            item {
                SectionHeader("Continue Watching")
                ContinueRow(history, settings) { item ->
                    app.pendingPlayback = PlaybackRequest(
                        meta = Meta(id = item.metaId, type = item.type, name = item.name, poster = item.poster),
                        videoId = item.videoId, episodeLabel = item.episodeLabel,
                        url = item.streamUrl, headers = item.headers, torrent = item.torrent,
                        startPositionMs = item.positionMs,
                    )
                    onResume()
                }
            }
        }
        if (visibleMyList.isNotEmpty()) {
            item {
                SectionHeader("My List")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                    items(visibleMyList, key = { it.id }) { meta ->
                        PosterCard(meta, posterWidth(settings.posterSize), showRating = false, onClick = { onOpen(meta.type, meta.id) })
                    }
                }
            }
        }
        if (rows.isEmpty()) {
            item {
                Text(
                    "No catalogs yet. Open Addons and install an addon with catalogs.",
                    color = Muted, modifier = Modifier.padding(top = 40.dp),
                )
            }
        }
        items(rows, key = { it.key }) { row ->
            CatalogRowView(row, profile, settings, onOpen)
        }
    }

    pinFor?.let { route ->
        PinDialog(settings.parentalPin, "continue", onDismiss = { pinFor = null }) {
            pinFor = null
            onNavigate(route)
        }
    }
}

@Composable
private fun TopBar(profile: Profile?, isKids: Boolean, onSwitchProfile: () -> Unit, onNavigate: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(com.forbiddenvideo.tv.R.drawable.banner),
            contentDescription = "Forbidden Video",
            modifier = Modifier.height(56.dp).aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(6.dp)),
        )
        Spacer(Modifier.weight(1f))
        Button(onClick = { onNavigate(Routes.SEARCH) }) { Text("Search") }
        OutlinedButton(onClick = { onNavigate(Routes.PARTY) }) { Text("Watch Party") }
        OutlinedButton(onClick = { onNavigate(Routes.ADDONS) }) { Text("Addons") }
        OutlinedButton(onClick = { onNavigate(Routes.SETTINGS) }) { Text("Settings") }
        OutlinedButton(onClick = onSwitchProfile) {
            Box(Modifier.size(18.dp).background(Color(profile?.color ?: 0xFF5E7D2AL), CircleShape))
            Spacer(Modifier.size(8.dp))
            Text((profile?.name ?: "Profile") + if (isKids) " (Kids)" else "")
        }
    }
}

@Composable
private fun ContinueRow(history: List<HistoryItem>, settings: AppSettings, onClick: (HistoryItem) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
        items(history, key = { it.metaId }) { item ->
            PosterCard(
                meta = Meta(id = item.metaId, type = item.type, name = item.name, poster = item.poster),
                width = posterWidth(settings.posterSize),
                showRating = false,
                subtitle = item.episodeLabel,
                progress = if (item.durationMs > 0) item.positionMs.toFloat() / item.durationMs else null,
                onClick = { onClick(item) },
            )
        }
    }
}

@Composable
private fun CatalogRowView(row: CatalogRow, profile: Profile?, settings: AppSettings, onOpen: (String, String) -> Unit) {
    val state by produceState<List<Meta>?>(initialValue = null, row.key, profile?.id, settings.omdbApiKey) {
        value = runCatching {
            filterForProfile(App.instance.addons.fetchCatalog(row).distinctBy { it.id }, profile, settings.omdbApiKey)
        }.getOrDefault(emptyList())
    }
    val metas = state
    if (metas != null && metas.isEmpty()) return  // hide empty rows (or rows fully filtered for kids)

    Column {
        SectionHeader(row.title)
        if (metas == null) {
            Box(Modifier.fillMaxWidth().height(60.dp).background(Panel, RoundedCornerShape(8.dp)))
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(metas, key = { it.id }) { meta ->
                    PosterCard(
                        meta = meta,
                        width = posterWidth(settings.posterSize),
                        showRating = settings.showRatingBadges,
                        subtitle = meta.releaseInfo,
                        onClick = { onOpen(meta.type, meta.id) },
                    )
                }
            }
        }
    }
}

/** Two-way merge of My List and the Trakt watchlist (adds only; removals happen from the title page). */
private suspend fun syncWatchlist(app: App, profileId: String) {
    val remote = runCatching { app.trakt.watchlist(profileId) }.getOrDefault(emptyList())
    if (remote.isEmpty() && !app.trakt.auth(profileId).get().connected) return
    val local = app.profiles.myList(profileId).get()
    val localIds = local.map { it.id }.toSet()
    val addons = app.addons.enabled.first()
    for (item in remote.filter { it.imdbId !in localIds }.take(60)) {
        val meta = runCatching { app.addons.fetchMeta(addons, item.type, item.imdbId) }.getOrNull()
        app.profiles.myList(profileId).update { list ->
            if (list.any { it.id == item.imdbId }) list
            else list + MyListItem(item.imdbId, item.type, meta?.name ?: item.title, meta?.poster)
        }
    }
    val remoteIds = remote.map { it.imdbId }.toSet()
    for (item in local.filter { it.id !in remoteIds && it.id.startsWith("tt") }) {
        app.trakt.setWatchlist(profileId, item.type, item.id, add = true)
    }
}
