package com.nuvio.tv.ui.navigation

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme

private val NETWORK_NAMES = mapOf(
    "netflix" to "Netflix", "prime" to "Prime Video", "appletv" to "Apple TV+", "disney" to "Disney+",
    "hulu" to "Hulu", "max" to "HBO Max", "paramount" to "Paramount+", "peacock" to "Peacock"
)

/** Forbidden Video: Popular Networks tile → pick the network's Movies or TV Shows. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun NetworkPickerDialog(
    networkKey: String,
    onDismiss: () -> Unit,
    onPick: (type: String) -> Unit
) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }
    NuvioDialog(
        onDismiss = onDismiss,
        title = NETWORK_NAMES[networkKey] ?: "Network",
        subtitle = "What would you like to browse?"
    ) {
        Button(
            onClick = { onPick("movie") },
            modifier = Modifier.fillMaxWidth().focusRequester(firstFocus),
            colors = ButtonDefaults.colors(
                containerColor = NuvioTheme.colors.BackgroundCard,
                contentColor = NuvioTheme.colors.TextPrimary
            )
        ) { Text("Movies") }
        Button(
            onClick = { onPick("series") },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.colors(
                containerColor = NuvioTheme.colors.BackgroundCard,
                contentColor = NuvioTheme.colors.TextPrimary
            )
        ) { Text("TV Shows") }
    }
}
