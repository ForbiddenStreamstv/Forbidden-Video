package com.forbiddenvideo.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Button
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Glow
import androidx.compose.foundation.BorderStroke
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Switch
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.forbiddenvideo.tv.data.Meta

fun posterWidth(size: String): Dp = when (size) {
    "Small" -> 110.dp
    "Large" -> 170.dp
    else -> 140.dp
}

@Composable
fun PosterCard(
    meta: Meta,
    width: Dp,
    showRating: Boolean,
    onClick: () -> Unit,
    subtitle: String? = null,
    progress: Float? = null,
) {
    Column(Modifier.width(width)) {
        Card(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
            border = CardDefaults.border(
                focusedBorder = Border(BorderStroke(3.dp, MaterialTheme.colorScheme.primary), shape = RoundedCornerShape(8.dp)),
            ),
            glow = CardDefaults.glow(focusedGlow = Glow(MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), 14.dp)),
        ) {
            Box(Modifier.fillMaxSize().background(PanelHigh)) {
                if (meta.poster != null) {
                    AsyncImage(
                        model = meta.poster, contentDescription = meta.name,
                        contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(meta.name, Modifier.align(Alignment.Center).padding(8.dp), fontSize = 13.sp)
                }
                if (showRating && !meta.imdbRating.isNullOrBlank()) {
                    ImdbBadge(meta.imdbRating, Modifier.align(Alignment.TopEnd).padding(6.dp))
                }
                if (progress != null) {
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x66000000))) {
                        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).background(MaterialTheme.colorScheme.primary))
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(meta.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
        if (subtitle != null) Text(subtitle, maxLines = 1, color = Muted, fontSize = 11.sp)
    }
}

@Composable
fun ImdbBadge(rating: String, modifier: Modifier = Modifier) {
    Row(
        modifier.background(Color(0xCC000000), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("IMDb", color = Color.Black, fontSize = 9.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.background(ImdbYellow, RoundedCornerShape(2.dp)).padding(horizontal = 3.dp))
        Spacer(Modifier.width(4.dp))
        Text(rating, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun AgeBadge(rated: String) {
    Text(
        rated, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.background(PanelHigh, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
fun ScreenTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
}

@Composable
fun SectionHeader(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = Muted, modifier = Modifier.padding(top = 20.dp, bottom = 6.dp))
}

@Composable
fun ToggleRow(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        selected = false,
        onClick = { onChange(!checked) },
        headlineContent = { Text(title) },
        supportingContent = if (subtitle != null) { { Text(subtitle, color = Muted) } } else null,
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
    )
}

/** Pressing OK cycles through the options — the most remote-friendly way to pick from a short list. */
@Composable
fun ChoiceRow(title: String, value: String, options: List<String>, onChange: (String) -> Unit) {
    ListItem(
        selected = false,
        onClick = { onChange(options[(options.indexOf(value) + 1).mod(options.size)]) },
        headlineContent = { Text(title) },
        trailingContent = { Text(value, color = MaterialTheme.colorScheme.primary) },
    )
}

@Composable
fun ActionRow(title: String, subtitle: String? = null, trailing: String? = null, onClick: () -> Unit) {
    ListItem(
        selected = false,
        onClick = onClick,
        headlineContent = { Text(title) },
        supportingContent = if (subtitle != null) { { Text(subtitle, color = Muted) } } else null,
        trailingContent = if (trailing != null) { { Text(trailing, color = Muted) } } else null,
    )
}

/** Row that opens a text-entry dialog. */
@Composable
fun TextSettingRow(title: String, value: String, hint: String = "", secret: Boolean = false, numeric: Boolean = false, onChange: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    val shown = when {
        value.isBlank() -> "Not set"
        secret -> "••••••"
        else -> value
    }
    ActionRow(title, trailing = shown) { editing = true }
    if (editing) {
        TextInputDialog(title, value, hint, secret, numeric, onDismiss = { editing = false }) {
            onChange(it); editing = false
        }
    }
}

@Composable
fun TextInputDialog(
    title: String,
    initial: String = "",
    hint: String = "",
    secret: Boolean = false,
    numeric: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(520.dp).background(Panel, RoundedCornerShape(16.dp)).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                placeholder = { androidx.compose.material3.Text(hint) },
                singleLine = true,
                visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.NumberPassword else KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { onConfirm(text.trim()) }) { Text("OK") }
                OutlinedButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    }
}

/**
 * Asks for the parental PIN. Calls [onSuccess] immediately when no PIN is set.
 */
@Composable
fun PinDialog(pin: String, reason: String, onDismiss: () -> Unit, onSuccess: () -> Unit) {
    if (pin.isBlank()) {
        androidx.compose.runtime.LaunchedEffect(Unit) { onSuccess() }
        return
    }
    var error by remember { mutableStateOf(false) }
    TextInputDialog(
        title = if (error) "Wrong PIN — try again" else "Enter parental PIN to $reason",
        secret = true, numeric = true, onDismiss = onDismiss,
    ) { entered -> if (entered == pin) onSuccess() else error = true }
}

@Composable
fun CenterMessage(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, color = Muted) }
}
