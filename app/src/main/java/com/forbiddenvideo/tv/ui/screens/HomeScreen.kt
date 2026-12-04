package com.forbiddenvideo.tv.ui.screens

import androidx.compose.animation.Crossfade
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.forbiddenvideo.tv.App
import com.forbiddenvideo.tv.data.AppSettings
import com.forbiddenvideo.tv.data.CatalogRow
import com.forbiddenvideo.tv.data.ContentRating
import com.forbiddenvideo.tv.data.HistoryItem
import com.forbiddenvideo.tv.data.Meta
import com.forbiddenvideo.tv.data.MyListItem
import com.forbiddenvideo.tv.data.PlaybackRequest
import com.forbiddenvideo.tv.data.Profile
import com.forbiddenvideo.tv.ui.Background
import com.forbiddenvideo.tv.ui.ContinueCard
import com.forbiddenvideo.tv.ui.ExpandingPosterCard
import com.forbiddenvideo.tv.ui.ImdbBadge
import com.forbiddenvideo.tv.ui.Muted
import com.forbiddenvideo.tv.ui.SectionHeader
import com.forbiddenvideo.tv.ui.TextMain
import com.forbiddenvideo.tv.ui.TitleLogo
import com.forbiddenvideo.tv.ui.filterForProfile
import com.forbiddenvideo.tv.ui.posterWidth
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * Home: a large header for whatever is highlighted (backdrop, logo, type • genre • year, IMDb, description),
 * with rows underneath: Continue Watching (wide cards), My List, then every addon catalog.
 */
@Composable
fun HomeScreen(onOpen: (type: String, id: String) -> Unit, onResume: () -> Unit) {
    val app = App.instance
    val profile by app.profiles.current.collectAsState()
    val settings by app.settings.settings.collectAsState(initial = AppSettings())
    val addons by app.addons.enabled.collectAsState(initial = emptyList())
    val history by remember(profile?.id) { app.profiles.history(profile?.id ?: "none").flow }.collectAsState(initial = emptyList())
    val myList by remember(profile?.id) { app.profiles.myList(profile?.id ?: "none").flow }.collectAsState(initial = emptyList())

    // The title the header describes: follows the highlighted card, after a short pause so scrolling stays smooth.
    var focused by remember { mutableStateOf<Meta?>(null) }
    var hero by remember { mutableStateOf<Meta?>(null) }
    LaunchedEffect(focused) {
        val f = focused ?: return@LaunchedEffect
        delay(250)
        hero = app.metaCache.full(f)
    }

    LaunchedEffect(profile?.id, settings.traktSyncWatchlist) {
        val pid = profile?.id ?: return@LaunchedEffect
        if (settings.traktSyncWatchlist) syncWatchlist(app, pid)
    }
    val visibleMyList by produceState(emptyList<Meta>(), myList, profile?.id, settings.omdbApiKey) {
        value = filterForProfile(myList.map { Meta(id = it.id, type = it.type, name = it.name, poster = it.poster) }, profile, settings.omdbApiKey)
    }

    val rows = app.addons.homeRows(addons).filterNot { it.key in settings.hiddenCatalogs }
    val isKids = profile?.isKids == true

    Box(Modifier.fillMaxSize()) {
        HeroBackdrop(hero)
        Column(Modifier.fillMaxSize()) {
            HeroInfo(hero, Modifier.height(310.dp).padding(start = 40.dp, top = 36.dp, end = 40.dp))
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(start = 40.dp, end = 40.dp, bottom = 48.dp),
            ) {
                if (isKids) {
                    item {
                        Text(
                            "Kids profile · showing ${ContentRating.describe(profile!!.age)}",
                            color = Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                }
                if (settings.showContinueWatching && history.isNotEmpty()) {
                    item {
                        SectionHeader("Continue Watching")
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 10.dp, horizontal = 4.dp)) {
                            items(history, key = { it.metaId }) { h ->
                                ContinueCard(h, 280.dp, onFocused = { focused = it }) { startFromHistory(app, h); onResume() }
                            }
                        }
                    }
                }
                if (visibleMyList.isNotEmpty()) {
                    item {
                        SectionHeader("My List")
                        PosterRow(visibleMyList, settings, onFocused = { focused = it }, onOpen = onOpen)
                    }
                }
                if (rows.isEmpty()) {
                    item {
                        Text("No catalogs yet. Open Settings → Addons and install an addon with catalogs.", color = Muted, modifier = Modifier.padding(top = 24.dp))
                    }
                }
                items(rows, key = { it.key }) { row ->
                    CatalogRowView(row, profile, settings, onFocused = { focused = it }, onOpen = onOpen, onFirstLoaded = { if (focused == null) focused = it })
                }
            }
        }
    }
}

/** Backdrop on the right, fading into the background on the left and bottom (like the reference screens). */
@Composable
private fun HeroBackdrop(meta: Meta?) {
    Crossfade(targetState = meta?.background ?: meta?.poster, animationSpec = androidx.compose.animation.core.tween(600), label = "hero") { url ->
        Box(Modifier.fillMaxWidth().height(470.dp)) {
            if (url != null) {
                AsyncImage(
                    model = url, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopEnd,
                    modifier = Modifier.fillMaxHeight().fillMaxWidth(0.72f).align(Alignment.TopEnd),
                )
            }
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0.25f to Background, 0.55f to Background.copy(alpha = 0.55f), 1f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Background)))
        }
    }
}

@Composable
private fun HeroInfo(meta: Meta?, modifier: Modifier) {
    Column(modifier.width(620.dp), verticalArrangement = Arrangement.Bottom) {
        if (meta == null) return@Column
        TitleLogo(meta, maxWidth = 420.dp, maxHeight = 110.dp, fontSize = 42.sp)
        Spacer(Modifier.height(16.dp))
        Text(
            listOfNotNull(
                if (meta.type == "series") "Series" else "Movie",
                meta.genres?.firstOrNull(),
                meta.releaseInfo?.take(4),
            ).joinToString("  •  "),
            fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
        )
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            meta.imdbRating?.takeIf { it.isNotBlank() }?.let { ImdbBadge(it) }
            meta.runtime?.let { Text(it, color = Muted, fontSize = 14.sp, modifier = Modifier.padding(start = 10.dp)) }
        }
        meta.description?.let {
            Text(it, color = TextMain, fontSize = 15.sp, lineHeight = 21.sp, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

@Composable
private fun PosterRow(metas: List<Meta>, settings: AppSettings, onFocused: (Meta) -> Unit, onOpen: (String, String) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(vertical = 10.dp, horizontal = 4.dp)) {
        items(metas, key = { it.id }) { meta ->
            ExpandingPosterCard(
                meta = meta, width = posterWidth(settings.posterSize), showRating = settings.showRatingBadges,
                onFocused = onFocused, onClick = { onOpen(meta.type, meta.id) },
            )
        }
    }
}

@Composable
private fun CatalogRowView(
    row: CatalogRow,
    profile: Profile?,
    settings: AppSettings,
    onFocused: (Meta) -> Unit,
    onOpen: (String, String) -> Unit,
    onFirstLoaded: (Meta) -> Unit,
) {
    val state by produceState<List<Meta>?>(initialValue = null, row.key, profile?.id, settings.omdbApiKey) {
        value = runCatching {
            filterForProfile(App.instance.addons.fetchCatalog(row).distinctBy { it.id }, profile, settings.omdbApiKey)
        }.getOrDefault(emptyList())
    }
    val metas = state
    LaunchedEffect(metas) { metas?.firstOrNull()?.let(onFirstLoaded) }
    if (metas != null && metas.isEmpty()) return

    Column {
        SectionHeader(row.title)
        if (metas == null) Spacer(Modifier.height(posterWidth(settings.posterSize) * 1.5f))
        else PosterRow(metas, settings, onFocused, onOpen)
    }
}

/** Opens the player from a Continue Watching entry, at the saved position. */
fun startFromHistory(app: App, item: HistoryItem) {
    app.pendingPlayback = PlaybackRequest(
        meta = Meta(id = item.metaId, type = item.type, name = item.name, poster = item.poster),
        videoId = item.videoId, episodeLabel = item.episodeLabel,
        url = item.streamUrl, headers = item.headers, torrent = item.torrent,
        startPositionMs = item.positionMs,
    )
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
