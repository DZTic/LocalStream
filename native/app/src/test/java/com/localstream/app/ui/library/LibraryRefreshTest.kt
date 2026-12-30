package com.localstream.app.ui.library

import com.localstream.app.data.remote.tmdb.TmdbApi
import com.localstream.app.data.remote.tmdb.dto.TmdbMovieDetailsDto
import com.localstream.app.data.remote.tmdb.dto.TmdbSearchResponse
import com.localstream.app.data.remote.tmdb.dto.TmdbSearchResultDto
import com.localstream.app.data.repository.SettingsRepository
import com.localstream.app.data.repository.TmdbRepository
import com.localstream.app.data.repository.VideoRepository
import com.localstream.app.data.repository.WatchStateRepository
import com.localstream.app.data.scanner.MediaScanner
import com.localstream.app.di.NoOpPlaybackStateDao
import com.localstream.app.di.NoOpScanner
import com.localstream.app.di.NoOpTmdbApi
import com.localstream.app.di.NoOpTmdbMetadataDao
import com.localstream.app.di.NoOpWatchedItemDao
import com.localstream.app.domain.VideoGrouper
import com.localstream.app.domain.model.MetadataError
import com.localstream.app.domain.model.MovieCollection
import com.localstream.app.domain.model.VideoItem
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

/** Actualisation de la bibliothèque et prise en compte de la clé TMDB sans redémarrage. */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryRefreshTest {

    private val dispatcher = StandardTestDispatcher()
    private val scanner = CountingScanner()
    private val api = FakeTmdbApi()
    private val language = MutableStateFlow("fr-FR")
    private val settings = object : SettingsRepository() {
        override val metadataLanguage = language
    }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `returning to the app rescans only when videos changed`() = runTest(dispatcher) {
        val library = libraryViewModel()
        library.refreshLibrary()
        advanceUntilIdle()

        library.refreshIfChanged()
        advanceUntilIdle()
        assertEquals(1, scanner.scans)

        scanner.files = scanner.files + video("Dune.mkv")
        library.refreshIfChanged()
        advanceUntilIdle()
        assertEquals(2, scanner.scans)
        assertEquals(setOf("Inception.mkv", "Dune.mkv"), library.uiState.value.videos.map { it.name }.toSet())

        scanner.files = scanner.files.drop(1)
        library.refreshIfChanged()
        advanceUntilIdle()
        assertEquals(listOf("Dune.mkv"), library.uiState.value.videos.map { it.name })
    }

    @Test
    fun `user refresh always rescans and ends its indicator`() = runTest(dispatcher) {
        val library = libraryViewModel()
        library.refreshLibrary()
        advanceUntilIdle()

        library.onUserRefresh()
        assertTrue(library.uiState.value.isRefreshing)
        advanceUntilIdle()

        assertEquals(2, scanner.scans)
        assertFalse(library.uiState.value.isRefreshing)
    }

    @Test
    fun `a key added in the settings is used without restart nor scan, once typed`() = runTest(dispatcher) {
        val library = libraryViewModel()
        library.refreshLibrary()
        advanceUntilIdle()
        assertEquals(false, library.uiState.value.hasTmdbKey)

        settings.saveTmdbApiKey("k")
        advanceTimeBy(200)
        assertEquals(true, library.uiState.value.hasTmdbKey)
        settings.saveTmdbApiKey("key")
        advanceUntilIdle()

        assertEquals(1, scanner.scans)
        assertEquals(setOf("key"), api.keys)
    }

    @Test
    fun `a rejected key is reported once and stops the requests`() = runTest(dispatcher) {
        scanner.files = (1..30).map { video("Film $it.mkv") }
        api.failure = HttpException(Response.error<Unit>(401, "".toResponseBody()))
        settings.saveTmdbApiKey("revoked")
        val library = libraryViewModel()
        library.refreshLibrary()
        advanceUntilIdle()

        assertEquals(MetadataError.INVALID_KEY, library.uiState.value.metadataError)
        assertTrue("${api.calls} calls", api.calls < 30)
    }

    @Test
    fun `an unreachable TMDB is reported and can be retried`() = runTest(dispatcher) {
        api.failure = IOException("offline")
        settings.saveTmdbApiKey("key")
        val library = libraryViewModel()
        library.refreshLibrary()
        advanceUntilIdle()
        assertEquals(MetadataError.UNREACHABLE, library.uiState.value.metadataError)
        assertFalse(library.uiState.value.isFetchingMetadata)

        api.failure = null
        library.retryMetadata()
        advanceUntilIdle()
        assertNull(library.uiState.value.metadataError)
        assertEquals(1, scanner.scans)
    }

    @Test
    fun `choosing another language updates the titles without a new scan`() = runTest(dispatcher) {
        api.results = listOf(TmdbSearchResultDto(id = 1, title = "Inception", mediaType = "movie"))
        settings.saveTmdbApiKey("key")
        val library = libraryViewModel()
        library.refreshLibrary()
        advanceUntilIdle()
        assertEquals("fr-FR", library.uiState.value.metadata.getValue("Inception.mkv").title)

        language.value = "en-US"
        advanceUntilIdle()
        assertEquals("en-US", library.uiState.value.metadata.getValue("Inception.mkv").title)
        assertEquals(1, scanner.scans)
        assertEquals(1, api.calls)
    }

    private fun libraryViewModel() = LibraryViewModel(
        videoRepository = VideoRepository(scanner),
        watchStateRepository = WatchStateRepository(NoOpWatchedItemDao(), NoOpPlaybackStateDao()),
        tmdbRepository = TmdbRepository(
            tmdbApi = api,
            tmdbMetadataDao = NoOpTmdbMetadataDao(),
            settingsRepository = settings,
            languageProvider = { language.value },
        ),
        settingsRepository = settings,
        ioDispatcher = dispatcher,
        computationDispatcher = dispatcher,
    )

    private class CountingScanner : MediaScanner by NoOpScanner() {
        var files = listOf(video("Inception.mkv"))
        var scans = 0

        override fun scanVideoFiles(): List<VideoItem> = files.also { scans++ }
        override fun scanVideoFiles(onBatchScanned: (List<VideoItem>) -> Unit): List<VideoItem> = scanVideoFiles()
        override fun listVideoSizes(): Map<String, Long> = files.associate { it.path to it.size }
        override fun scanAndGroup(
            whitelistedVideos: Set<String>,
            movieCollections: Map<String, MovieCollection>,
            releaseDates: Map<String, String>,
            rawVideos: List<VideoItem>?,
        ): List<VideoItem> =
            VideoGrouper.groupVideos(rawVideos ?: files, movieCollections, releaseDates, whitelistedVideos)
    }

    private class FakeTmdbApi : TmdbApi by NoOpTmdbApi() {
        val keys = mutableSetOf<String>()
        var calls = 0
        var failure: Exception? = null
        var results = emptyList<TmdbSearchResultDto>()

        override suspend fun getMovieDetails(
            movieId: Long,
            apiKey: String,
            language: String,
            overrideKey: String?,
        ) = TmdbMovieDetailsDto(movieId, title = language)

        override suspend fun searchMulti(
            apiKey: String,
            query: String,
            language: String,
            overrideKey: String?,
        ): TmdbSearchResponse {
            calls++
            keys += apiKey
            failure?.let { throw it }
            return TmdbSearchResponse(results)
        }
    }

    private companion object {
        fun video(name: String) = VideoItem(name = name, path = "/storage/emulated/0/Movies/$name", size = 1_000L)
    }
}
