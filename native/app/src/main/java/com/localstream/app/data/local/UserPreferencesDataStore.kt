package com.localstream.app.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Extension property — cr\u00e9e un DataStore par [Context], singleton. */
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "user_preferences"
)

/**
 * DataStore pour les pr\u00e9f\u00e9rences l\u00e9g\u00e8res non-sensibles :
 *   - whitelist des vid\u00e9os personnelles incluses
 *   - forceAvailableVideos (historique dispo forc\u00e9e)
 *   - mode lecteur (internal / external)
 *   - package lecteur externe s\u00e9lectionn\u00e9
 *
 * Toutes les lectures exposent un [Flow] pour l'observation r\u00e9active en Compose.
 */
class UserPreferencesDataStore(private val context: Context) {

    private val ds: DataStore<Preferences> get() = context.dataStore

    // -------- Whitelist --------

    val whitelistedVideos: Flow<Set<String>> = ds.data.map { prefs ->
        prefs[Keys.WHITELISTED_VIDEOS] ?: emptySet()
    }

    suspend fun saveWhitelistedVideos(whitelist: Set<String>) {
        ds.edit { it[Keys.WHITELISTED_VIDEOS] = whitelist }
    }

    // -------- Vidéos masquées par l'utilisateur --------

    val hiddenVideos: Flow<Set<String>> = ds.data.map { prefs ->
        prefs[Keys.HIDDEN_VIDEOS] ?: emptySet()
    }

    /**
     * Affiche ou masque une vidéo. La whitelist ne retient que les vidéos écartées par le filtre
     * automatique ([isAutoHidden]), et la liste masquée que celles qu'il laisse passer.
     */
    suspend fun setVideoVisible(name: String, isVisible: Boolean, isAutoHidden: Boolean) {
        ds.edit { prefs ->
            val included = prefs[Keys.WHITELISTED_VIDEOS].orEmpty()
            val hidden = prefs[Keys.HIDDEN_VIDEOS].orEmpty()
            prefs[Keys.WHITELISTED_VIDEOS] = if (isVisible && isAutoHidden) included + name else included - name
            prefs[Keys.HIDDEN_VIDEOS] = if (!isVisible && !isAutoHidden) hidden + name else hidden - name
        }
    }

    // -------- Force-available --------

    /** Stock\u00e9 en JSON compl\u00e9mentaire; la map est petite donc un String suffit. */
    val forceAvailableJson: Flow<String> = ds.data.map { prefs ->
        prefs[Keys.FORCE_AVAILABLE_JSON] ?: ""
    }

    suspend fun saveForceAvailableJson(json: String) {
        ds.edit { it[Keys.FORCE_AVAILABLE_JSON] = json }
    }

    suspend fun updateForceAvailable(change: (Set<String>) -> Set<String>) {
        ds.edit { prefs ->
            val current = runCatching {
                Json.decodeFromString<List<String>>(prefs[Keys.FORCE_AVAILABLE_JSON].orEmpty()).toSet()
            }.getOrDefault(emptySet())
            prefs[Keys.FORCE_AVAILABLE_JSON] = Json.encodeToString(change(current).toList())
        }
    }

    // -------- Pr\u00e9f\u00e9rences lecteur --------

    val videoPlayerMode: Flow<String> = ds.data.map { prefs ->
        prefs[Keys.VIDEO_PLAYER_MODE] ?: "internal"
    }

    suspend fun saveVideoPlayerMode(mode: String) {
        ds.edit { it[Keys.VIDEO_PLAYER_MODE] = mode }
    }

    val externalPlayerPackage: Flow<String> = ds.data.map { prefs ->
        prefs[Keys.EXTERNAL_PLAYER_PACKAGE] ?: ""
    }

    suspend fun saveExternalPlayerPackage(pkg: String) {
        ds.edit { it[Keys.EXTERNAL_PLAYER_PACKAGE] = pkg }
    }

    /** true (défaut) : en fin de lecture, l'épisode suivant démarre après un compte à rebours. */
    val autoPlayNext: Flow<Boolean> = ds.data.map { prefs ->
        prefs[Keys.AUTO_PLAY_NEXT] ?: true
    }

    suspend fun saveAutoPlayNext(enabled: Boolean) {
        ds.edit { it[Keys.AUTO_PLAY_NEXT] = enabled }
    }

    // -------- Langue des contenus --------

    /** Langue des métadonnées TMDB, vide pour celle du téléphone. */
    val metadataLanguage: Flow<String> = ds.data.map { it[Keys.METADATA_LANGUAGE].orEmpty() }

    suspend fun saveMetadataLanguage(tag: String) {
        ds.edit { it[Keys.METADATA_LANGUAGE] = tag }
    }

    /** Langue des sous-titres cherchés en ligne, vide pour celle du téléphone. */
    val subtitleLanguage: Flow<String> = ds.data.map { it[Keys.SUBTITLE_LANGUAGE].orEmpty() }

    suspend fun saveSubtitleLanguage(tag: String) {
        ds.edit { it[Keys.SUBTITLE_LANGUAGE] = tag }
    }

    // -------- Choix faits dans le lecteur --------

    val playbackPreferencesJson: Flow<String?> = ds.data.map { it[Keys.PLAYBACK_PREFERENCES_JSON] }

    suspend fun updatePlaybackPreferencesJson(change: (String?) -> String) {
        ds.edit { it[Keys.PLAYBACK_PREFERENCES_JSON] = change(it[Keys.PLAYBACK_PREFERENCES_JSON]) }
    }

    // -------- Marqueur import legacy --------

    val legacyImportDone: Flow<Boolean> = ds.data.map { prefs ->
        prefs[Keys.LEGACY_IMPORT_DONE] ?: false
    }

    suspend fun markLegacyImportDone() {
        ds.edit { it[Keys.LEGACY_IMPORT_DONE] = true }
    }

    // -------- Bannière onboarding TMDB --------

    /** true si l'utilisateur a masqué la bannière "Configurer TMDB" de l'accueil. */
    val tmdbBannerDismissed: Flow<Boolean> = ds.data.map { prefs ->
        prefs[Keys.TMDB_BANNER_DISMISSED] ?: false
    }

    suspend fun dismissTmdbBanner() {
        ds.edit { it[Keys.TMDB_BANNER_DISMISSED] = true }
    }

    private object Keys {
        val WHITELISTED_VIDEOS = stringSetPreferencesKey("whitelisted_videos")
        val HIDDEN_VIDEOS = stringSetPreferencesKey("hidden_videos")
        val FORCE_AVAILABLE_JSON = stringPreferencesKey("force_available_json")
        val VIDEO_PLAYER_MODE = stringPreferencesKey("video_player_mode")
        val EXTERNAL_PLAYER_PACKAGE = stringPreferencesKey("external_player_package")
        val AUTO_PLAY_NEXT = booleanPreferencesKey("auto_play_next")
        val PLAYBACK_PREFERENCES_JSON = stringPreferencesKey("playback_preferences_json")
        val METADATA_LANGUAGE = stringPreferencesKey("metadata_language")
        val SUBTITLE_LANGUAGE = stringPreferencesKey("subtitle_language")
        val LEGACY_IMPORT_DONE = booleanPreferencesKey("legacy_import_done")
        val TMDB_BANNER_DISMISSED = booleanPreferencesKey("tmdb_banner_dismissed")
    }
}
