package com.forbiddenvideo.tv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.forbiddenvideo.tv.App
import com.forbiddenvideo.tv.data.AppSettings
import com.forbiddenvideo.tv.data.Meta
import com.forbiddenvideo.tv.ui.ContinueCard
import com.forbiddenvideo.tv.ui.GridPoster
import com.forbiddenvideo.tv.ui.Muted
import com.forbiddenvideo.tv.ui.SectionHeader
import com.forbiddenvideo.tv.ui.filterForProfile
import com.forbiddenvideo.tv.ui.posterWidth

/** Library: Continue Watching and this profile's My List. */
@Composable
fun LibraryScreen(onOpen: (type: String, id: String) -> Unit, onResume: () -> Unit) {
    val app = App.instance
    val profile by app.profiles.current.collectAsState()
    val settings by app.settings.settings.collectAsState(initial = AppSettings())
    val history by remember(profile?.id) { app.profiles.history(profile?.id ?: "none").flow }.collectAsState(initial = emptyList())
    val myList by remember(profile?.id) { app.profiles.myList(profile?.id ?: "none").flow }.collectAsState(initial = emptyList())
    val visible by produceState(emptyList<Meta>(), myList, profile?.id) {
        value = filterForProfile(myList.map { Meta(id = it.id, type = it.type, name = it.name, poster = it.poster) }, profile, settings.omdbApiKey)
    }
    val w = posterWidth(settings.posterSize)

    LazyVerticalGrid(
        columns = GridCells.Adaptive(w + 4.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
        contentPadding = PaddingValues(start = 40.dp, end = 48.dp, top = 32.dp, bottom = 48.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { Text("Library", fontSize = 34.sp, fontWeight = FontWeight.Bold) }
        if (history.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                androidx.compose.foundation.layout.Column {
                    SectionHeader("Continue Watching")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 10.dp, horizontal = 4.dp)) {
                        rowItems(history, key = { it.metaId }) { h ->
                            ContinueCard(h, 280.dp, onFocused = {}) { startFromHistory(app, h); onResume() }
                        }
                    }
                }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { SectionHeader("My List") }
        if (visible.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text("Nothing saved yet. Press \"+ My List\" on any movie or series.", color = Muted, modifier = Modifier.padding(top = 4.dp))
            }
        }
        items(visible, key = { it.id }) { meta ->
            GridPoster(meta, w, settings.showRatingBadges, onClick = { onOpen(meta.type, meta.id) })
        }
    }
}
