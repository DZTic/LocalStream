package com.localstream.app.di

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.withTransaction
import com.localstream.app.data.db.AppDatabase
import com.localstream.app.data.local.EncryptedPreferencesManager
import com.localstream.app.data.local.SubtitleCache
import com.localstream.app.data.local.SubtitleImporter
import com.localstream.app.data.local.UserPreferencesDataStore
import com.localstream.app.data.remote.opensubtitles.OpenSubtitlesApi
import com.localstream.app.data.remote.opensubtitles.OpenSubtitlesInterceptor
import com.localstream.app.data.remote.tmdb.TmdbApi
import com.localstream.app.data.remote.tmdb.TmdbAuthInterceptor
import com.localstream.app.data.repository.OpenSubtitlesRepository
import com.localstream.app.data.repository.PlaybackPreferencesRepository
import com.localstream.app.data.repository.PlaylistRepository
import com.localstream.app.data.repository.SettingsRepository
import com.localstream.app.data.repository.TmdbRepository
import com.localstream.app.data.repository.VideoRepository
import com.localstream.app.data.repository.WatchStateRepository
import com.localstream.app.data.scanner.MediaStoreScanner
import com.localstream.app.domain.ContentLanguage
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/** Durée maximale d'une requête TMDB, réponse comprise. */
private const val TMDB_TIMEOUT_SECONDS = 15L

/**
 * Conteneur d'injection manuelle (pas de Hilt, cf. README du module).
 * Construit le graphe de dépendances une fois au démarrage de l'application :
 * Room, DataStore, Retrofit/TMDB/OpenSubtitles, repositories partagés par les ViewModels.
 */
@Suppress("LongParameterList")
open class AppContainer(
    context: Context? = null,
    overrideSettingsRepository: SettingsRepository? = null,
    overrideVideoRepository: VideoRepository? = null,
    overrideWatchStateRepository: WatchStateRepository? = null,
    overrideTmdbRepository: TmdbRepository? = null,
    overridePlaylistRepository: PlaylistRepository? = null,
    overrideOpenSubtitlesRepository: OpenSubtitlesRepository? = null,
    overrideApplicationScope: CoroutineScope? = null,
    overrideSubtitleImporter: SubtitleImporter? = null,
) {

    private val appContext: Context? = context?.applicationContext

    /**
     * Portée liée au processus pour les écritures qui doivent survivre à un écran
     * (ex. dernière position de lecture quand le ViewModel du lecteur est détruit).
     */
    val applicationScope: CoroutineScope =
        overrideApplicationScope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val database: AppDatabase? by lazy {
        appContext?.let { AppDatabase.getInstance(it) }
    }

    val okHttpClient: OkHttpClient by lazy {
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)

        appContext?.cacheDir?.let { cacheDir ->
            builder.cache(Cache(File(cacheDir, "http_cache"), 50L * 1024 * 1024))
        }
        builder.build()
    }

    /**
     * Client de Coil : même pool de connexions et dispatcher que [okHttpClient], mais sans
     * le cache HTTP (Coil a son propre cache disque ; sinon chaque image est écrite deux fois).
     */
    val imageOkHttpClient: OkHttpClient by lazy { okHttpClient.newBuilder().cache(null).build() }

    private val tmdbApi: TmdbApi by lazy {
        if (appContext == null) NoOpTmdbApi() else {
            val client = okHttpClient.newBuilder()
                // Une requête lente libère vite sa place pour les autres titres.
                .callTimeout(TMDB_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                // OkHttp invokes interceptors on its worker threads.
                .addInterceptor(TmdbAuthInterceptor { runBlocking { settingsRepository.getTmdbApiKey() } })
                .build()
            Retrofit.Builder()
                .baseUrl(TmdbApi.BASE_URL)
                .client(client)
                .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                .build()
                .create(TmdbApi::class.java)
        }
    }

    private val openSubtitlesApi: OpenSubtitlesApi by lazy {
        if (appContext == null) NoOpOpenSubtitlesApi() else {
            val client = okHttpClient.newBuilder()
                .addInterceptor(OpenSubtitlesInterceptor { runBlocking { settingsRepository.getOpenSubtitlesApiKey() } })
                .build()
            Retrofit.Builder()
                .baseUrl(OpenSubtitlesApi.BASE_URL)
                .client(client)
                .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                .build()
                .create(OpenSubtitlesApi::class.java)
        }
    }

    open val settingsRepository: SettingsRepository by lazy {
        overrideSettingsRepository ?: SettingsRepository(
            encryptedPrefsFactory = appContext?.let { ctx ->
                { runCatching { EncryptedPreferencesManager(ctx) }.getOrNull() }
            },
            dataStore = appContext?.let { UserPreferencesDataStore(it) },
        )
    }

    private suspend fun contentLanguage(choice: Flow<String>): String =
        ContentLanguage.resolve(choice.first(), Locale.getDefault())

    open val videoRepository: VideoRepository by lazy {
        overrideVideoRepository ?: VideoRepository(
            mediaScanner = appContext?.let { MediaStoreScanner(it) } ?: NoOpScanner()
        )
    }

    open val watchStateRepository: WatchStateRepository by lazy {
        overrideWatchStateRepository ?: WatchStateRepository(
            watchedItemDao = database?.watchedItemDao() ?: NoOpWatchedItemDao(),
            playbackStateDao = database?.playbackStateDao() ?: NoOpPlaybackStateDao(),
            transaction = { block -> database?.withTransaction { block() } ?: block() },
        )
    }

    open val tmdbRepository: TmdbRepository by lazy {
        overrideTmdbRepository ?: TmdbRepository(
            tmdbApi = tmdbApi,
            tmdbMetadataDao = database?.tmdbMetadataDao() ?: NoOpTmdbMetadataDao(),
            settingsRepository = settingsRepository,
            json = json,
            languageProvider = { contentLanguage(settingsRepository.metadataLanguage) },
        )
    }

    open val playlistRepository: PlaylistRepository by lazy {
        overridePlaylistRepository ?: PlaylistRepository(database?.playlistDao() ?: NoOpPlaylistDao())
    }

    val playbackPreferences: PlaybackPreferencesRepository by lazy {
        PlaybackPreferencesRepository(appContext?.let { UserPreferencesDataStore(it) })
    }

    /** Hors de `cacheDir`, que le système peut vider : ces fichiers restent liés à leur vidéo. */
    private val subtitleCache by lazy { SubtitleCache(appContext?.noBackupFilesDir ?: File("/tmp")) }

    val subtitleImporter: SubtitleImporter by lazy {
        overrideSubtitleImporter ?: SubtitleImporter(subtitleCache, ::queryDisplayName) { uri ->
            appContext?.contentResolver?.openInputStream(Uri.parse(uri))
        }
    }

    private fun queryDisplayName(uri: String): String? = runCatching {
        val columns = arrayOf(OpenableColumns.DISPLAY_NAME)
        appContext?.contentResolver?.query(Uri.parse(uri), columns, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    /** Lectures bloquantes des ViewModels ; immédiates dans les tests, sans contexte Android. */
    val ioDispatcher: CoroutineDispatcher = if (context == null) Dispatchers.Unconfined else Dispatchers.IO

    /** Calculs des ViewModels, hors du thread d'affichage ; immédiats dans les tests. */
    val computationDispatcher: CoroutineDispatcher = if (context == null) Dispatchers.Unconfined else Dispatchers.Default

    open val openSubtitlesRepository: OpenSubtitlesRepository by lazy {
        overrideOpenSubtitlesRepository ?: OpenSubtitlesRepository(
            api = openSubtitlesApi,
            settingsRepository = settingsRepository,
            subtitleCache = subtitleCache,
            languagesProvider = { ContentLanguage.subtitleCodes(contentLanguage(settingsRepository.subtitleLanguage)) },
        )
    }
}
