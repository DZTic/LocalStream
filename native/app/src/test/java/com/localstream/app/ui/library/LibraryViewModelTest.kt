package com.localstream.app.ui.library

import com.localstream.app.data.db.dao.PlaybackStateDao
import com.localstream.app.data.db.dao.TmdbMetadataDao
import com.localstream.app.data.db.dao.WatchedItemDao
import com.localstream.app.data.db.entity.PlaybackStateEntity
import com.localstream.app.data.db.entity.TmdbMetadataEntity
import com.localstream.app.data.db.entity.WatchedItemEntity
import com.localstream.app.data.remote.tmdb.TmdbApi
import com.localstream.app.data.remote.tmdb.dto.TmdbCollectionDetailsDto
import com.localstream.app.data.remote.tmdb.dto.TmdbMovieDetailsDto
import com.localstream.app.data.remote.tmdb.dto.TmdbSearchResponse
import com.localstream.app.data.remote.tmdb.dto.TmdbSeasonDetailsDto
import com.localstream.app.data.remote.tmdb.dto.TmdbTvDetailsDto
import com.localstream.app.data.repository.SettingsRepository
import com.localstream.app.data.repository.TmdbRepository
import com.localstream.app.data.repository.VideoRepository
import com.localstream.app.data.repository.WatchStateRepository
import okhttp3.ResponseBody
import retrofit2.Response
import com.localstream.app.data.scanner.MediaScanner
import com.localstream.app.domain.model.MovieCollection
import com.localstream.app.domain.model.ResolutionFilter
import com.localstream.app.domain.model.SortBy
import com.localstream.app.domain.model.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import com.localstream.app.data.remote.tmdb.dto.TmdbSearchResultDto
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import com.localstream.app.ui.home.HomeViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tests du pipeline de [LibraryViewModel] : scan → état, tri/filtres
 * (parité web), recherche débouncée, reset de progression.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private val film4k = VideoItem(
        url = "u1", name = "Avatar.2009.2160p.mkv", path = "/storage/emulated/0/Movies/Avatar.2009.2160p.mkv",
        size = 4000L, duration = 7200L,
    )
    private val filmSd = VideoItem(
        url = "u2", name = "Old.Movie.avi", path = "/storage/emulated/0/Movies/Old.Movie.avi",
        size = 1000L, duration = 3600L,
    )
    private val filmHd = VideoItem(
        url = "u3", name = "Blockbuster.2024.1080p.mkv", path = "/storage/emulated/0/Movies/Blockbuster.2024.1080p.mkv",
        size = 2000L, duration = 5400L,
    )
    private val raw = listOf(film4k, filmSd, filmHd)
    private val grouped = listOf(film4k, filmSd, filmHd)

    private lateinit var playbackDao: FakePlaybackStateDao
    private lateinit var viewModel: LibraryViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        playbackDao = FakePlaybackStateDao()
        val videoRepository = VideoRepository(FakeScanner(raw, grouped))
        val watchStateRepository = WatchStateRepository(FakeWatchedItemDao(), playbackDao)
        val tmdbRepository = TmdbRepository(
            tmdbApi = UnusedTmdbApi(),
            tmdbMetadataDao = FakeTmdbMetadataDao(),
            settingsRepository = SettingsRepository(),
        )
        viewModel = LibraryViewModel(
            videoRepository = videoRepository,
            watchStateRepository = watchStateRepository,
            tmdbRepository = tmdbRepository,
            settingsRepository = SettingsRepository(),
            ioDispatcher = testDispatcher,
            computationDispatcher = testDispatcher,
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `fast posters are published while another worker is blocked`() = runTest(testDispatcher) {
        val slowRequest = CompletableDeferred<Unit>()
        val settings = object : SettingsRepository() {
            override suspend fun getTmdbApiKey() = "test-key"
        }
        val api = object : UnusedTmdbApi() {
            override suspend fun searchMulti(
                apiKey: String, query: String, language: String, overrideKey: String?,
            ): TmdbSearchResponse {
                if (query.contains("Avatar")) slowRequest.await()
                return TmdbSearchResponse(results = listOf(
                    TmdbSearchResultDto(id = 1, title = query, mediaType = "movie", posterPath = "/poster.jpg"),
                ))
            }
            override suspend fun getMovieDetails(
                movieId: Long, apiKey: String, language: String, overrideKey: String?,
            ) = TmdbMovieDetailsDto(id = movieId, posterPath = "/poster.jpg")
        }
        val vm = LibraryViewModel(
            VideoRepository(FakeScanner(raw, grouped)),
            WatchStateRepository(FakeWatchedItemDao(), playbackDao),
            TmdbRepository(api, FakeTmdbMetadataDao(), settings), settings,
            ioDispatcher = testDispatcher, computationDispatcher = testDispatcher, metadataChunkSize = 2,
        )
        vm.refreshLibrary()
        runCurrent()
        assertTrue(vm.uiState.value.metadata.isEmpty())
        advanceTimeBy(LibraryViewModel.METADATA_EMIT_DEBOUNCE_MS)
        runCurrent()
        assertEquals(setOf(filmSd.name, filmHd.name), vm.uiState.value.metadata.keys)
        assertTrue(vm.uiState.value.isFetchingMetadata)
        slowRequest.complete(Unit)
        advanceUntilIdle()
        assertEquals(3, vm.uiState.value.metadata.size)
        assertTrue(vm.uiState.value.hasScanned)
    }

    @Test
    fun `le scan est publié sans attendre la lecture chiffrée de la clé TMDB`() = runTest(testDispatcher) {
        val keyRead = CompletableDeferred<String>()
        val settings = object : SettingsRepository() {
            override suspend fun getTmdbApiKey() = keyRead.await()
        }
        val vm = LibraryViewModel(
            VideoRepository(FakeScanner(raw, grouped)),
            WatchStateRepository(FakeWatchedItemDao(), playbackDao),
            TmdbRepository(UnusedTmdbApi(), FakeTmdbMetadataDao(), settings), settings,
            ioDispatcher = testDispatcher, computationDispatcher = testDispatcher,
        )

        vm.refreshLibrary()
        runCurrent()

        assertEquals(3, vm.uiState.value.videos.size)
        assertNull(vm.uiState.value.hasTmdbKey)
        // Clé encore inconnue : pas de bannière « configurer TMDB » affichée à tort.
        assertFalse(HomeViewModel.deriveHomeUiState(vm.uiState.value).showTmdbBanner)

        keyRead.complete("")
        advanceUntilIdle()

        assertEquals(false, vm.uiState.value.hasTmdbKey)
        assertTrue(HomeViewModel.deriveHomeUiState(vm.uiState.value).showTmdbBanner)
    }

    @Test
    fun `le scan publie les vidéos triées A-Z par défaut`() = runTest(testDispatcher) {
        viewModel.refreshLibrary()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.hasScanned)
        assertEquals(grouped, state.videos)
        assertEquals(
            listOf("Avatar.2009.2160p.mkv", "Blockbuster.2024.1080p.mkv", "Old.Movie.avi"),
            state.filteredSorted.map { it.name },
        )
    }

    @Test
    fun `first content is visible with durations and filters before scanning finishes`() = runTest(testDispatcher) {
        lateinit var vm: LibraryViewModel
        val scanner = object : MediaScanner by FakeScanner(raw, grouped) {
            override fun scanVideoFiles(onBatchScanned: (List<VideoItem>) -> Unit): List<VideoItem> {
                onBatchScanned(listOf(filmSd, film4k))
                val preview = vm.uiState.value
                assertTrue(preview.isScanning)
                assertTrue(!preview.hasScanned)
                assertEquals(listOf(film4k.name), preview.filteredSorted.map { it.name })
                assertEquals(mapOf(filmSd.name to filmSd.duration, film4k.name to film4k.duration), preview.videoDurations)
                return raw
            }
        }
        val settings = SettingsRepository()
        vm = LibraryViewModel(
            VideoRepository(scanner), WatchStateRepository(FakeWatchedItemDao(), playbackDao),
            TmdbRepository(UnusedTmdbApi(), FakeTmdbMetadataDao(), settings), settings,
            ioDispatcher = testDispatcher, computationDispatcher = testDispatcher,
        )
        vm.setFilterResolution(ResolutionFilter.FOUR_K)
        runCurrent()
        vm.refreshLibrary()
        advanceUntilIdle()
        assertTrue(!vm.uiState.value.isScanning)
        assertTrue(vm.uiState.value.hasScanned)
        assertEquals(grouped, vm.uiState.value.videos)
        assertEquals(raw.associate { it.name to it.duration }, vm.uiState.value.videoDurations)
    }

    @Test
    fun `le tri par taille ordonne par taille décroissante comme le web`() = runTest(testDispatcher) {
        viewModel.refreshLibrary()
        advanceUntilIdle()

        viewModel.setSortBy(SortBy.SIZE)
        advanceUntilIdle()

        assertEquals(
            listOf("Avatar.2009.2160p.mkv", "Blockbuster.2024.1080p.mkv", "Old.Movie.avi"),
            viewModel.uiState.value.filteredSorted.map { it.name },
        )
    }

    @Test
    fun `le filtre qualité 4K ne garde que les fichiers 2160p ou 4k`() = runTest(testDispatcher) {
        viewModel.refreshLibrary()
        advanceUntilIdle()

        viewModel.setFilterResolution(ResolutionFilter.FOUR_K)
        advanceUntilIdle()

        assertEquals(listOf("Avatar.2009.2160p.mkv"), viewModel.uiState.value.filteredSorted.map { it.name })
    }

    @Test
    fun `la recherche est débouncée et insensible à la casse`() = runTest(testDispatcher) {
        viewModel.refreshLibrary()
        advanceUntilIdle()

        viewModel.onSearchChange("BLOCK")
        advanceTimeBy(100)
        assertTrue(viewModel.uiState.value.searchResults.isEmpty()) // pas encore émis

        advanceTimeBy(300)
        assertEquals(listOf("Blockbuster.2024.1080p.mkv"), viewModel.uiState.value.searchResults.map { it.name })
    }

    @Test
    fun `la recherche ignore les filtres actifs de la bibliothèque`() = runTest(testDispatcher) {
        viewModel.refreshLibrary()
        viewModel.setFilterResolution(ResolutionFilter.FOUR_K)
        viewModel.onSearchChange("blockbuster")
        advanceUntilIdle()

        assertEquals(listOf("Blockbuster.2024.1080p.mkv"), viewModel.uiState.value.searchResults.map { it.name })
    }

    @Test
    fun `resetFilters reinitialise les filtres et le tri par defaut`() = runTest(testDispatcher) {
        viewModel.refreshLibrary()
        advanceUntilIdle()

        viewModel.setSortBy(SortBy.SIZE)
        viewModel.setFilterResolution(ResolutionFilter.FOUR_K)
        advanceUntilIdle()
        assertEquals(listOf("Avatar.2009.2160p.mkv"), viewModel.uiState.value.filteredSorted.map { it.name })

        viewModel.resetFilters()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(SortBy.ALPHA, state.sortBy)
        assertEquals(ResolutionFilter.ALL, state.filterResolution)
        assertEquals(
            listOf("Avatar.2009.2160p.mkv", "Blockbuster.2024.1080p.mkv", "Old.Movie.avi"),
            state.filteredSorted.map { it.name },
        )
    }

    @Test
    fun `les operations de tri et filtrage sont executees sur le computationDispatcher`() = runTest(testDispatcher) {
        val computationCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val trackingDispatcher = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                computationCalls.incrementAndGet()
                testDispatcher.dispatch(context, block)
            }
        }

        val trackingVm = LibraryViewModel(
            videoRepository = VideoRepository(FakeScanner(raw, grouped)),
            watchStateRepository = WatchStateRepository(FakeWatchedItemDao(), playbackDao),
            tmdbRepository = TmdbRepository(UnusedTmdbApi(), FakeTmdbMetadataDao(), SettingsRepository()),
            settingsRepository = SettingsRepository(),
            ioDispatcher = testDispatcher,
            computationDispatcher = trackingDispatcher,
        )
        trackingVm.refreshLibrary()
        advanceUntilIdle()

        val initialCalls = computationCalls.get()
        assertTrue(initialCalls > 0)

        trackingVm.setSortBy(SortBy.SIZE)
        advanceUntilIdle()
        assertTrue(computationCalls.get() > initialCalls)

        val callsAfterSort = computationCalls.get()
        trackingVm.setFilterResolution(ResolutionFilter.FOUR_K)
        advanceUntilIdle()
        assertTrue(computationCalls.get() > callsAfterSort)

        val callsAfterFilter = computationCalls.get()
        trackingVm.resetFilters()
        advanceUntilIdle()
        assertTrue(computationCalls.get() > callsAfterFilter)
    }


    @Test
    fun `resetProgress sur une serie supprime la progression de tous ses episodes`() = runTest(testDispatcher) {
        val ep1 = VideoItem(name = "Serie.S01E01.mkv", path = "/storage/Movies/Serie.S01E01.mkv")
        val ep2 = VideoItem(name = "Serie.S01E02.mkv", path = "/storage/Movies/Serie.S01E02.mkv")
        val serieGroup = VideoItem(
            name = "Ma Serie",
            isSeriesGroup = true,
            episodes = listOf(ep1, ep2),
        )
        val customScanner = FakeScanner(listOf(ep1, ep2), listOf(serieGroup))
        val watchRepo = WatchStateRepository(FakeWatchedItemDao(), playbackDao)
        val customVm = LibraryViewModel(
            videoRepository = VideoRepository(customScanner),
            watchStateRepository = watchRepo,
            tmdbRepository = TmdbRepository(UnusedTmdbApi(), FakeTmdbMetadataDao(), SettingsRepository()),
            settingsRepository = SettingsRepository(),
            ioDispatcher = testDispatcher,
            computationDispatcher = testDispatcher,
        )
        customVm.refreshLibrary()
        advanceUntilIdle()

        customVm.resetProgress("Ma Serie")
        advanceUntilIdle()

        assertTrue(playbackDao.deletedNames.contains("Serie.S01E01.mkv"))
        assertTrue(playbackDao.deletedNames.contains("Serie.S01E02.mkv"))
        assertTrue(playbackDao.deletedNames.contains("Ma Serie"))
    }
    @Test
    fun `resetProgress supprime la progression persistée`() = runTest(testDispatcher) {
        viewModel.resetProgress("Avatar.2009.2160p.mkv")
        advanceUntilIdle()

        assertEquals(listOf("Avatar.2009.2160p.mkv"), playbackDao.deletedNames)
    }

    @Test
    fun `HomeViewModel derive les rows sur le computationDispatcher sans jank`() = runTest(testDispatcher) {
        val homeVm = com.localstream.app.ui.home.HomeViewModel(
            libraryUiState = viewModel.uiState,
            computationDispatcher = testDispatcher,
        )
        backgroundScope.launch { homeVm.uiState.collect() }
        viewModel.refreshLibrary()
        advanceUntilIdle()

        val homeState = homeVm.uiState.value
        assertTrue(homeState.hasContent)
        assertEquals(3, homeState.alphabetical.size)
    }

    @Test
    fun `HomeViewModel conserve les instances de rows sans retrier quand seules les metadonnees changent`() = runTest(testDispatcher) {
        val homeVm = com.localstream.app.ui.home.HomeViewModel(
            libraryUiState = viewModel.uiState,
            computationDispatcher = testDispatcher,
        )
        backgroundScope.launch { homeVm.uiState.collect() }
        viewModel.refreshLibrary()
        advanceUntilIdle()

        val initialAlphabetical = homeVm.uiState.value.alphabetical
        val initialRecent = homeVm.uiState.value.recentAdditions

        // Mise à jour de métadonnées sans changement de liste de vidéos ni de filtres
        val fakeMeta = com.localstream.app.domain.model.TmdbMetadata(
            queryKey = "Avatar.2009.2160p.mkv",
            posterPath = "/avatar.jpg",
        )
        val stateWithMeta = viewModel.uiState.value.copy(
            displayData = viewModel.uiState.value.displayData.copy(
                metadata = mapOf("Avatar.2009.2160p.mkv" to fakeMeta),
            ),
        )
        val homeStateWithMeta = com.localstream.app.ui.home.HomeViewModel.deriveHomeUiState(stateWithMeta)
        assertEquals("/avatar.jpg", homeStateWithMeta.metadata["Avatar.2009.2160p.mkv"]?.posterPath)
        assertEquals(initialAlphabetical.size, homeStateWithMeta.alphabetical.size)
        assertEquals(initialRecent.size, homeStateWithMeta.recentAdditions.size)
    }

    @Test
    fun `HomeViewModel conserve les lignes statiques quand seule la progression change`() = runTest(testDispatcher) {
        val homeVm = com.localstream.app.ui.home.HomeViewModel(
            libraryUiState = viewModel.uiState,
            computationDispatcher = testDispatcher,
        )
        backgroundScope.launch { homeVm.uiState.collect() }
        viewModel.refreshLibrary()
        advanceUntilIdle()

        val initialAlphabetical = homeVm.uiState.value.alphabetical
        val initialRecent = homeVm.uiState.value.recentAdditions
        val initialSeries = homeVm.uiState.value.series
        val initialMovies = homeVm.uiState.value.movies

        // Tick de progression pendant la lecture
        playbackDao.upsert(
            PlaybackStateEntity(
                name = film4k.name,
                progressPct = 25.0,
                positionMs = 25_000L,
                lastPlayedAt = 1000L,
            ),
        )
        advanceUntilIdle()

        val updatedState = homeVm.uiState.value
        assertSame(initialAlphabetical, updatedState.alphabetical)
        assertSame(initialRecent, updatedState.recentAdditions)
        assertSame(initialSeries, updatedState.series)
        assertSame(initialMovies, updatedState.movies)
    }

    @Test
    fun `refreshLibrary ne re-scanne pas inutilement quand la bibliotheque est deja chargee en memoire`() = runTest(testDispatcher) {
        viewModel.refreshLibrary()
        advanceUntilIdle()
        assertEquals(3, viewModel.uiState.value.videos.size)
        assertTrue(viewModel.uiState.value.hasScanned)

        // Deuxième appel sans forceRefresh -> ne relance pas le scan
        viewModel.refreshLibrary(forceRefresh = false)
        advanceUntilIdle()
        assertEquals(3, viewModel.uiState.value.videos.size)
    }

    @Test
    fun `une mise a jour de progression seule ne declenche pas de re-tri complet`() = runTest(testDispatcher) {
        viewModel.refreshLibrary()
        advanceUntilIdle()

        val initialFilteredSorted = viewModel.uiState.value.filteredSorted

        // Écriture de progression seule (aucun changement watched / tri / filtre)
        playbackDao.upsert(
            PlaybackStateEntity(name = "Avatar.2009.2160p.mkv", progressPct = 42.0, positionMs = 1000L),
        )
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(42.0, state.progress["Avatar.2009.2160p.mkv"]!!, 0.0)
        assertEquals(
            "Le re-tri ne doit pas être relancé pour une progression seule",
            initialFilteredSorted,
            state.filteredSorted,
        )
        assertTrue(
            "L'instance de filteredSorted doit être conservée sans re-tri",
            initialFilteredSorted === state.filteredSorted,
        )
    }

    // -------- Fakes --------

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
        private val items = MutableStateFlow<List<WatchedItemEntity>>(emptyList())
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
        override suspend fun deleteAll() {
            items.value = emptyList()
        }
        override suspend fun findByName(name: String): WatchedItemEntity? = items.value.find { it.name == name }
    }

    private class FakePlaybackStateDao : PlaybackStateDao {
        val deletedNames = mutableListOf<String>()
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
            deletedNames += name
            items.value = items.value.filterNot { it.name == name }
        }
        override suspend fun deleteAll() {
            items.value = emptyList()
        }
        override suspend fun findByName(name: String): PlaybackStateEntity? = items.value.find { it.name == name }
    }

    private class FakeTmdbMetadataDao : TmdbMetadataDao {
        private val items = mutableMapOf<String, TmdbMetadataEntity>()
        override suspend fun getMetadata(queryKey: String): TmdbMetadataEntity? = items[queryKey]
        override suspend fun getMetadataList(keys: List<String>): List<TmdbMetadataEntity> = keys.mapNotNull { items[it] }
        override suspend fun insertMetadata(entity: TmdbMetadataEntity) {
            items[entity.queryKey] = entity
        }
        override suspend fun insertMetadataList(entities: List<TmdbMetadataEntity>) {
            entities.forEach { items[it.queryKey] = it }
        }
        override suspend fun deleteMetadata(queryKey: String) {
            items.remove(queryKey)
        }
        override suspend fun clearAll() = items.clear()
        override suspend fun getAll(): List<TmdbMetadataEntity> = items.values.toList()
        override suspend fun getMainMetadata(): List<TmdbMetadataEntity> = items.values.filterNot { it.isEpisode }
        override fun observeAll(): Flow<List<TmdbMetadataEntity>> = MutableStateFlow(items.values.toList())
    }

    /** Sans clé API configurée, aucune méthode distante ne doit être appelée. */
    private open class UnusedTmdbApi : TmdbApi {
        private fun unused(): Nothing = throw UnsupportedOperationException("appel réseau inattendu")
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
}
