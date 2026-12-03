package com.forbiddenvideo.tv.data

import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import java.util.UUID

class ProfileRepository(private val context: Context) {

    private val pref = JsonPref(context.dataStore, "profiles", ListSerializer(Profile.serializer())) {
        listOf(Profile(id = "main", name = "Me"))
    }
    val profiles: Flow<List<Profile>> = pref.flow

    private val _current = MutableStateFlow<Profile?>(null)
    /** The profile chosen on the "Who's watching?" screen for this session. */
    val current: StateFlow<Profile?> = _current.asStateFlow()

    fun select(profile: Profile) { _current.value = profile }

    suspend fun get(id: String): Profile? = pref.get().firstOrNull { it.id == id }

    suspend fun save(profile: Profile): Profile {
        val p = if (profile.id.isBlank()) profile.copy(id = UUID.randomUUID().toString()) else profile
        pref.update { list -> if (list.any { it.id == p.id }) list.map { if (it.id == p.id) p else it } else list + p }
        if (_current.value?.id == p.id) _current.value = p
        return p
    }

    suspend fun delete(id: String) {
        pref.update { list -> list.filterNot { it.id == id }.ifEmpty { listOf(Profile(id = "main", name = "Me")) } }
        history(id).update { emptyList() }
    }

    /** Each profile has its own Continue Watching list. */
    fun history(profileId: String) =
        JsonPref(context.dataStore, "history_$profileId", ListSerializer(HistoryItem.serializer())) { emptyList() }

    suspend fun saveProgress(profileId: String, item: HistoryItem) {
        history(profileId).update { list ->
            val finished = item.durationMs > 0 && item.positionMs > item.durationMs * 0.92
            val rest = list.filterNot { it.metaId == item.metaId }
            if (finished) rest else (listOf(item) + rest).take(40)
        }
    }

    /** Each profile has its own My List. */
    fun myList(profileId: String) =
        JsonPref(context.dataStore, "mylist_$profileId", ListSerializer(MyListItem.serializer())) { emptyList() }

    suspend fun addToMyList(profileId: String, item: MyListItem) =
        myList(profileId).update { list -> listOf(item) + list.filterNot { it.id == item.id } }

    suspend fun removeFromMyList(profileId: String, id: String) =
        myList(profileId).update { list -> list.filterNot { it.id == id } }

    suspend fun resumePosition(profileId: String, videoId: String): Long =
        history(profileId).get().firstOrNull { it.videoId == videoId }?.positionMs ?: 0L
}

class SettingsRepository(context: Context) {
    private val pref = JsonPref(context.dataStore, "settings", AppSettings.serializer()) { AppSettings() }
    val settings: Flow<AppSettings> = pref.flow
    suspend fun get(): AppSettings = pref.get()
    suspend fun update(transform: (AppSettings) -> AppSettings) = pref.update(transform)
}
