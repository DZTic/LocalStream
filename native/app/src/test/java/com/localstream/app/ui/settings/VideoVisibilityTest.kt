package com.localstream.app.ui.settings

import com.localstream.app.data.repository.SettingsRepository
import com.localstream.app.data.repository.TmdbRepository
import com.localstream.app.data.repository.VideoRepository
import com.localstream.app.data.repository.WatchStateRepository
import com.localstream.app.data.scanner.MediaScanner
import com.localstream.app.di.AppContainer
import com.localstream.app.di.NoOpPlaybackStateDao
import com.localstream.app.di.NoOpTmdbApi
import com.localstream.app.di.NoOpTmdbMetadataDao
import com.localstream.app.di.NoOpWatchedItemDao
import com.localstream.app.domain.VideoGrouper
import com.localstream.app.domain.model.MovieCollection
import com.localstream.app.domain.model.SubtitleEntry
import com.localstream.app.domain.model.VideoItem
import com.localstream.app.ui.library.LibraryViewModel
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Vidéos masquées ou réaffichées à la main, du réglage jusqu'à la bibliothèque. */
@OptIn(ExperimentalCoroutinesApi::class)
class VideoVisibilityTest {

    private val dispatcher = StandardTestDispatcher()
    private val film = video("Inception.mkv", 8880L)
    private val concert = video("Concert de Tom.mp4", 2700L)
    private val clip = video("Anniversaire.mp4", 60L)

    private val settings = FakeSettings()
    private val videoRepository = VideoRepository(FakeScanner(listOf(film, concert, clip)))

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `short clips are hidden and choices apply to the library without a new scan`() = runTest(dispatcher) {
        val library = libraryViewModel()
        library.refreshLibrary()
        advanceUntilIdle()
        assertEquals(setOf(film.name, concert.name), library.names())

        val visibility = visibilityViewModel()
        backgroundScope.launch { visibility.uiState.collect() }
        advanceUntilIdle()
        assertEquals(listOf(concert.name, film.name), visibility.uiState.value.shown.map { it.name })
        assertEquals(listOf(clip.name), visibility.uiState.value.hidden.map { it.name })

        visibility.setVisible(visibility.uiState.value.shown.first(), isVisible = false)
        advanceUntilIdle()
        assertEquals(setOf(film.name), library.names())
        assertEquals(setOf(film.name), videoRepository.getGroupedVideos().map { it.name }.toSet())
        assertTrue(videoRepository.isHiddenByUser(concert.name))

        visibility.uiState.value.hidden.forEach { visibility.setVisible(it, isVisible = true) }
        advanceUntilIdle()
        assertEquals(setOf(film.name, concert.name, clip.name), library.names())
        assertTrue(visibility.uiState.value.hidden.isEmpty())
    }

    @Test
    fun `hidden videos stay hidden after restart even when the player loaded the catalogue first`() = runTest(dispatcher) {
        settings.hidden.value = setOf(concert.name)
        settings.included.value = setOf(clip.name)
        videoRepository.scanAndLoad()

        val library = libraryViewModel()
        library.refreshLibrary()
        advanceUntilIdle()

        assertEquals(setOf(film.name, clip.name), library.names())
    }

    private fun LibraryViewModel.names() = uiState.value.videos.map { it.name }.toSet()

    private fun video(name: String, duration: Long) = VideoItem(
        name = name,
        path = "/storage/emulated/0/Download/$name",
        duration = duration,
    )

    private fun libraryViewModel() = LibraryViewModel(
        videoRepository = videoRepository,
        watchStateRepository = WatchStateRepository(NoOpWatchedItemDao(), NoOpPlaybackStateDao()),
        tmdbRepository = TmdbRepository(NoOpTmdbApi(), NoOpTmdbMetadataDao(), settings),
        settingsRepository = settings,
        ioDispatcher = dispatcher,
        computationDispatcher = dispatcher,
    )

    private fun visibilityViewModel() = VideoVisibilityViewModel(
        AppContainer(overrideVideoRepository = videoRepository, overrideSettingsRepository = settings),
        computationDispatcher = dispatcher,
    )

    private class FakeSettings : SettingsRepository() {
        val included = MutableStateFlow(emptySet<String>())
        val hidden = MutableStateFlow(emptySet<String>())
        override val whitelistedVideos: Flow<Set<String>> = included
        override val hiddenVideos: Flow<Set<String>> = hidden

        override suspend fun setVideoVisible(name: String, isVisible: Boolean, isAutoHidden: Boolean) {
            included.value = if (isVisible && isAutoHidden) included.value + name else included.value - name
            hidden.value = if (!isVisible && !isAutoHidden) hidden.value + name else hidden.value - name
        }
    }

    private class FakeScanner(private val raw: List<VideoItem>) : MediaScanner {
        override fun scanVideoFiles(): List<VideoItem> = raw
        override fun scanSubtitleFiles(): List<SubtitleEntry> = emptyList()
        override fun scanAndGroup(
            whitelistedVideos: Set<String>,
            movieCollections: Map<String, MovieCollection>,
            releaseDates: Map<String, String>,
            rawVideos: List<VideoItem>?,
        ): List<VideoItem> =
            VideoGrouper.groupVideos(rawVideos ?: raw, movieCollections, releaseDates, whitelistedVideos)
    }
}
