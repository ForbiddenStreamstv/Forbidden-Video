package com.forbiddenvideo.tv.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.forbiddenvideo.tv.App
import com.forbiddenvideo.tv.data.AppSettings
import com.forbiddenvideo.tv.data.CatalogRow
import com.forbiddenvideo.tv.data.Meta
import com.forbiddenvideo.tv.ui.GridPoster
import com.forbiddenvideo.tv.ui.Muted
import com.forbiddenvideo.tv.ui.Panel
import com.forbiddenvideo.tv.ui.TextMain
import com.forbiddenvideo.tv.ui.filterForProfile
import com.forbiddenvideo.tv.ui.posterWidth
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Movies / TV Shows page: pick a catalog from your addons and (when the catalog offers it) a genre,
 * then browse a grid of posters that loads more as you scroll.
 */
@Composable
fun BrowseScreen(type: String, onOpen: (type: String, id: String) -> Unit) {
    val app = App.instance
    val profile by app.profiles.current.collectAsState()
    val settings by app.settings.settings.collectAsState(initial = AppSettings())
    val addons by app.addons.enabled.collectAsState(initial = emptyList())
    val catalogs = addons.flatMap { a -> a.manifest.catalogs.filter { it.type == type && it.browsable }.map { CatalogRow(a, it) } }

    var catalogKey by remember(type) { mutableStateOf<String?>(null) }
    val catalog = catalogs.firstOrNull { it.key == catalogKey } ?: catalogs.firstOrNull()
    var genre by remember(catalog?.key) { mutableStateOf(if (catalog?.def?.genreRequired == true) catalog.def.genres.firstOrNull() else null) }
    var openMenu by remember { mutableStateOf<String?>(null) }   // "catalog" / "genre" / null

    var items by remember(catalog?.key, genre) { mutableStateOf<List<Meta>>(emptyList()) }
    var loading by remember(catalog?.key, genre) { mutableStateOf(true) }
    var endReached by remember(catalog?.key, genre) { mutableStateOf(false) }
    val grid = rememberLazyGridState()

    suspend fun loadMore() {
        val c = catalog ?: return
        if (endReached) return
        loading = true
        val page = runCatching { app.addons.fetchCatalog(c, skip = items.size, genre = genre) }.getOrDefault(emptyList())
        val fresh = filterForProfile(page.filter { m -> items.none { it.id == m.id } }, profile, settings.omdbApiKey)
        if (page.isEmpty() || page.all { m -> items.any { it.id == m.id } }) endReached = true
        items = items + fresh
        loading = false
    }

    LaunchedEffect(catalog?.key, genre) { loadMore() }
    // Infinite scroll: fetch the next page when the last rows come into view.
    LaunchedEffect(grid, catalog?.key, genre) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .collect { last -> if (!loading && !endReached && items.isNotEmpty() && last >= items.size - 8) loadMore() }
    }
    BackHandler(enabled = openMenu != null) { openMenu = null }

    Column(Modifier.fillMaxSize().padding(start = 40.dp, end = 48.dp, top = 32.dp)) {
        Text(if (type == "movie") "Movies" else "TV Series", fontSize = 34.sp, fontWeight = FontWeight.Bold)

        if (catalogs.isEmpty()) {
            Text("None of your addons has a ${if (type == "movie") "movie" else "series"} catalog yet. Add one in Settings → Addons.",
                color = Muted, modifier = Modifier.padding(top = 24.dp))
            return@Column
        }

        Box(Modifier.fillMaxSize().padding(top = 18.dp)) {
            // Poster grid underneath the menus.
            LazyVerticalGrid(
                state = grid,
                columns = GridCells.Adaptive(posterWidth(settings.posterSize) + 4.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
                contentPadding = PaddingValues(top = 92.dp, bottom = 48.dp, start = 4.dp, end = 4.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(items, key = { it.id }) { meta ->
                    GridPoster(meta, posterWidth(settings.posterSize), settings.showRatingBadges, onClick = { onOpen(meta.type, meta.id) })
                }
            }
            if (items.isEmpty()) {
                Text(if (loading) "Loading…" else "Nothing in this catalog.", color = Muted, modifier = Modifier.padding(top = 110.dp))
            }

            // Catalog + Genre menus, drawn over the grid when open.
            Row(Modifier.fillMaxWidth().zIndex(1f), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Dropdown(
                    label = "Catalog",
                    value = catalog?.def?.name ?: catalog?.def?.id ?: "",
                    options = catalogs.map { (it.def.name ?: it.def.id) + if (catalogs.count { c -> c.def.name == it.def.name } > 1) " · ${it.addon.manifest.name}" else "" },
                    selectedIndex = catalogs.indexOf(catalog),
                    open = openMenu == "catalog",
                    onToggle = { openMenu = if (openMenu == "catalog") null else "catalog" },
                    onSelect = { i -> catalogKey = catalogs[i].key; openMenu = null },
                    modifier = Modifier.weight(1f),
                )
                val genres = catalog?.def?.genres.orEmpty()
                val genreOptions = if (catalog?.def?.genreRequired == true) genres else listOf("Default") + genres
                Dropdown(
                    label = "Genre",
                    value = genre ?: "Default",
                    options = genreOptions,
                    selectedIndex = genreOptions.indexOf(genre ?: "Default"),
                    open = openMenu == "genre",
                    enabled = genres.isNotEmpty(),
                    onToggle = { openMenu = if (openMenu == "genre") null else "genre" },
                    onSelect = { i -> genre = genreOptions[i].takeUnless { it == "Default" }; openMenu = null },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun Dropdown(
    label: String,
    value: String,
    options: List<String>,
    selectedIndex: Int,
    open: Boolean,
    onToggle: () -> Unit,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val accent = MaterialTheme.colorScheme.primary
    val firstItem = remember { FocusRequester() }
    Column(modifier) {
        Surface(
            onClick = onToggle,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = accent.copy(alpha = 0.18f), contentColor = TextMain,
                focusedContainerColor = accent, focusedContentColor = Color(0xFF0A0D08),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        ) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label, fontSize = 12.sp)
                    Text(value, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                Icon(if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(26.dp))
            }
        }
        if (open) {
            LazyColumn(
                Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(max = 420.dp)
                    .background(Panel.copy(alpha = 0.98f), RoundedCornerShape(16.dp)).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(options) { i, opt ->
                    Surface(
                        onClick = { onSelect(i) },
                        modifier = Modifier.fillMaxWidth().then(if (i == selectedIndex.coerceAtLeast(0)) Modifier.focusRequester(firstItem) else Modifier),
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (i == selectedIndex) accent.copy(alpha = 0.25f) else Color.Transparent,
                            contentColor = TextMain,
                            focusedContainerColor = accent, focusedContentColor = Color(0xFF0A0D08),
                        ),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                    ) {
                        Text(opt, fontSize = 17.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                    }
                }
            }
            LaunchedEffect(Unit) { runCatching { firstItem.requestFocus() } }
        }
    }
}
