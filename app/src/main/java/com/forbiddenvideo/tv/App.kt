package com.forbiddenvideo.tv

import android.app.Application
import com.forbiddenvideo.tv.data.AddonRepository
import com.forbiddenvideo.tv.data.ImdbRatings
import com.forbiddenvideo.tv.data.PlaybackRequest
import com.forbiddenvideo.tv.data.ProfileRepository
import com.forbiddenvideo.tv.data.SettingsRepository
import com.forbiddenvideo.tv.party.WatchPartyClient
import com.forbiddenvideo.tv.data.IntroDb
import com.forbiddenvideo.tv.data.MetaCache
import com.forbiddenvideo.tv.debrid.DebridResolver
import com.forbiddenvideo.tv.trakt.TraktClient
import com.forbiddenvideo.tv.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Simple service locator — keeps the project free of a DI framework. */
class App : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS) // keeps watch party sockets alive
            .build()
    }
    val addons by lazy { AddonRepository(this, http) }
    val ratings by lazy { ImdbRatings(this, http) }
    val profiles by lazy { ProfileRepository(this) }
    val settings by lazy { SettingsRepository(this) }
    val party by lazy { WatchPartyClient(http) }
    val debrid by lazy { DebridResolver(http) }
    val introDb by lazy { IntroDb(http) }
    val metaCache by lazy { MetaCache(addons) }
    val updater by lazy { Updater(this, http) }
    val trakt by lazy { TraktClient(this, http) }

    /** Handed from the details / party screens to the player screen. */
    var pendingPlayback: PlaybackRequest? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        appScope.launch { addons.ensureDefaults() }
    }

    companion object {
        lateinit var instance: App
            private set
    }
}
