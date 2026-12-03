package com.forbiddenvideo.tv.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "forbidden_video")

/** Small helper for storing a serializable value as JSON in DataStore. */
class JsonPref<T>(
    private val store: DataStore<Preferences>,
    name: String,
    private val serializer: KSerializer<T>,
    private val default: () -> T,
) {
    private val key = stringPreferencesKey(name)

    val flow: Flow<T> = store.data.map { prefs ->
        prefs[key]?.let { runCatching { AppJson.decodeFromString(serializer, it) }.getOrNull() } ?: default()
    }

    suspend fun get(): T = flow.first()
    suspend fun isSet(): Boolean = store.data.first()[key] != null

    suspend fun update(transform: (T) -> T) {
        store.edit { prefs ->
            val current = prefs[key]?.let { runCatching { AppJson.decodeFromString(serializer, it) }.getOrNull() } ?: default()
            prefs[key] = AppJson.encodeToString(serializer, transform(current))
        }
    }
}

suspend fun OkHttpClient.getText(url: String): String = withContext(Dispatchers.IO) {
    newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { resp ->
        if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} for $url")
        resp.body?.string() ?: throw IOException("Empty response from $url")
    }
}

/** Same as JavaScript's encodeURIComponent, which is what Stremio addons expect in paths. */
fun encodeComponent(value: String): String =
    URLEncoder.encode(value, "UTF-8").replace("+", "%20")
