package com.localstream.app.ui.player

import com.localstream.app.data.local.SubtitleCache
import com.localstream.app.data.local.SubtitleImporter
import com.localstream.app.data.db.dao.PlaybackStateDao
import com.localstream.app.data.db.dao.WatchedItemDao
import com.localstream.app.data.db.entity.PlaybackStateEntity
import com.localstream.app.data.db.entity.WatchedItemEntity
import com.localstream.app.data.repository.VideoRepository
import com.localstream.app.data.repository.WatchStateRepository
import com.localstream.app.data.scanner.MediaStoreScanner
import com.localstream.app.di.AppContainer
import com.localstream.app.di.NoOpPlaybackStateDao
import com.localstream.app.di.NoOpWatchedItemDao
import java.io.ByteArrayInputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Choix conservés d'une lecture à l'autre : pistes, sous-titres ajoutés, file de lecture. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerPreferencesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val videos = listOf("Show.S01E01.mkv", "Show.S01E02.mkv", "Film.2010.mkv")
    private var pickedFile = "sub".toByteArray()

    private val watchedItems = mutableMapOf<String, WatchedItemEntity>()
    private val playbackStates = mutableMapOf<String, PlaybackStateEntity>()
    private val watchState = WatchStateRepository(
        object : WatchedItemDao by NoOpWatchedItemDao() {
            override suspend fun getAllWatchedItems() = watchedItems.values.toList()
            override suspend fun findByName(name: String) = watchedItems[name]
            override suspend fun upsert(item: WatchedItemEntity) { watchedItems[item.name] = item }
        },
        object : PlaybackStateDao by NoOpPlaybackStateDao() {
            override suspend fun getAll() = playbackStates.values.toList()
            override suspend fun upsert(state: PlaybackStateEntity) { playbackStates[state.name] = state }
        },
    )

    private val container by lazy {
        videos.forEach { File(folder.root, it).writeText("x") }
        AppContainer(
            overrideVideoRepository = VideoRepository(MediaStoreScanner(customDirectories = listOf(folder.root))),
            overrideWatchStateRepository = watchState,
            overrideSubtitleImporter = SubtitleImporter(SubtitleCache(folder.newFolder("cache"))) {
                ByteArrayInputStream(pickedFile)
            },
        )
    }

    private val audio = listOf(
        AudioTrackUiState("a_en", "Anglais", language = "en", isSelected = true),
        AudioTrackUiState("a_fr", "Français", language = "fr"),
    )
    private val subtitles = listOf(
        SubtitleTrackUiState("s_en", "Anglais", language = "en"),
        SubtitleTrackUiState("s_fr", "Français", language = "fr"),
    )

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `tracks chosen for an episode apply to the next one`() = runTest(dispatcher) {
        val player = PlayerViewModel(videos[0], container)
        advanceUntilIdle()
        player.updateTracks(audio, subtitles)
        assertEquals("a_en", player.uiState.value.selectedAudioTrackId)
        assertNull(player.uiState.value.selectedSubtitleTrackId)
        player.selectAudioTrack("a_fr")
        player.selectSubtitleTrack("s_en")
        advanceUntilIdle()

        val next = PlayerViewModel(videos[1], container)
        advanceUntilIdle()
        next.updateTracks(emptyList(), emptyList())
        next.updateTracks(audio, subtitles)
        assertEquals("a_fr", next.uiState.value.selectedAudioTrackId)
        assertEquals("s_en", next.uiState.value.selectedSubtitleTrackId)

        next.selectSubtitleTrack(null)
        next.updateTracks(audio, subtitles)
        assertNull(next.uiState.value.selectedSubtitleTrackId)
        advanceUntilIdle()
        val third = PlayerViewModel(videos[0], container)
        advanceUntilIdle()
        third.updateTracks(audio, subtitles)
        assertNull(third.uiState.value.selectedSubtitleTrackId)
    }

    @Test
    fun `a picked subtitle is shown again at the next playback`() = runTest(dispatcher) {
        val player = PlayerViewModel(videos[2], container)
        advanceUntilIdle()
        player.importSubtitle("content://docs/film.srt")
        advanceUntilIdle()
        assertEquals("film.srt", player.uiState.value.subtitleTracks.single { it.isSelected }.label)

        val again = PlayerViewModel(videos[2], container)
        advanceUntilIdle()
        assertEquals("film.srt", again.uiState.value.subtitleTracks.single { it.isSelected }.label)

        again.selectSubtitleTrack(null)
        advanceUntilIdle()
        val refused = PlayerViewModel(videos[2], container)
        advanceUntilIdle()
        assertFalse(refused.uiState.value.subtitleTracks.single().isSelected)
    }

    @Test
    fun `an oversized file is refused with an explanation`() = runTest(dispatcher) {
        pickedFile = ByteArray(SubtitleImporter.MAX_FILE_BYTES + 1)
        val player = PlayerViewModel(videos[2], container)
        advanceUntilIdle()
        player.importSubtitle("content://docs/film.mkv")
        advanceUntilIdle()

        assertNotNull(player.uiState.value.notice)
        assertEquals(emptyList<SubtitleTrackUiState>(), player.uiState.value.subtitleTracks)
        assertFalse(player.uiState.value.isImportingSubtitle)
    }

    @Test
    fun `play all follows the list and a missing file is reported`() = runTest(dispatcher) {
        val queue = listOf(videos[2], videos[0])
        val player = PlayerViewModel(videos[2], container, queue)
        advanceUntilIdle()
        assertEquals(videos[0], player.uiState.value.nextVideo?.name)
        player.playNextVideo()
        advanceUntilIdle()
        assertNull(player.uiState.value.nextVideo)

        val missing = PlayerViewModel("Supprime.mkv", container)
        advanceUntilIdle()
        assertEquals(PlayerViewModel.MISSING_FILE_MESSAGE, missing.uiState.value.errorMessage)
    }

    @Test
    fun `position is saved and watched needs real playback past 90 percent`() = runTest(dispatcher) {
        val player = PlayerViewModel(videos[2], container)
        advanceUntilIdle()
        player.onPositionChanged(positionMs = 95_000L, durationMs = 100_000L)
        player.previewPosition(99_000L)
        advanceUntilIdle()
        assertEquals(95_000L, playbackStates.getValue(videos[2]).positionMs)
        assertEquals(emptySet<String>(), watchedItems.keys)

        val ticks = PlayerViewModel.WATCHED_CONFIRMATION_MS / PlayerViewModel.PLAYBACK_TICK_MS
        repeat(ticks.toInt() - 1) { player.onPlaybackTick(positionMs = 95_000L, durationMs = 100_000L) }
        advanceUntilIdle()
        assertEquals(emptySet<String>(), watchedItems.keys)
        player.onPlaybackTick(positionMs = 95_000L, durationMs = 100_000L)
        advanceUntilIdle()
        assertEquals(setOf(videos[2]), watchedItems.keys)
    }

    @Test
    fun `progress made in another app is saved and used to resume`() = runTest(dispatcher) {
        videos.forEach { File(folder.root, it).writeText("x") }
        container.videoRepository.scanAndLoad()
        val external = ExternalPlayback(container)
        external.saveResult(videos[2], ExternalPlaybackResult(4_000L, durationMs = 100_000L, isCompleted = false))
        assertEquals(4_000L, external.prepare(videos[2]).positionMs)
        assertEquals(emptySet<String>(), watchedItems.keys)

        external.saveResult(videos[2], ExternalPlaybackResult(95_000L, durationMs = 100_000L, isCompleted = false))
        external.saveResult(videos[0], ExternalPlaybackResult(0L, durationMs = 0L, isCompleted = true))
        assertEquals(setOf(videos[0], videos[2]), watchedItems.keys)
    }
}
