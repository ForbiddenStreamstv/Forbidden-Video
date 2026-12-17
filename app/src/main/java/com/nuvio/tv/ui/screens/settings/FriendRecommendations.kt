package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.core.friends.Friends
import com.nuvio.tv.ui.theme.NuvioTheme

/** Forbidden Video: one friend's recommendations, split into Movies and TV Shows rows. */
@Composable
internal fun FriendRecommendationRows(
    recs: List<Friends.Rec>,
    onOpenTitle: (id: String, type: String) -> Unit,
    onRemove: (Friends.Rec) -> Unit = {},
) {
    val movies = recs.filter { it.type != "series" }
    val shows = recs.filter { it.type == "series" }
    if (recs.isEmpty()) {
        Text(
            "No recommendations yet",
            style = MaterialTheme.typography.bodyMedium,
            color = NuvioTheme.colors.TextSecondary,
            modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
        )
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (movies.isNotEmpty()) RecRow("Movies", movies, onOpenTitle, onRemove)
        if (shows.isNotEmpty()) RecRow("TV Shows", shows, onOpenTitle, onRemove)
    }
}

@Composable
private fun RecRow(
    title: String,
    items: List<Friends.Rec>,
    onOpenTitle: (String, String) -> Unit,
    onRemove: (Friends.Rec) -> Unit,
) {
    var removeTarget by remember { mutableStateOf<Friends.Rec?>(null) }
    removeTarget?.let { rec ->
        val focus = remember { androidx.compose.ui.focus.FocusRequester() }
        androidx.compose.runtime.LaunchedEffect(rec) {
            focus.requestFocusAfterFrames()
        }
        com.nuvio.tv.ui.components.NuvioDialog(
            onDismiss = { removeTarget = null },
            title = rec.name,
            subtitle = rec.note?.let { "${rec.from}: “$it”" } ?: "Recommended by ${rec.from}",
            width = 460.dp,
        ) {
            androidx.tv.material3.Button(
                onClick = { removeTarget = null; onOpenTitle(rec.id, rec.type) },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            ) { Text("Play") }
            androidx.tv.material3.Button(
                onClick = { onRemove(rec); removeTarget = null },
                modifier = Modifier.fillMaxWidth(),
                colors = androidx.tv.material3.ButtonDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundCard,
                    contentColor = Color(0xFFFF8A80),
                ),
            ) { Text("Remove from list") }
            androidx.tv.material3.Button(
                onClick = { removeTarget = null },
                modifier = Modifier.fillMaxWidth(),
                colors = androidx.tv.material3.ButtonDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundCard,
                    contentColor = NuvioTheme.colors.TextPrimary,
                ),
            ) { Text("Cancel") }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "$title (${items.size})",
            style = MaterialTheme.typography.titleSmall,
            color = NuvioTheme.colors.TextSecondary,
            modifier = Modifier.padding(start = 8.dp),
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
        ) {
            items(items, key = { it.type + it.id }) { rec ->
                // Forbidden Video: tap -> pop-up with Play / Delete (no hold menu).
                RecPoster(rec) { removeTarget = rec }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun RecPoster(rec: Friends.Rec, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.width(120.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Card(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .onFocusChanged { focused = it.isFocused },
            shape = CardDefaults.shape(RoundedCornerShape(10.dp)),
            // Slim green outline when highlighted; no growing, so the title below stays visible.
            scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f),
            border = CardDefaults.border(
                focusedBorder = androidx.tv.material3.Border(
                    border = androidx.compose.foundation.BorderStroke(2.dp, Color(0xFF8BFF4A)),
                    shape = RoundedCornerShape(10.dp),
                ),
            ),
            glow = CardDefaults.glow(),
        ) {
            Box(modifier = Modifier.fillMaxSize().background(NuvioTheme.colors.BackgroundCard)) {
                if (rec.poster != null) {
                    AsyncImage(
                        model = rec.poster,
                        contentDescription = rec.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)),
                    )
                } else {
                    Text(
                        rec.name,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.align(Alignment.Center).padding(8.dp),
                    )
                }
            }
        }
        Text(
            rec.name,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
            color = if (focused) Color.White else NuvioTheme.colors.TextSecondary,
        )
        if (focused && rec.note != null) {
            Text(
                "“${rec.note}”",
                style = MaterialTheme.typography.labelSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
                color = Color(0xFF8BFF4A),
            )
        }
    }
}
