package com.nuvio.tv.ui.screens.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import com.nuvio.tv.core.profile.KidsContentFilter
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * Forbidden Video: choose whether a profile is a kids profile and the child's age.
 * If the main profile has a PIN, that PIN is needed first, so a child can't change their own limits.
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
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val firstFocus = remember { FocusRequester() }

    LaunchedEffect(unlocked) { runCatching { firstFocus.requestFocus() } }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(560.dp)
                .background(NuvioTheme.colors.BackgroundCard, RoundedCornerShape(20.dp))
                .padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Kids profile · $profileName", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = NuvioTheme.colors.TextPrimary)

            if (!unlocked) {
                Text("Enter the main profile's PIN to change this.", color = NuvioTheme.colors.TextSecondary)
                Box(
                    Modifier.fillMaxWidth().height(56.dp)
                        .border(2.dp, NuvioTheme.colors.Secondary, RoundedCornerShape(12.dp))
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicTextField(
                        value = pin,
                        onValueChange = { v -> pin = v.filter(Char::isDigit).take(8) },
                        singleLine = true,
                        textStyle = TextStyle(color = NuvioTheme.colors.TextPrimary, fontSize = 22.sp),
                        cursorBrush = SolidColor(NuvioTheme.colors.Secondary),
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth().focusRequester(firstFocus),
                    )
                }
                error?.let { Text(it, color = Color(0xFFE5484D), fontSize = 14.sp) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = {
                        onVerifyParentPin(pin) { ok -> if (ok) { unlocked = true; error = null } else error = "Wrong PIN" }
                    }) { Text("Continue") }
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundElevated),
                    ) { Text("Cancel") }
                }
            } else {
                Text(
                    "Kids profiles only show movies and series rated for the child's age. " +
                        "Unrated titles only show if they are family or kids titles.",
                    color = NuvioTheme.colors.TextSecondary, fontSize = 15.sp,
                )
                KidsContentFilter.AgeChoices.chunked(4).forEachIndexed { rowIndex, row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEachIndexed { i, age ->
                            val selected = age == currentAge
                            Button(
                                onClick = { onSave(age) },
                                modifier = Modifier.width(115.dp).then(if (rowIndex == 0 && i == 0) Modifier.focusRequester(firstFocus) else Modifier),
                                colors = if (selected) ButtonDefaults.colors(
                                    containerColor = NuvioTheme.colors.Secondary,
                                    contentColor = NuvioTheme.colors.OnSecondary,
                                ) else ButtonDefaults.colors(containerColor = NuvioTheme.colors.BackgroundElevated),
                            ) {
                                Text(if (age == null) "Adult" else "Age $age", modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                Text(
                    currentAge?.let { "Now: ${KidsContentFilter.describe(it)}" } ?: "Now: adult (no limits)",
                    color = NuvioTheme.colors.TextSecondary, fontSize = 13.sp,
                )
                if (!requiresParentPin) {
                    Text(
                        "Tip: set a PIN on the main profile (hold it on the profile screen) so kids can't switch to it or change these limits.",
                        color = Color(0xFFD9B44A), fontSize = 13.sp,
                    )
                }
            }
        }
    }
}
