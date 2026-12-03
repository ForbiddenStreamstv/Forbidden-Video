package com.forbiddenvideo.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.forbiddenvideo.tv.App
import com.forbiddenvideo.tv.data.AddonRepository
import com.forbiddenvideo.tv.data.InstalledAddon
import com.forbiddenvideo.tv.ui.Muted
import com.forbiddenvideo.tv.ui.Panel
import com.forbiddenvideo.tv.ui.ScreenTitle
import com.forbiddenvideo.tv.ui.TextInputDialog
import kotlinx.coroutines.launch

@Composable
fun AddonsScreen() {
    val app = App.instance
    val scope = rememberCoroutineScope()
    val addons by app.addons.all.collectAsState(initial = emptyList())
    var adding by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    fun install(url: String) {
        status = "Installing…"
        scope.launch {
            status = app.addons.install(url).fold(
                onSuccess = { "Installed ${it.manifest.name}" },
                onFailure = { "Couldn't install: ${it.message}" },
            )
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 96.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ScreenTitle("Addons", Modifier.weight(1f))
                Button(onClick = { adding = true }) { Text("Install addon") }
            }
            Text(
                "Paste the manifest URL of any Stremio-compatible addon (…/manifest.json or stremio://…). " +
                    "Order matters: addons higher up answer metadata first and their streams are listed first.",
                color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp),
            )
            status?.let { Text(it, modifier = Modifier.padding(top = 8.dp)) }
        }
        if (addons.isEmpty()) {
            item {
                Column(Modifier.padding(top = 24.dp)) {
                    Text("No addons installed.", color = Muted)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { install(AddonRepository.DEFAULT_METADATA_ADDON) }) { Text("Install Cinemeta (catalogs & metadata)") }
                }
            }
        }
        items(addons, key = { it.transportUrl }) { addon ->
            AddonCard(
                addon,
                onToggle = { scope.launch { app.addons.setEnabled(addon.transportUrl, !addon.enabled) } },
                onUp = { scope.launch { app.addons.move(addon.transportUrl, -1) } },
                onDown = { scope.launch { app.addons.move(addon.transportUrl, +1) } },
                onRemove = { scope.launch { app.addons.remove(addon.transportUrl) } },
            )
        }
    }

    if (adding) {
        TextInputDialog("Addon manifest URL", hint = "https://example.com/manifest.json", onDismiss = { adding = false }) {
            adding = false
            if (it.isNotBlank()) install(it)
        }
    }
}

@Composable
private fun AddonCard(addon: InstalledAddon, onToggle: () -> Unit, onUp: () -> Unit, onDown: () -> Unit, onRemove: () -> Unit) {
    val m = addon.manifest
    Row(
        Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(12.dp)).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(model = m.logo, contentDescription = null, modifier = Modifier.size(56.dp))
        Spacer(Modifier.size(16.dp))
        Column(Modifier.weight(1f)) {
            Text("${m.name}  v${m.version}" + if (!addon.enabled) "  (disabled)" else "",
                color = if (addon.enabled) com.forbiddenvideo.tv.ui.TextMain else Muted)
            Text(m.description, color = Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val resources = m.resources.joinToString(", ") {
                (it as? kotlinx.serialization.json.JsonPrimitive)?.content
                    ?: (it as? kotlinx.serialization.json.JsonObject)?.get("name")?.toString()?.trim('"') ?: "?"
            }
            Text("Provides: $resources · Types: ${m.types.joinToString(", ")} · ${m.catalogs.size} catalogs",
                color = Muted, fontSize = 11.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = onUp) { Text("↑") }
            OutlinedButton(onClick = onDown) { Text("↓") }
            OutlinedButton(onClick = onToggle) { Text(if (addon.enabled) "Disable" else "Enable") }
            OutlinedButton(onClick = onRemove) { Text("Remove") }
        }
    }
}
