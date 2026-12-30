package com.localstream.app.ui.details

import com.localstream.app.data.db.dao.PlaybackStateDao
import com.localstream.app.data.db.dao.PlaylistDao
import com.localstream.app.data.db.dao.TmdbMetadataDao
import com.localstream.app.data.db.dao.WatchedItemDao
import com.localstream.app.data.db.entity.PlaybackStateEntity
import com.localstream.app.data.db.entity.PlaylistEntity
import com.localstream.app.data.db.entity.PlaylistItemEntity
import com.localstream.app.data.db.entity.TmdbMetadataEntity
import com.localstream.app.data.db.entity.WatchedItemEntity
import com.localstream.app.data.local.SubtitleCache
import com.localstream.app.data.remote.opensubtitles.OpenSubtitlesApi
import com.localstream.app.data.remote.opensubtitles.dto.OsDownloadRequest
import com.localstream.app.data.remote.opensubtitles.dto.OsDownloadResponse
import com.localstream.app.data.remote.opensubtitles.dto.OsLoginRequest
import com.localstream.app.data.remote.opensubtitles.dto.OsLoginResponse
import com.localstream.app.data.remote.opensubtitles.dto.OsSearchResponse
import com.localstream.app.data.remote.tmdb.TmdbApi
import com.localstream.app.data.remote.tmdb.dto.TmdbCollectionDetailsDto
import com.localstream.app.data.remote.tmdb.dto.TmdbMovieDetailsDto
import com.localstream.app.data.remote.tmdb.dto.TmdbSearchResponse
import com.localstream.app.data.remote.tmdb.dto.TmdbSeasonDetailsDto
import com.localstream.app.data.remote.tmdb.dto.TmdbTvDetailsDto
import com.localstream.app.data.repository.OpenSubtitlesRepository
import com.localstream.app.data.repository.PlaylistRepository
import kotlinx.coroutines.flow.map
import com.localstream.app.data.repository.SettingsRepository
import com.localstream.app.data.repository.TmdbRepository
import com.localstream.app.data.repository.VideoRepository
import com.localstream.app.data.repository.WatchStateRepository
import com.localstream.app.data.scanner.MediaScanner
import com.localstream.app.di.AppContainer
import com.localstream.app.domain.model.MovieCollection
import com.localstream.app.domain.model.VideoItem
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.ResponseBody
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class DetailsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private val ep1 = VideoItem(name = "Breaking.Bad.S01E01.mkv", path = "/p1", size = 500L, duration = 2400L, season = 1, episode = 1)
    private val ep2 = VideoItem(name = "Breaking.Bad.S01E02.mkv", path = "/p2", size = 500L, duration = 2400L, season = 1, episode = 2)
    private val seriesGroup = VideoItem(
        name = "Breaking Bad",
        path = "",
        size = 1000L,
        duration = 4800L,
        isSeriesGroup = true,
        seriesName = "Breaking Bad",
        episodes = listOf(ep1, ep2),
    )

    private lateinit var watchedDao: FakeWatchedItemDao
    private lateinit var playbackDao: FakePlaybackStateDao
    private lateinit var playlistDao: FakePlaylistDao

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        watchedDao = FakeWatchedItemDao()
        playbackDao = FakePlaybackStateDao()
        playlistDao = FakePlaylistDao()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `toggleGroupWatched coche et decoche la serie et ses episodes`() = runTest(testDispatcher) {
        val videoRepo = VideoRepository(FakeScanner(listOf(seriesGroup), listOf(seriesGroup)))
        val watchRepo = WatchStateRepository(watchedDao, playbackDao)
        val playlistRepo = PlaylistRepository(playlistDao)
        val settingsRepo = SettingsRepository(dataStore = null)
        val tmdbRepo = TmdbRepository(UnusedTmdbApi(), FakeTmdbMetadataDao(), settingsRepo)
        val osRepo = OpenSubtitlesRepository(UnusedOsApi(), settingsRepo, SubtitleCache(File("/tmp")))

        videoRepo.scanAndLoad()

        val dummyContainer = DummyContainer(videoRepo, watchRepo, playlistRepo, tmdbRepo, settingsRepo, osRepo)
        val viewModel = DetailsViewModel("Breaking Bad", dummyContainer)

        backgroundScope.launch { viewModel.uiState.collect() }
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isWatched)

        viewModel.toggleGroupWatched()
        advanceUntilIdle()

        assertTrue(watchedDao.items.value.any { it.name == "Breaking Bad" })
        assertTrue(watchedDao.items.value.any { it.name == "Breaking.Bad.S01E01.mkv" })
    }

    @Test
    fun `episodes ont les metadonnees tmdb lorsqu'elles sont en cache`() = runTest(testDispatcher) {
        val tmdbEpisode = com.localstream.app.domain.model.TmdbEpisode(
            epKey = "Breaking Bad_s1_e1",
            name = "Pilot",
            overview = "Un professeur de chimie...",
            stillPath = "/still1.jpg",
            seasonNumber = 1,
            episodeNumber = 1,
        )
        val metaDao = FakeTmdbMetadataDao()
        metaDao.insertMetadata(
            TmdbMetadataEntity(
                queryKey = "Breaking Bad_s1_e1",
                json = kotlinx.serialization.json.Json.encodeToString(com.localstream.app.domain.model.TmdbEpisode.serializer(), tmdbEpisode),
                fetchedAt = System.currentTimeMillis(),
                isEpisode = true,
            )
        )

        val videoRepo = VideoRepository(FakeScanner(listOf(seriesGroup), listOf(seriesGroup)))
        val watchRepo = WatchStateRepository(watchedDao, playbackDao)
        val playlistRepo = PlaylistRepository(playlistDao)
        val settingsRepo = SettingsRepository(dataStore = null)
        val tmdbRepo = TmdbRepository(UnusedTmdbApi(), metaDao, settingsRepo)
        val osRepo = OpenSubtitlesRepository(UnusedOsApi(), settingsRepo, SubtitleCache(File("/tmp")))

        videoRepo.scanAndLoad()

        val dummyContainer = DummyContainer(videoRepo, watchRepo, playlistRepo, tmdbRepo, settingsRepo, osRepo)
        val viewModel = DetailsViewModel("Breaking Bad", dummyContainer)

        backgroundScope.launch { viewModel.uiState.collect() }
        advanceUntilIdle()

        val epState = viewModel.uiState.value.episodes.find { it.video.name == ep1.name }
        org.junit.Assert.assertNotNull(epState)
        org.junit.Assert.assertEquals("Pilot", epState?.tmdbEpisode?.name)
        org.junit.Assert.assertEquals("/still1.jpg", epState?.tmdbEpisode?.stillPath)
    }

    private class DummyContainer(
        videoRepo: VideoRepository,
        watchRepo: WatchStateRepository,
        playlistRepo: PlaylistRepository,
        tmdbRepo: TmdbRepository,
        settingsRepo: SettingsRepository,
        osRepo: OpenSubtitlesRepository,
    ) : AppContainer(
        context = null,
        overrideVideoRepository = videoRepo,
        overrideWatchStateRepository = watchRepo,
        overridePlaylistRepository = playlistRepo,
        overrideTmdbRepository = tmdbRepo,
        overrideSettingsRepository = settingsRepo,
        overrideOpenSubtitlesRepository = osRepo,
    )

    private class FakeScanner(
        private val rawVideos: List<VideoItem>,
        private val groupedVideos: List<VideoItem>,
    ) : MediaScanner {
        override fun scanVideoFiles(): List<VideoItem> = rawVideos
        override fun scanAndGroup(
            whitelistedVideos: Set<String>,
            movieCollections: Map<String, MovieCollection>,
            releaseDates: Map<String, String>,
            rawVideos: List<VideoItem>?,
        ): List<VideoItem> = groupedVideos
    }

    private class FakeWatchedItemDao : WatchedItemDao {
        val items = MutableStateFlow<List<WatchedItemEntity>>(emptyList())
        override fun observeWatchedItems(): Flow<List<WatchedItemEntity>> = items
        override suspend fun getAllWatchedItems(): List<WatchedItemEntity> = items.value
        override suspend fun upsert(item: WatchedItemEntity) {
            items.value = items.value.filterNot { it.name == item.name } + item
        }
        override suspend fun upsertAll(items: List<WatchedItemEntity>) = items.forEach { upsert(it) }
        override suspend fun deleteByName(name: String) {
            items.value = items.value.filterNot { it.name == name }
        }
        override suspend fun deleteByNames(names: List<String>) {
            items.value = items.value.filterNot { it.name in names }
        }
        override suspend fun deleteAll() { items.value = emptyList() }
        override suspend fun findByName(name: String): WatchedItemEntity? = items.value.find { it.name == name }
    }

    private class FakePlaybackStateDao : PlaybackStateDao {
        private val items = MutableStateFlow<List<PlaybackStateEntity>>(emptyList())
        override fun observeActivePlaybackStates(): Flow<List<PlaybackStateEntity>> = items
        override suspend fun deleteByNames(names: List<String>) = names.forEach { deleteByName(it) }
        override suspend fun getRecentlyPlayed(limit: Int): List<PlaybackStateEntity> = items.value.take(limit)
        override suspend fun getAll(): List<PlaybackStateEntity> = items.value
        override suspend fun upsert(state: PlaybackStateEntity) {
            items.value = items.value.filterNot { it.name == state.name } + state
        }
        override suspend fun upsertAll(states: List<PlaybackStateEntity>) = states.forEach { upsert(it) }
        override suspend fun deleteByName(name: String) {
            items.value = items.value.filterNot { it.name == name }
        }
        override suspend fun deleteAll() { items.value = emptyList() }
        override suspend fun findByName(name: String): PlaybackStateEntity? = items.value.find { it.name == name }
    }

    private class FakePlaylistDao : PlaylistDao {
        private val playlists = MutableStateFlow<List<PlaylistEntity>>(emptyList())
        private val items = mutableListOf<PlaylistItemEntity>()

        override fun observePlaylists(): Flow<List<PlaylistEntity>> = playlists
        override fun observePlaylistsWithItems(): Flow<List<com.localstream.app.data.db.entity.PlaylistWithItems>> =
            playlists.map { list ->
                list.map { p -> com.localstream.app.data.db.entity.PlaylistWithItems(p, items.filter { it.playlistId == p.id }) }
            }
        override suspend fun getAllPlaylists(): List<PlaylistEntity> = playlists.value
        override suspend fun getPlaylistsWithItems(): List<com.localstream.app.data.db.entity.PlaylistWithItems> =
            playlists.value.map { p -> com.localstream.app.data.db.entity.PlaylistWithItems(p, items.filter { it.playlistId == p.id }) }
        override suspend fun upsertPlaylist(playlist: PlaylistEntity) {
            playlists.value = playlists.value.filterNot { it.id == playlist.id } + playlist
        }
        override suspend fun upsertPlaylists(playlists: List<PlaylistEntity>) {
            playlists.forEach { upsertPlaylist(it) }
        }
        override suspend fun deletePlaylist(id: String) {
            playlists.value = playlists.value.filterNot { it.id == id }
            items.removeAll { it.playlistId == id }
        }
        override suspend fun deleteAllPlaylists() {
            playlists.value = emptyList()
            items.clear()
        }

        override fun observeItems(playlistId: String): Flow<List<PlaylistItemEntity>> =
            MutableStateFlow(items.filter { it.playlistId == playlistId })
        override suspend fun getItems(playlistId: String): List<PlaylistItemEntity> =
            items.filter { it.playlistId == playlistId }
        override suspend fun upsertItem(item: PlaylistItemEntity) {
            items.removeAll { it.playlistId == item.playlistId && it.videoName == item.videoName }
            items.add(item)
        }
        override suspend fun upsertItems(items: List<PlaylistItemEntity>) {
            items.forEach { upsertItem(it) }
        }
        override suspend fun deleteItem(playlistId: String, videoName: String) {
            items.removeAll { it.playlistId == playlistId && it.videoName == videoName }
        }
        override suspend fun deleteAllItems(playlistId: String) {
            items.removeAll { it.playlistId == playlistId }
        }
        override suspend fun getAllItems(): List<PlaylistItemEntity> = items
    }

    @Test
    fun `DetailsViewModel avec identifiant d'un episode retrouve la serie parente et selectionne l'episode`() = runTest(testDispatcher) {
        val videoRepo = VideoRepository(FakeScanner(listOf(ep1, ep2), listOf(seriesGroup)))
        val watchRepo = WatchStateRepository(watchedDao, playbackDao)
        val playlistRepo = PlaylistRepository(playlistDao)
        val settingsRepo = SettingsRepository(dataStore = null)
        val tmdbRepo = TmdbRepository(UnusedTmdbApi(), FakeTmdbMetadataDao(), settingsRepo)
        val osRepo = OpenSubtitlesRepository(UnusedOsApi(), settingsRepo, SubtitleCache(File("/tmp")))

        videoRepo.scanAndLoad()

        val dummyContainer = DummyContainer(videoRepo, watchRepo, playlistRepo, tmdbRepo, settingsRepo, osRepo)
        val viewModel = DetailsViewModel("Breaking.Bad.S01E02.mkv", dummyContainer)

        backgroundScope.launch { viewModel.uiState.collect() }
        advanceUntilIdle()

        org.junit.Assert.assertEquals("Breaking Bad", viewModel.uiState.value.videoGroup?.name)
        org.junit.Assert.assertEquals(2, viewModel.uiState.value.episodes.size)
        org.junit.Assert.assertEquals("Breaking.Bad.S01E02.mkv", viewModel.uiState.value.activeEpisodeName)
    }

    private class FakeTmdbMetadataDao : TmdbMetadataDao {
        private val items = mutableMapOf<String, TmdbMetadataEntity>()
        override suspend fun getMetadata(queryKey: String): TmdbMetadataEntity? = items[queryKey]
        override suspend fun getMetadataList(keys: List<String>): List<TmdbMetadataEntity> = keys.mapNotNull { items[it] }
        override suspend fun insertMetadata(entity: TmdbMetadataEntity) { items[entity.queryKey] = entity }
        override suspend fun insertMetadataList(entities: List<TmdbMetadataEntity>) { entities.forEach { items[it.queryKey] = it } }
        override suspend fun deleteMetadata(queryKey: String) { items.remove(queryKey) }
        override suspend fun clearAll() = items.clear()
        override suspend fun getAll(): List<TmdbMetadataEntity> = items.values.toList()
        override suspend fun getMainMetadata(): List<TmdbMetadataEntity> = items.values.filterNot { it.isEpisode }
        override fun observeAll(): Flow<List<TmdbMetadataEntity>> = MutableStateFlow(items.values.toList())
    }

    private class UnusedTmdbApi : TmdbApi {
        private fun unused(): Nothing = throw UnsupportedOperationException("appel inattendu")
        override suspend fun searchMulti(apiKey: String, query: String, language: String, overrideKey: String?): TmdbSearchResponse = unused()
        override suspend fun searchMovie(
            apiKey: String,
            query: String,
            language: String,
            primaryReleaseYear: Int?,
            year: Int?,
            overrideKey: String?,
        ): TmdbSearchResponse = unused()
        override suspend fun getMovieDetails(movieId: Long, apiKey: String, language: String, overrideKey: String?): TmdbMovieDetailsDto = unused()
        override suspend fun getTvDetails(tvId: Long, apiKey: String, language: String, overrideKey: String?): TmdbTvDetailsDto = unused()
        override suspend fun getCollection(collectionId: Long, apiKey: String, language: String, overrideKey: String?): TmdbCollectionDetailsDto = unused()
        override suspend fun getSeason(tvId: Long, seasonNumber: Int, apiKey: String, language: String, overrideKey: String?): TmdbSeasonDetailsDto = unused()
        override suspend fun validateApiKey(overrideKey: String?): Response<ResponseBody> = unused()
        override suspend fun getPopular(apiKey: String, language: String, overrideKey: String?): Response<TmdbSearchResponse> = unused()
    }

    private class UnusedOsApi : OpenSubtitlesApi {
        private fun unused(): Nothing = throw UnsupportedOperationException("appel inattendu")
        override suspend fun login(body: OsLoginRequest): OsLoginResponse = unused()
        override suspend fun search(query: String, languages: String): OsSearchResponse = unused()
        override suspend fun requestDownload(body: OsDownloadRequest, authorization: String): Response<OsDownloadResponse> = unused()
        override suspend fun downloadFile(url: String): Response<ResponseBody> = unused()
    }
}
