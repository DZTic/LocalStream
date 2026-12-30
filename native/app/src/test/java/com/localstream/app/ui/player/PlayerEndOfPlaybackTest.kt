package com.localstream.app.ui.player

import com.localstream.app.data.db.dao.PlaybackStateDao
import com.localstream.app.data.db.entity.PlaybackStateEntity
import com.localstream.app.data.repository.VideoRepository
import com.localstream.app.data.repository.WatchStateRepository
import com.localstream.app.data.scanner.MediaScanner
import com.localstream.app.di.AppContainer
import com.localstream.app.di.NoOpPlaybackStateDao
import com.localstream.app.di.NoOpWatchedItemDao
import com.localstream.app.domain.model.MovieCollection
import com.localstream.app.domain.model.SubtitleEntry
import com.localstream.app.domain.model.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Fin de lecture : minuterie de veille (#255) et proposition de la vidéo suivante (#258). */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerEndOfPlaybackTest {

    private val movie = VideoItem(name = "Inception.2010.1080p.mkv", path = "/movies/Inception.mkv", duration = 8800L)
    private val personal = VideoItem(name = "VID_20240101_120000.mp4", path = "/DCIM/Camera/VID_20240101_120000.mp4")
    private val ep1 = episode(1)
    private val ep2 = episode(2)
    private val series = VideoItem(
        name = "Breaking Bad",
        isSeriesGroup = true,
        isTvSeries = true,
        episodes = listOf(ep1, ep2),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `sleep timer expiry asks the player to pause and the position is saved`() = runTest {
        val playbackDao = RecordingPlaybackStateDao()
        val viewModel = playerFor(movie, raw = listOf(movie), grouped = listOf(movie), playbackDao = playbackDao)
        var expirations = 0
        backgroundScope.launch { viewModel.sleepTimerExpired.collect { expirations++ } }
        advanceUntilIdle()
        viewModel.onPlayingStateChanged(true)

        viewModel.startSleepTimer(1)
        advanceTimeBy(59_000L)
        runCurrent()
        assertEquals(0, expirations)

        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(1, expirations)
        assertNull(viewModel.uiState.value.sleepTimerRemainingSeconds)
        // L'état suit ExoPlayer : il ne passe en pause qu'une fois la lecture réellement arrêtée.
        assertTrue(viewModel.uiState.value.isPlaying)

        viewModel.onPositionChanged(positionMs = 60_000L, durationMs = 8_800_000L)
        viewModel.onPlayingStateChanged(false)
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isPlaying)
        assertEquals(60_000L, playbackDao.last?.positionMs)
    }

    @Test
    fun `cancelled sleep timer never pauses the player`() = runTest {
        val viewModel = playerFor(movie, raw = listOf(movie), grouped = listOf(movie))
        var expirations = 0
        backgroundScope.launch { viewModel.sleepTimerExpired.collect { expirations++ } }
        advanceUntilIdle()

        viewModel.startSleepTimer(1)
        advanceTimeBy(30_000L)
        viewModel.cancelSleepTimer()
        advanceUntilIdle()

        assertEquals(0, expirations)
    }

    @Test
    fun `sleep timer expiry cancels the pending next episode`() = runTest {
        val viewModel = seriesPlayer()
        advanceUntilIdle()

        viewModel.startSleepTimer(1)
        viewModel.onVideoEnded()
        assertTrue(viewModel.uiState.value.isNextVideoPromptVisible)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isNextVideoPromptVisible)
    }

    @Test
    fun `no next video after a standalone movie even when a personal video follows in the scan`() = runTest {
        val viewModel = playerFor(movie, raw = listOf(movie, personal), grouped = listOf(movie))
        advanceUntilIdle()

        viewModel.onVideoEnded()
        advanceUntilIdle()

        assertNull(viewModel.uiState.value.nextVideo)
        assertFalse(viewModel.uiState.value.isNextVideoPromptVisible)
    }

    @Test
    fun `next video is cleared when the last episode starts`() = runTest {
        val viewModel = seriesPlayer()
        advanceUntilIdle()
        assertEquals(ep2.name, viewModel.uiState.value.nextVideo?.name)

        viewModel.playNextVideo()
        advanceUntilIdle()

        assertEquals(ep2.name, viewModel.uiState.value.currentVideo?.name)
        assertNull(viewModel.uiState.value.nextVideo)
    }

    @Test
    fun `next movie of a saga is proposed`() = runTest {
        val film1 = VideoItem(name = "Dune.2021.mkv", path = "/movies/Dune.2021.mkv")
        val film2 = VideoItem(name = "Dune.Part.Two.2024.mkv", path = "/movies/Dune.Part.Two.2024.mkv")
        val saga = VideoItem(
            name = "Dune - Saga",
            seriesName = "Dune - Saga",
            isSeriesGroup = true,
            episodes = listOf(film1, film2),
        )
        val viewModel = playerFor(film1, raw = listOf(film2, film1), grouped = listOf(saga))
        advanceUntilIdle()

        assertEquals(film2.name, viewModel.uiState.value.nextVideo?.name)
    }

    @Test
    fun `cancelling the next video stays on the current one until the end is reached again`() = runTest {
        val viewModel = seriesPlayer()
        advanceUntilIdle()

        viewModel.onVideoEnded()
        viewModel.dismissNextVideoPrompt()
        assertFalse(viewModel.uiState.value.isNextVideoPromptVisible)
        assertEquals(ep1.name, viewModel.uiState.value.currentVideo?.name)

        viewModel.onPlaybackLeftEnd()
        viewModel.onVideoEnded()
        assertTrue(viewModel.uiState.value.isNextVideoPromptVisible)
    }

    @Test
    fun `seeking back after the end hides the next video prompt`() = runTest {
        val viewModel = seriesPlayer()
        advanceUntilIdle()

        viewModel.onVideoEnded()
        assertTrue(viewModel.uiState.value.isNextVideoPromptVisible)
        viewModel.onPlaybackLeftEnd()

        assertFalse(viewModel.uiState.value.isEnded)
        assertFalse(viewModel.uiState.value.isNextVideoPromptVisible)
    }

    private fun episode(number: Int) = VideoItem(
        name = "Breaking.Bad.S01E0$number.mkv",
        path = "/tv/s1e$number.mkv",
        seriesName = "Breaking Bad",
        season = 1,
        episode = number,
        duration = 2700L,
    )

    private fun seriesPlayer() = playerFor(ep1, raw = listOf(ep1, ep2, personal), grouped = listOf(series))

    private fun playerFor(
        video: VideoItem,
        raw: List<VideoItem>,
        grouped: List<VideoItem>,
        playbackDao: PlaybackStateDao = NoOpPlaybackStateDao(),
    ): PlayerViewModel {
        val videoRepository = VideoRepository(FakeScanner(raw, grouped)).apply { scanAndLoad() }
        return PlayerViewModel(
            video.name,
            AppContainer(
                overrideVideoRepository = videoRepository,
                overrideWatchStateRepository = WatchStateRepository(NoOpWatchedItemDao(), playbackDao),
            ),
        )
    }

    private class RecordingPlaybackStateDao(
        private val delegate: PlaybackStateDao = NoOpPlaybackStateDao(),
    ) : PlaybackStateDao by delegate {
        var last: PlaybackStateEntity? = null

        override suspend fun upsert(state: PlaybackStateEntity) {
            last = state
        }
    }

    private class FakeScanner(
        private val raw: List<VideoItem>,
        private val grouped: List<VideoItem>,
    ) : MediaScanner {
        override fun scanVideoFiles(): List<VideoItem> = raw
        override fun scanSubtitleFiles(): List<SubtitleEntry> = emptyList()
        override fun scanAndGroup(
            whitelistedVideos: Set<String>,
            movieCollections: Map<String, MovieCollection>,
            releaseDates: Map<String, String>,
            rawVideos: List<VideoItem>?,
        ): List<VideoItem> = grouped
    }
}
