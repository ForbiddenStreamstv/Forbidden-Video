package com.forbiddenvideo.tv

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.forbiddenvideo.tv.data.AppSettings
import com.forbiddenvideo.tv.ui.ForbiddenTheme
import com.forbiddenvideo.tv.ui.screens.AddonsScreen
import com.forbiddenvideo.tv.ui.screens.DetailScreen
import com.forbiddenvideo.tv.ui.screens.HomeScreen
import com.forbiddenvideo.tv.ui.screens.PlayerScreen
import com.forbiddenvideo.tv.ui.screens.ProfileEditScreen
import com.forbiddenvideo.tv.ui.screens.ProfilePickerScreen
import com.forbiddenvideo.tv.ui.screens.SearchScreen
import com.forbiddenvideo.tv.ui.screens.SettingsScreen
import com.forbiddenvideo.tv.ui.screens.WatchPartyScreen

object Routes {
    const val PROFILES = "profiles"
    const val PROFILE_EDIT = "profileEdit/{id}"
    const val HOME = "home"
    const val SEARCH = "search"
    const val ADDONS = "addons"
    const val SETTINGS = "settings"
    const val PARTY = "party"
    const val PLAYER = "player"
    const val DETAIL = "detail/{type}/{id}"

    fun detail(type: String, id: String) = "detail/$type/${Uri.encode(id)}"
    fun profileEdit(id: String) = "profileEdit/${Uri.encode(id)}"
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as App
        setContent {
            val settings by app.settings.settings.collectAsState(initial = AppSettings())
            ForbiddenTheme(accent = settings.accentColor) {
                AppNavigation(rememberNavController())
            }
        }
    }
}

@Composable
private fun AppNavigation(nav: NavHostController) {
    NavHost(navController = nav, startDestination = Routes.PROFILES) {
        composable(Routes.PROFILES) {
            ProfilePickerScreen(
                onProfileChosen = { nav.navigate(Routes.HOME) { popUpTo(Routes.PROFILES) { inclusive = true } } },
                onEdit = { id -> nav.navigate(Routes.profileEdit(id)) },
            )
        }
        composable(Routes.PROFILE_EDIT) { entry ->
            ProfileEditScreen(id = Uri.decode(entry.arguments?.getString("id") ?: "new"), onDone = { nav.popBackStack() })
        }
        composable(Routes.HOME) {
            HomeScreen(
                onOpen = { type, id -> nav.navigate(Routes.detail(type, id)) },
                onResume = { nav.navigate(Routes.PLAYER) },
                onNavigate = { route -> nav.navigate(route) },
                onSwitchProfile = { nav.navigate(Routes.PROFILES) { popUpTo(Routes.HOME) { inclusive = true } } },
            )
        }
        composable(Routes.SEARCH) { SearchScreen(onOpen = { type, id -> nav.navigate(Routes.detail(type, id)) }) }
        composable(Routes.ADDONS) { AddonsScreen() }
        composable(Routes.SETTINGS) { SettingsScreen(onEditProfile = { id -> nav.navigate(Routes.profileEdit(id)) }) }
        composable(Routes.PARTY) { WatchPartyScreen(onStartPlayback = { nav.navigate(Routes.PLAYER) }) }
        composable(Routes.DETAIL) { entry ->
            DetailScreen(
                type = entry.arguments?.getString("type") ?: "movie",
                id = Uri.decode(entry.arguments?.getString("id") ?: ""),
                onPlay = { nav.navigate(Routes.PLAYER) },
            )
        }
        composable(Routes.PLAYER) { PlayerScreen(onExit = { nav.popBackStack() }) }
    }
}
