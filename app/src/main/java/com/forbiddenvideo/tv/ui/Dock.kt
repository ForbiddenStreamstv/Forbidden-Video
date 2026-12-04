package com.forbiddenvideo.tv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.ModalNavigationDrawer
import androidx.tv.material3.NavigationDrawerItem
import androidx.tv.material3.NavigationDrawerItemDefaults
import androidx.tv.material3.Text
import androidx.tv.material3.rememberDrawerState
import com.forbiddenvideo.tv.App
import com.forbiddenvideo.tv.Routes
import com.forbiddenvideo.tv.data.AppSettings

private data class DockEntry(val route: String, val label: String, val icon: ImageVector)

private val MainEntries = listOf(
    DockEntry(Routes.HOME, "Home", Icons.Rounded.Home),
    DockEntry(Routes.SEARCH, "Search", Icons.Rounded.Search),
    DockEntry(Routes.MOVIES, "Movies", Icons.Rounded.Movie),
    DockEntry(Routes.SERIES, "TV Shows", Icons.Rounded.Tv),
    DockEntry(Routes.LIBRARY, "Library", Icons.Rounded.VideoLibrary),
)

/**
 * Left dock: icons only until the remote moves left onto it, then it slides open with labels.
 * Profile at the top, then Home / Search / Movies / TV Shows / Library, and Settings at the bottom.
 */
@Composable
fun AppShell(
    currentRoute: String,
    onNavigate: (String) -> Unit,
    onSwitchProfile: () -> Unit,
    content: @Composable () -> Unit,
) {
    val app = App.instance
    val profile by app.profiles.current.collectAsState()
    val settings by app.settings.settings.collectAsState(initial = AppSettings())
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    var pinFor by remember { mutableStateOf<String?>(null) }
    val accent = MaterialTheme.colorScheme.primary

    fun go(route: String) {
        // Kids profiles need the parental PIN for Settings (which also holds Addons).
        if (profile?.isKids == true && route == Routes.SETTINGS && settings.parentalPin.isNotBlank()) pinFor = route
        else if (route != currentRoute) onNavigate(route)
    }

    val itemColors = NavigationDrawerItemDefaults.colors(
        focusedContainerColor = accent,
        focusedContentColor = Background,
        selectedContainerColor = accent.copy(alpha = 0.18f),
        selectedContentColor = accent,
        contentColor = TextMain,
        inactiveContentColor = TextMain.copy(alpha = 0.85f),
    )

    ModalNavigationDrawer(
        drawerState = drawerState,
        scrimBrush = Brush.horizontalGradient(listOf(Background.copy(alpha = 0.96f), Background.copy(alpha = 0.55f), Color.Transparent)),
        drawerContent = { value ->
            Column(Modifier.fillMaxHeight().padding(vertical = 28.dp, horizontal = 12.dp)) {
                NavigationDrawerItem(
                    selected = false,
                    onClick = onSwitchProfile,
                    leadingContent = { AvatarImage(profile?.avatar, 30.dp, corner = 15.dp) },
                    supportingContent = if (value == DrawerValue.Open) ({ Text(if (profile?.isKids == true) "Kids · switch profile" else "Switch profile") }) else null,
                    colors = itemColors,
                ) { Text(profile?.name ?: "Profile") }

                Spacer(Modifier.height(36.dp))

                MainEntries.forEach { e ->
                    NavigationDrawerItem(
                        selected = currentRoute == e.route,
                        onClick = { go(e.route) },
                        leadingContent = { Icon(e.icon, contentDescription = e.label, modifier = Modifier.size(24.dp)) },
                        colors = itemColors,
                        modifier = Modifier.padding(vertical = 4.dp),
                    ) { Text(e.label) }
                }

                Spacer(Modifier.weight(1f))

                NavigationDrawerItem(
                    selected = currentRoute == Routes.SETTINGS,
                    onClick = { go(Routes.SETTINGS) },
                    leadingContent = { Icon(Icons.Rounded.Settings, contentDescription = "Settings", modifier = Modifier.size(24.dp)) },
                    colors = itemColors,
                ) { Text("Settings") }
            }
        },
    ) {
        // Content starts to the right of the closed dock.
        Box(Modifier.fillMaxSize().padding(start = 84.dp)) { content() }
    }

    pinFor?.let { route ->
        PinDialog(settings.parentalPin, "open Settings", onDismiss = { pinFor = null }) {
            pinFor = null
            onNavigate(route)
        }
    }
}
