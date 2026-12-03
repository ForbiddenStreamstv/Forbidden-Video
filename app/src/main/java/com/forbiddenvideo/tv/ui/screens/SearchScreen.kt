package com.forbiddenvideo.tv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.forbiddenvideo.tv.App
import com.forbiddenvideo.tv.data.AppSettings
import com.forbiddenvideo.tv.data.Meta
import com.forbiddenvideo.tv.ui.Muted
import com.forbiddenvideo.tv.ui.PosterCard
import com.forbiddenvideo.tv.ui.ScreenTitle
import com.forbiddenvideo.tv.ui.filterForProfile
import com.forbiddenvideo.tv.ui.posterWidth
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
fun SearchScreen(onOpen: (type: String, id: String) -> Unit) {
    val app = App.instance
    val scope = rememberCoroutineScope()
    val profile by app.profiles.current.collectAsState()
    val settings by app.settings.settings.collectAsState(initial = AppSettings())
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Meta>?>(null) }
    var searching by remember { mutableStateOf(false) }

    fun runSearch() {
        if (query.isBlank()) return
        searching = true
        scope.launch {
            val found = app.addons.search(app.addons.enabled.first(), query.trim())
            results = filterForProfile(found, profile, settings.omdbApiKey)
            searching = false
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 24.dp)) {
        ScreenTitle("Search")
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            placeholder = { androidx.compose.material3.Text("Movies and series…") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { runSearch() }),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        when {
            searching -> Text("Searching your addons…", color = Muted)
            results?.isEmpty() == true -> Text("Nothing found. Search needs an addon with a search catalog (Cinemeta has one).", color = Muted)
            results != null -> LazyVerticalGrid(
                columns = GridCells.Adaptive(posterWidth(settings.posterSize)),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                contentPadding = PaddingValues(bottom = 48.dp),
            ) {
                items(results.orEmpty(), key = { it.id }) { meta ->
                    PosterCard(meta, posterWidth(settings.posterSize), settings.showRatingBadges,
                        subtitle = meta.releaseInfo, onClick = { onOpen(meta.type, meta.id) })
                }
            }
        }
    }
}
