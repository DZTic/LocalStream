package com.localstream.app.data.repository

import com.localstream.app.data.local.UserPreferencesDataStore
import com.localstream.app.domain.model.AttachedSubtitle
import com.localstream.app.domain.model.PlaybackPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Préférences du lecteur, enregistrées en JSON. Sans [dataStore] (tests), elles restent en mémoire. */
class PlaybackPreferencesRepository(private val dataStore: UserPreferencesDataStore? = null) {

    private val json = Json { ignoreUnknownKeys = true }
    private val inMemory = MutableStateFlow(PlaybackPreferences())

    val preferences: Flow<PlaybackPreferences> =
        dataStore?.playbackPreferencesJson?.map(::decode) ?: inMemory

    suspend fun current(): PlaybackPreferences = preferences.first()

    suspend fun update(change: (PlaybackPreferences) -> PlaybackPreferences) {
        if (dataStore == null) {
            inMemory.update(change)
        } else {
            dataStore.updatePlaybackPreferencesJson { json.encodeToString(change(decode(it))) }
        }
    }

    /** [subtitle] sera affiché à chaque lecture de la vidéo, jusqu'à ce que l'utilisateur en choisisse un autre. */
    suspend fun attachSubtitle(videoName: String, subtitle: AttachedSubtitle) =
        update { it.copy(attachedSubtitles = it.attachedSubtitles + (videoName to subtitle)) }

    private fun decode(value: String?): PlaybackPreferences =
        value?.let { runCatching { json.decodeFromString<PlaybackPreferences>(it) }.getOrNull() } ?: PlaybackPreferences()
}
