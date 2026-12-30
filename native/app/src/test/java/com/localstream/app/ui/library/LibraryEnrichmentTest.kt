package com.localstream.app.ui.library

import com.localstream.app.data.db.dao.TmdbMetadataDao
import com.localstream.app.data.db.entity.TmdbMetadataEntity
import com.localstream.app.data.remote.tmdb.TmdbApi
import com.localstream.app.data.remote.tmdb.dto.TmdbBelongsToCollectionDto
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
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Premier enrichissement d'une grande bibliothèque : 240 films, deux par saga, 300 ms par requête. */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryEnrichmentTest {

    private val dispatcher = StandardTestDispatcher()
    private val settings = object : SettingsRepository() {
        override suspend fun getTmdbApiKey() = "key"
    }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `sagas appear step by step even when a request is stuck`() = runTest(dispatcher) {
        val library = library(SlowApi(), NoOpTmdbMetadataDao())
        library.refreshLibrary()

        library.uiState.first { state -> state.videos.any { it.isSeriesGroup } }
        val firstSagaMs = currentTime
        library.uiState.first { state -> state.videos.count { it.isSeriesGroup } >= FILMS / 2 - 1 }
        val otherSagasMs = currentTime
        advanceUntilIdle()
        println("MESURE première saga=$firstSagaMs ms, toutes sauf la bloquée=$otherSagasMs ms, fin=$currentTime ms")

        assertTrue("$firstSagaMs ms", firstSagaMs < 5_000L)
        assertTrue("$otherSagasMs ms", otherSagasMs < STUCK_REQUEST_MS)
        assertEquals(FILMS / 2, library.uiState.value.videos.count { it.isSeriesGroup })
    }

    @Test
    fun `cached sagas are in the first display and an offline phone stops asking`() = runTest(dispatcher) {
        val api = OfflineApi()
        val library = library(api, CachedDao())
        library.refreshLibrary()

        val first = library.uiState.first { it.videos.isNotEmpty() }
        assertEquals(1, first.videos.count { it.isSeriesGroup })
        advanceUntilIdle()
        assertTrue("${api.calls} calls", api.calls < 30)
        assertEquals(MetadataError.UNREACHABLE, library.uiState.value.metadataError)
    }

    private fun library(api: TmdbApi, dao: TmdbMetadataDao) = LibraryViewModel(
        videoRepository = VideoRepository(FilmScanner()),
        watchStateRepository = WatchStateRepository(NoOpWatchedItemDao(), NoOpPlaybackStateDao()),
        tmdbRepository = TmdbRepository(api, dao, settings),
        settingsRepository = settings,
        ioDispatcher = dispatcher,
        computationDispatcher = dispatcher,
    )

    private class FilmScanner : MediaScanner by NoOpScanner() {
        private val films = (0 until FILMS).map { VideoItem(name = "Film $it.mkv", path = "/Movies/Film $it.mkv") }

        override fun scanVideoFiles(): List<VideoItem> = films
        override fun scanVideoFiles(onBatchScanned: (List<VideoItem>) -> Unit): List<VideoItem> = films
        override fun scanAndGroup(
            whitelistedVideos: Set<String>,
            movieCollections: Map<String, MovieCollection>,
            releaseDates: Map<String, String>,
            rawVideos: List<VideoItem>?,
        ): List<VideoItem> =
            VideoGrouper.groupVideos(rawVideos.orEmpty(), movieCollections, releaseDates, whitelistedVideos)
    }

    private class SlowApi : TmdbApi by NoOpTmdbApi() {
        override suspend fun searchMulti(
            apiKey: String,
            query: String,
            language: String,
            overrideKey: String?,
        ): TmdbSearchResponse {
            val id = query.substringAfter("Film ").toLong()
            delay(if (id == 0L) STUCK_REQUEST_MS else REQUEST_MS)
            return TmdbSearchResponse(listOf(TmdbSearchResultDto(id = id, title = query, mediaType = "movie")))
        }

        override suspend fun getMovieDetails(
            movieId: Long,
            apiKey: String,
            language: String,
            overrideKey: String?,
        ): TmdbMovieDetailsDto {
            delay(REQUEST_MS)
            val saga = movieId / 2
            return TmdbMovieDetailsDto(movieId, belongsToCollection = TmdbBelongsToCollectionDto(saga, "Saga $saga"))
        }
    }

    private class OfflineApi : TmdbApi by NoOpTmdbApi() {
        var calls = 0
        override suspend fun searchMulti(
            apiKey: String,
            query: String,
            language: String,
            overrideKey: String?,
        ): TmdbSearchResponse {
            calls++
            throw UnknownHostException("offline")
        }
    }

    private class CachedDao : TmdbMetadataDao by NoOpTmdbMetadataDao() {
        override suspend fun getMainMetadata() = listOf("Film 0.mkv", "Film 1.mkv").map { name ->
            TmdbMetadataEntity(
                queryKey = name,
                json = """{"queryKey":"$name","title":"$name","collectionId":7,"collectionName":"Saga"}""",
                fetchedAt = System.currentTimeMillis(),
            )
        }
    }

    private companion object {
        const val FILMS = 240
        const val REQUEST_MS = 300L
        const val STUCK_REQUEST_MS = 60_000L
    }
}
