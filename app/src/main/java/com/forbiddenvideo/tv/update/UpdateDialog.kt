package com.forbiddenvideo.tv.update

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import com.forbiddenvideo.tv.App
import com.forbiddenvideo.tv.BuildConfig
import com.forbiddenvideo.tv.data.AppSettings
import com.forbiddenvideo.tv.ui.Muted
import com.forbiddenvideo.tv.ui.Panel
import kotlinx.coroutines.launch

/** Checks for a new build when the app opens and offers to install it. */
@Composable
fun UpdateCheck(settings: AppSettings) {
    val app = App.instance
    var info by remember { mutableStateOf<UpdateInfo?>(null) }
    LaunchedEffect(settings.autoCheckUpdates) {
        if (settings.autoCheckUpdates) info = app.updater.check()
    }
    info?.let { UpdateDialog(it, onDismiss = { info = null }) }
}

@Composable
fun UpdateDialog(info: UpdateInfo, onDismiss: () -> Unit) {
    val app = App.instance
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var needsPermission by remember { mutableStateOf(false) }

    fun startUpdate() {
        if (app.updater.needsInstallPermission()) { needsPermission = true; app.updater.openInstallPermissionSettings(); return }
        needsPermission = false
        error = null
        progress = 0
        scope.launch {
            runCatching { app.updater.download(info) { progress = it } }
                .onSuccess { progress = null; app.updater.install(it) }
                .onFailure { progress = null; error = it.message ?: "Download failed" }
        }
    }

    Dialog(onDismissRequest = { if (progress == null) onDismiss() }) {
        Column(
            Modifier.width(560.dp).background(Panel, RoundedCornerShape(18.dp)).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Update available", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text("Version ${info.versionName.ifBlank { info.versionCode.toString() }}  ·  you have ${BuildConfig.VERSION_NAME}", color = Muted)
            if (info.notes.isNotBlank()) Text("What's new: ${info.notes}", fontSize = 15.sp)
            when {
                progress != null -> {
                    Text("Downloading… ${progress}%", color = Muted)
                    Box(Modifier.fillMaxWidth().height(6.dp).background(Muted.copy(alpha = 0.3f), RoundedCornerShape(3.dp))) {
                        Box(Modifier.fillMaxWidth((progress ?: 0) / 100f).height(6.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)))
                    }
                }
                needsPermission -> Text(
                    "Allow Forbidden Video to install apps (the switch on the screen that just opened), then press Update now again.",
                    color = Muted, fontSize = 14.sp,
                )
                error != null -> Text("Couldn't download the update: $error", color = com.forbiddenvideo.tv.ui.Hazard, fontSize = 14.sp)
            }
            if (progress == null) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 6.dp)) {
                    Button(onClick = { startUpdate() }) { Text("Update now") }
                    OutlinedButton(onClick = onDismiss) { Text("Later") }
                }
            }
        }
    }
}
