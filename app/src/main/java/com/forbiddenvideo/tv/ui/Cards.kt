package com.forbiddenvideo.tv.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Glow
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.forbiddenvideo.tv.App
import com.forbiddenvideo.tv.data.HistoryItem
import com.forbiddenvideo.tv.data.Meta
import kotlinx.coroutines.delay

@Composable
private fun focusBorder() = CardDefaults.border(
    focusedBorder = Border(BorderStroke(3.dp, MaterialTheme.colorScheme.primary), shape = RoundedCornerShape(10.dp)),
)

@Composable
private fun focusGlow() = CardDefaults.glow(focusedGlow = Glow(MaterialTheme.colorScheme.primary.copy(alpha = 0.55f), 14.dp))

/**
 * Poster card for home rows. When it stays highlighted for [expandAfterMs] it widens into a 16:9 card
 * showing the title's backdrop with its logo on top (or the title in bold type when there's no logo).
 */
@Composable
fun ExpandingPosterCard(
    meta: Meta,
    width: Dp,
    showRating: Boolean,
    onFocused: (Meta) -> Unit,
    onClick: () -> Unit,
    expandAfterMs: Long = 5000,
) {
    val height = width * 1.5f
    var focused by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var full by remember(meta.id) { mutableStateOf(App.instance.metaCache.peek(meta.id) ?: meta) }

    LaunchedEffect(focused) {
        if (!focused) { expanded = false; return@LaunchedEffect }
        full = App.instance.metaCache.full(meta)
        delay(expandAfterMs)
        expanded = true
    }
    val cardWidth by animateDpAsState(if (expanded) height * 16f / 9f else width, tween(450), label = "cardWidth")

    Card(
        onClick = onClick,
        modifier = Modifier.width(cardWidth).height(height).onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) onFocused(meta)
        },
        border = focusBorder(), glow = focusGlow(),
        scale = CardDefaults.scale(focusedScale = 1.04f),
    ) {
        Box(Modifier.fillMaxSize().background(PanelHigh)) {
            val image = if (expanded) full.background ?: full.poster else meta.poster ?: full.poster
            if (image != null) {
                AsyncImage(model = image, contentDescription = meta.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Text(meta.name, Modifier.align(Alignment.Center).padding(8.dp), fontSize = 14.sp)
            }
            if (expanded) {
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))))
                TitleLogo(full, Modifier.align(Alignment.BottomStart).padding(14.dp), maxWidth = cardWidth * 0.55f, maxHeight = 64.dp, fontSize = 20.sp)
            } else if (showRating && !meta.imdbRating.isNullOrBlank()) {
                ImdbBadge(meta.imdbRating, Modifier.align(Alignment.TopEnd).padding(6.dp))
            }
        }
    }
}

/** The title's logo image, or its name in bold type when the addon has no logo. */
@Composable
fun TitleLogo(meta: Meta, modifier: Modifier = Modifier, maxWidth: Dp, maxHeight: Dp, fontSize: androidx.compose.ui.unit.TextUnit) {
    if (meta.logo != null) {
        AsyncImage(
            model = meta.logo, contentDescription = meta.name, contentScale = ContentScale.Fit,
            alignment = Alignment.BottomStart,
            modifier = modifier.widthIn(max = maxWidth).heightIn(max = maxHeight),
        )
    } else {
        Text(
            meta.name, modifier = modifier.widthIn(max = maxWidth), fontSize = fontSize, fontWeight = FontWeight.Black,
            maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = fontSize * 1.05f,
        )
    }
}

/** Wide Continue Watching card with "time left", the title and a progress bar, like the reference screens. */
@Composable
fun ContinueCard(item: HistoryItem, width: Dp, onFocused: (Meta) -> Unit, onClick: () -> Unit) {
    val base = Meta(id = item.metaId, type = item.type, name = item.name, poster = item.poster)
    var full by remember(item.metaId) { mutableStateOf(App.instance.metaCache.peek(item.metaId) ?: base) }
    LaunchedEffect(item.metaId) { full = App.instance.metaCache.full(base) }
    val leftMin = ((item.durationMs - item.positionMs) / 60000).coerceAtLeast(1)
    val left = if (leftMin >= 60) "${leftMin / 60}h ${leftMin % 60}m left" else "${leftMin}m left"

    Card(
        onClick = onClick,
        modifier = Modifier.width(width).height(width * 9f / 16f).onFocusChanged { if (it.isFocused) onFocused(full) },
        border = focusBorder(), glow = focusGlow(),
        scale = CardDefaults.scale(focusedScale = 1.04f),
    ) {
        Box(Modifier.fillMaxSize().background(PanelHigh)) {
            (full.background ?: item.poster)?.let {
                AsyncImage(model = it, contentDescription = item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))))
            Text(
                left, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
                    .background(Color(0xB3000000), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
            )
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
                Text(
                    item.name + (item.episodeLabel?.substringBefore(" · ")?.let { "  ·  $it" } ?: ""),
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                )
                Box(Modifier.fillMaxWidth().height(4.dp).background(Color(0x55FFFFFF))) {
                    val p = if (item.durationMs > 0) (item.positionMs.toFloat() / item.durationMs).coerceIn(0f, 1f) else 0f
                    Box(Modifier.fillMaxWidth(p).height(4.dp).background(MaterialTheme.colorScheme.primary))
                }
            }
        }
    }
}

/** Plain poster used in grids (Movies / TV Shows / Search / Library), with the name underneath. */
@Composable
fun GridPoster(meta: Meta, width: Dp, showRating: Boolean, onClick: () -> Unit, onFocused: (Meta) -> Unit = {}) {
    Column(Modifier.width(width)) {
        Card(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().height(width * 1.5f).onFocusChanged { if (it.isFocused) onFocused(meta) },
            border = focusBorder(), glow = focusGlow(),
            scale = CardDefaults.scale(focusedScale = 1.05f),
        ) {
            Box(Modifier.fillMaxSize().background(PanelHigh)) {
                if (meta.poster != null) {
                    AsyncImage(model = meta.poster, contentDescription = meta.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Text(meta.name, Modifier.align(Alignment.Center).padding(8.dp), fontSize = 13.sp)
                }
                if (showRating && !meta.imdbRating.isNullOrBlank()) {
                    ImdbBadge(meta.imdbRating, Modifier.align(Alignment.TopEnd).padding(6.dp))
                }
            }
        }
        Text(meta.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

