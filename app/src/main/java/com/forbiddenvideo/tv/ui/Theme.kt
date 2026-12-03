package com.forbiddenvideo.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.res.imageResource
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.darkColorScheme
import com.forbiddenvideo.tv.R
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.compose.material3.darkColorScheme as m3Dark

/* Grimy green palette: near-black swamp backgrounds, mossy panels, slime-green accent. */
val Background = Color(0xFF0A0D08)
val Panel = Color(0xFF141A10)
val PanelHigh = Color(0xFF1F2818)
val Muted = Color(0xFF8C977E)
val TextMain = Color(0xFFE4E8D8)   // slightly dirty off-white
val Hazard = Color(0xFFD9483B)
val ImdbYellow = Color(0xFFF5C518)

/** Accent choices shown in Settings → Appearance. The first is the default. */
val AccentColors = linkedMapOf(
    "Slime" to 0xFF7BC13AL,
    "Toxic neon" to 0xFF5FEA2BL,   // the green from the logo
    "Moss" to 0xFF6B8E23L,
    "Sludge" to 0xFF9AA83AL,
    "Radioactive" to 0xFFB8F02CL,
    "Rust" to 0xFFC0622BL,
)
const val DEFAULT_ACCENT = 0xFF7BC13AL

@Composable
fun ForbiddenTheme(accent: Long, content: @Composable () -> Unit) {
    val a = Color(accent)
    val tv = darkColorScheme(
        primary = a, onPrimary = Color(0xFF0A0D08),
        secondary = a, background = Background, onBackground = TextMain,
        surface = Panel, onSurface = TextMain, surfaceVariant = PanelHigh, onSurfaceVariant = Muted,
        border = a.copy(alpha = 0.5f),
    )
    val m3 = m3Dark(
        primary = a, onPrimary = Color(0xFF0A0D08), background = Background, surface = Panel,
        onSurface = TextMain, onBackground = TextMain, outline = Muted,
    )
    val grain = ImageBitmap.imageResource(R.drawable.grain)
    val grainBrush = remember(grain) { ShaderBrush(ImageShader(grain, TileMode.Repeated, TileMode.Repeated)) }

    M3Theme(colorScheme = m3) {
        MaterialTheme(colorScheme = tv) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                colors = SurfaceDefaults.colors(containerColor = Background, contentColor = TextMain),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Background)
                        .drawBehind {
                            // Sickly green glow from the top, dark vignette at the edges, film grain on top.
                            drawRect(Brush.radialGradient(
                                listOf(a.copy(alpha = 0.10f), Color.Transparent),
                                center = center.copy(y = 0f), radius = size.maxDimension * 0.7f,
                            ))
                            drawRect(Brush.radialGradient(
                                listOf(Color.Transparent, Color(0xCC000000)),
                                center = center, radius = size.maxDimension * 0.75f,
                            ))
                            drawRect(grainBrush, alpha = 0.07f)
                        },
                ) {
                    CompositionLocalProvider(LocalContentColor provides TextMain) { content() }
                }
            }
        }
    }
}
