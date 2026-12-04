package com.forbiddenvideo.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Castle
import androidx.compose.material.icons.rounded.CrueltyFree
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.EmojiNature
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Icecream
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material.icons.rounded.Star
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon

data class Avatar(val id: String, val icon: ImageVector, val top: Long, val bottom: Long)

/** Built-in profile avatars, in the app's grimy palette. */
val Avatars = listOf(
    Avatar("face", Icons.Rounded.Face, 0xFF7BC13A, 0xFF2E4A16),
    Avatar("pets", Icons.Rounded.Pets, 0xFFD9B44A, 0xFF5A4512),
    Avatar("rocket", Icons.Rounded.RocketLaunch, 0xFF4A8FD9, 0xFF14304F),
    Avatar("game", Icons.Rounded.SportsEsports, 0xFF9B5CD9, 0xFF35194F),
    Avatar("music", Icons.Rounded.MusicNote, 0xFFD95C8F, 0xFF4F1930),
    Avatar("soccer", Icons.Rounded.SportsSoccer, 0xFF3AC18A, 0xFF124A33),
    Avatar("magic", Icons.Rounded.AutoAwesome, 0xFFB8F02C, 0xFF3E5210),
    Avatar("bolt", Icons.Rounded.Bolt, 0xFFF5C518, 0xFF5A4806),
    Avatar("fire", Icons.Rounded.LocalFireDepartment, 0xFFD9483B, 0xFF4F1712),
    Avatar("brain", Icons.Rounded.Psychology, 0xFF5CC8D9, 0xFF16454F),
    Avatar("bug", Icons.Rounded.EmojiNature, 0xFF9AA83A, 0xFF383F12),
    Avatar("bunny", Icons.Rounded.CrueltyFree, 0xFFE4A5C8, 0xFF5A2D45),
    Avatar("castle", Icons.Rounded.Castle, 0xFF8C977E, 0xFF2A3022),
    Avatar("car", Icons.Rounded.DirectionsCar, 0xFFC0622B, 0xFF4A220D),
    Avatar("icecream", Icons.Rounded.Icecream, 0xFFF0B8A0, 0xFF5A3526),
    Avatar("star", Icons.Rounded.Star, 0xFFE4E8D8, 0xFF3A4630),
)

fun avatarFor(id: String?): Avatar = Avatars.firstOrNull { it.id == id } ?: Avatars.first()

@Composable
fun AvatarImage(id: String?, size: Dp, modifier: Modifier = Modifier, corner: Dp = size / 5) {
    val a = avatarFor(id)
    Box(
        modifier.size(size).clip(RoundedCornerShape(corner))
            .background(Brush.verticalGradient(listOf(Color(a.top), Color(a.bottom)))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(a.icon, contentDescription = null, tint = Color(0xFF0A0D08).copy(alpha = 0.85f), modifier = Modifier.size(size * 0.58f))
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color.Transparent, Color(0x33000000)))))
    }
}
