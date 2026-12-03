package com.forbiddenvideo.tv.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.forbiddenvideo.tv.data.Meta
import com.forbiddenvideo.tv.data.PlaybackRequest
import com.forbiddenvideo.tv.debrid.LoadProgress
import com.forbiddenvideo.tv.ui.Background
import com.forbiddenvideo.tv.ui.Muted

/**
 * Nuvio-style loading screen, shown while any stream starts:
 * the title's backdrop fills the screen, its logo sits in the middle and fills with colour as the stream loads.
 * Debrid results fill by the service's progress when it reports one; otherwise the fill loops.
 * The title, season and episode pulse gently while waiting.
 */
@Composable
fun StreamLoadingScreen(
    request: PlaybackRequest,
    meta: Meta,
    progress: LoadProgress?,         // null = direct stream; set while debrid prepares a torrent result
    showStatus: Boolean,
) {
    val accent = MaterialTheme.colorScheme.primary

    // Season / episode from the episode list, or from an id like "tt1234567:2:5".
    val video = meta.videos?.firstOrNull { it.id == request.videoId }
    val idParts = request.videoId.split(':')
    val season = video?.season ?: idParts.getOrNull(idParts.size - 2)?.toIntOrNull()?.takeIf { idParts.size >= 3 }
    val episode = video?.episode ?: idParts.lastOrNull()?.toIntOrNull()?.takeIf { idParts.size >= 3 }
    val episodeTitle = video?.label ?: request.episodeLabel?.substringAfter(" · ", "")?.takeIf { it.isNotBlank() }

    val anim = rememberInfiniteTransition(label = "loading")
    val pulse by anim.animateFloat(
        0.45f, 1f, infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse",
    )
    // Direct streams have no measurable progress: sweep the fill instead.
    val sweep by anim.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart), label = "sweep")
    val measured by animateFloatAsState((progress?.percent ?: 0) / 100f, tween(500), label = "fill")
    val hasMeasured = progress != null && progress.percent > 0
    val fill = if (hasMeasured) measured else if (progress == null) sweep else 0f

    Box(Modifier.fillMaxSize().background(Background)) {
        // Full-screen backdrop, anchored to the top-right like the details page.
        (meta.background ?: meta.poster)?.let {
            AsyncImage(
                model = it, contentDescription = null,
                contentScale = ContentScale.Crop, alignment = Alignment.TopEnd,
                modifier = Modifier.fillMaxSize().alpha(0.55f),
            )
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x66000000), Color(0x33000000), Color(0xE6000000)))))
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color.Transparent, Background.copy(alpha = 0.85f)), radius = 1400f)))

        Column(
            Modifier.align(Alignment.Center).padding(horizontal = 120.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Logo stack: a dim grey copy underneath, the full-colour copy revealed left-to-right by the fill.
            Box(Modifier.width(520.dp).height(180.dp).alpha(if (hasMeasured) 1f else pulse), contentAlignment = Alignment.Center) {
                LogoLayer(meta, dimmed = true)
                Box(
                    Modifier.fillMaxSize().drawWithContent {
                        clipRect(right = size.width * fill.coerceIn(0f, 1f)) { this@drawWithContent.drawContent() }
                    },
                    contentAlignment = Alignment.Center,
                ) { LogoLayer(meta, dimmed = false) }
            }

            if (season != null || episode != null) {
                Text(
                    listOfNotNull(season?.let { if (it == 0) "Specials" else "Season $it" }, episode?.let { "Episode $it" }).joinToString("  ·  "),
                    modifier = Modifier.padding(top = 18.dp).alpha(pulse),
                    fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = accent,
                )
                episodeTitle?.let {
                    Text(it, modifier = Modifier.padding(top = 4.dp).alpha(pulse), fontSize = 17.sp, color = Muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                // Movies: the release year pulses under the logo instead of season / episode.
                meta.releaseInfo?.takeIf { it.isNotBlank() }?.let {
                    Text(it, modifier = Modifier.padding(top = 18.dp).alpha(pulse), fontSize = 20.sp, color = Muted)
                }
            }

            // Debrid status line is hidden unless turned on in Settings → Playback.
            if (showStatus && progress != null) {
                Text(
                    progress.message + if (progress.percent in 1..99) "  ·  ${progress.percent}%" else "",
                    modifier = Modifier.padding(top = 28.dp), fontSize = 13.sp, color = Muted,
                )
            }
        }

    }
}

/** The title's logo image if the addon provides one, otherwise the title in big bold type. */
@Composable
private fun BoxScope.LogoLayer(meta: Meta, dimmed: Boolean) {
    val grey = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
    if (meta.logo != null) {
        AsyncImage(
            model = meta.logo, contentDescription = if (dimmed) meta.name else null,
            contentScale = ContentScale.Fit,
            colorFilter = if (dimmed) grey else null,
            modifier = Modifier.fillMaxSize().alpha(if (dimmed) 0.3f else 1f),
        )
    } else {
        Text(
            meta.name.uppercase(),
            modifier = Modifier.fillMaxWidth().align(Alignment.Center),
            textAlign = TextAlign.Center,
            fontSize = 58.sp, fontWeight = FontWeight.Black, lineHeight = 60.sp, maxLines = 2,
            color = if (dimmed) Color(0x4DE4E8D8) else Color(0xFFE4E8D8),
        )
    }
}
