package com.nuvio.tv.ui.screens.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import com.nuvio.tv.core.profile.KidsContentFilter
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * Forbidden Video: pick a kids profile's age group (Off, 0–4, 4–6, 6–9, tweens).
 * If the main profile has a PIN, it is entered first with on-screen number buttons
 * (works with any TV remote), so a child can't change their own limits.
 */
@Composable
fun KidsAgeDialog(
    profileName: String,
    currentAge: Int?,
    requiresParentPin: Boolean,
    onVerifyParentPin: (pin: String, done: (Boolean) -> Unit) -> Unit,
    onSave: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    var unlocked by remember { mutableStateOf(!requiresParentPin) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(460.dp)
                .background(NuvioTheme.colors.BackgroundCard, RoundedCornerShape(20.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "Kids profile · $profileName",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = NuvioTheme.colors.TextPrimary
            )
            if (!unlocked) {
                ParentPinPad(
                    onSubmit = { pin, showError ->
                        onVerifyParentPin(pin) { ok -> if (ok) unlocked = true else showError() }
                    },
                    onCancel = onDismiss
                )
            } else {
                AgeList(
                    currentAge = currentAge,
                    onPick = onSave
                )
            }
        }
    }
}

@Composable
private fun AgeList(currentAge: Int?, onPick: (Int?) -> Unit) {
    val choices = KidsContentFilter.AgeChoices
    val selectedIndex = choices.indexOf(currentAge?.let { KidsContentFilter.maxTierForAge(it) }).coerceAtLeast(0)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (selectedIndex - 2).coerceAtLeast(0))
    val selectedFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        repeat(2) { withFrameNanos { } }
        runCatching { selectedFocus.requestFocus() }
    }

    Text(
        "Choose the child's age group. Only movies and shows rated for that group will show; unrated titles are hidden.",
        color = NuvioTheme.colors.TextSecondary,
        fontSize = 14.sp
    )
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 360.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        itemsIndexed(choices) { index, age ->
            val selected = index == selectedIndex
            Button(
                onClick = { onPick(age) },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (selected) Modifier.focusRequester(selectedFocus) else Modifier),
                colors = if (selected) ButtonDefaults.colors(
                    containerColor = NuvioTheme.colors.Secondary,
                    contentColor = NuvioTheme.colors.OnSecondary,
                ) else ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundElevated),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (age == null) "Off (adult)" else KidsContentFilter.groupLabel(age), fontWeight = FontWeight.SemiBold)
                    Text(
                        if (age == null) "Everything" else KidsContentFilter.describe(age),
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun ParentPinPad(
    onSubmit: (pin: String, showError: () -> Unit) -> Unit,
    onCancel: () -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val firstKey = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        repeat(2) { withFrameNanos { } }
        runCatching { firstKey.requestFocus() }
    }

    Text("Enter the main profile's PIN", color = NuvioTheme.colors.TextSecondary)
    Text(
        if (pin.isEmpty()) "– – – –" else "●".repeat(pin.length),
        fontSize = 28.sp,
        color = NuvioTheme.colors.TextPrimary,
        modifier = Modifier.fillMaxWidth()
    )
    error?.let { Text(it, color = Color(0xFFE5484D), fontSize = 14.sp) }

    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "OK"))
    rows.forEachIndexed { r, row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEachIndexed { c, key ->
                Button(
                    onClick = {
                        when (key) {
                            "⌫" -> pin = pin.dropLast(1)
                            "OK" -> if (pin.isNotEmpty()) onSubmit(pin) {
                                error = "Wrong PIN"
                                pin = ""
                            }
                            else -> if (pin.length < 8) { pin += key; error = null }
                        }
                    },
                    modifier = Modifier
                        .width(128.dp)
                        .then(if (r == 0 && c == 0) Modifier.focusRequester(firstKey) else Modifier),
                    colors = if (key == "OK") ButtonDefaults.colors(
                        containerColor = NuvioTheme.colors.Secondary,
                        contentColor = NuvioTheme.colors.OnSecondary
                    ) else ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundElevated),
                ) {
                    Text(key, modifier = Modifier.fillMaxWidth(), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    Button(
        onClick = onCancel,
        colors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundElevated),
    ) { Text("Cancel") }
}
