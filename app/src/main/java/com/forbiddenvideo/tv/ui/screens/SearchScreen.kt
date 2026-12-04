package com.forbiddenvideo.tv.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.forbiddenvideo.tv.App
import com.forbiddenvideo.tv.data.AppSettings
import com.forbiddenvideo.tv.data.Meta
import com.forbiddenvideo.tv.ui.GridPoster
import com.forbiddenvideo.tv.ui.Muted
import com.forbiddenvideo.tv.ui.SectionHeader
import com.forbiddenvideo.tv.ui.TextMain
import com.forbiddenvideo.tv.ui.filterForProfile
import com.forbiddenvideo.tv.ui.posterWidth
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * Search: mic button + search bar. Results appear as you type (from 2 characters),
 * split into Movies and TV Shows. Voice search uses the TV's own speech recognizer (the remote's mic).
 */
@Composable
fun SearchScreen(onOpen: (type: String, id: String) -> Unit) {
    val app = App.instance
    val context = LocalContext.current
    val profile by app.profiles.current.collectAsState()
    val settings by app.settings.settings.collectAsState(initial = AppSettings())
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Meta>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary

    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { query = it }
    }
    fun startVoice() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say a movie or TV show")
        try { voice.launch(intent) } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "Voice search isn't available on this device", Toast.LENGTH_LONG).show()
        }
    }

    // Live search: waits until typing pauses, from 2 characters.
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) { results = null; searching = false; return@LaunchedEffect }
        delay(450)
        searching = true
        val found = app.addons.search(app.addons.enabled.first(), q)
        results = filterForProfile(found, profile, settings.omdbApiKey)
        searching = false
    }

    Column(Modifier.fillMaxSize().padding(start = 40.dp, end = 48.dp, top = 32.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                onClick = { startVoice() },
                modifier = Modifier.size(64.dp),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = accent.copy(alpha = 0.22f), contentColor = TextMain,
                    focusedContainerColor = accent, focusedContentColor = Color(0xFF0A0D08),
                ),
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Mic, contentDescription = "Voice search", modifier = Modifier.size(28.dp))
                }
            }
            Box(
                Modifier.padding(start = 16.dp).fillMaxWidth().height(64.dp)
                    .background(accent.copy(alpha = if (fieldFocused) 0.30f else 0.16f), RoundedCornerShape(16.dp))
                    .border(BorderStroke(if (fieldFocused) 3.dp else 1.dp, if (fieldFocused) TextMain else accent.copy(alpha = 0.5f)), RoundedCornerShape(16.dp))
                    .padding(horizontal = 22.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) Text("Search movies & series", color = TextMain.copy(alpha = 0.75f), fontSize = 18.sp)
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = TextMain, fontSize = 18.sp),
                    cursorBrush = SolidColor(accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { }),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { fieldFocused = it.isFocused },
                )
            }
        }

        val r = results
        when {
            r == null && !searching -> EmptyState("Start Searching", "Enter at least 2 characters")
            searching && r == null -> EmptyState("Searching…", "Asking your addons")
            r != null && r.isEmpty() -> EmptyState("No results", "Try another title, or install an addon with a search catalog")
            r != null -> {
                val movies = r.filter { it.type == "movie" }
                val shows = r.filter { it.type == "series" }
                val other = r.filter { it.type != "movie" && it.type != "series" }
                LazyColumn(contentPadding = PaddingValues(top = 12.dp, bottom = 48.dp)) {
                    if (movies.isNotEmpty()) item { ResultRow("Movies", movies, settings, onOpen) }
                    if (shows.isNotEmpty()) item { ResultRow("TV Shows", shows, settings, onOpen) }
                    if (other.isNotEmpty()) item { ResultRow("Other", other, settings, onOpen) }
                }
            }
        }
    }
}

@Composable
private fun ResultRow(title: String, metas: List<Meta>, settings: AppSettings, onOpen: (String, String) -> Unit) {
    SectionHeader(title)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 10.dp, horizontal = 4.dp)) {
        items(metas, key = { it.id }) { meta ->
            GridPoster(meta, posterWidth(settings.posterSize), settings.showRatingBadges, onClick = { onOpen(meta.type, meta.id) })
        }
    }
}

@Composable
private fun EmptyState(title: String, subtitle: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(84.dp), tint = TextMain)
            Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
            Text(subtitle, fontSize = 16.sp, color = Muted, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
