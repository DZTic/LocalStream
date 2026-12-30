package com.localstream.app.ui.player

import com.localstream.app.data.local.SubtitleCache
import com.localstream.app.data.local.SubtitleImporter
import com.localstream.app.data.repository.VideoRepository
import com.localstream.app.data.scanner.MediaStoreScanner
import com.localstream.app.di.AppContainer
import java.io.File
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Sous-titres placés à côté de la vidéo : proposés dès l'ouverture, sans manipulation. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerLocalSubtitlesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val systemLocale = Locale.getDefault()
    private val importer by lazy {
        SubtitleImporter(SubtitleCache(folder.newFolder("cache"))) { File(URI(it)).inputStream() }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        Locale.setDefault(Locale.FRANCE)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        Locale.setDefault(systemLocale)
    }

    @Test
    fun `every language is listed and the device language is shown`() = runTest(dispatcher) {
        listOf("Show.S01E01.en.srt", "Show.S01E01.fr.forced.srt", "Show.S01E01.fr.srt").forEach { addFile(it) }
        val player = player("Show.S01E01.mkv", "Show.S01E02.mkv")
        advanceUntilIdle()

        val state = player.uiState.value
        assertEquals("Show.S01E01.mkv", state.currentVideo?.name)
        assertEquals(3, state.subtitleTracks.size)
        assertTrue(state.subtitleTracks.all { it.isExternal && it.uriString.orEmpty().startsWith("file://") })
        assertEquals("Show.S01E01.fr.srt", state.subtitleTracks.single { it.isSelected }.label)
        assertEquals("local_Show.S01E01.fr.srt", state.selectedSubtitleTrackId)
    }

    @Test
    fun `a foreign subtitle is offered but not shown`() = runTest(dispatcher) {
        addFile("Film.en.srt")
        val player = player("Film.mkv")
        advanceUntilIdle()

        assertEquals("en", player.uiState.value.subtitleTracks.single().language)
        assertNull(player.uiState.value.selectedSubtitleTrackId)
    }

    @Test
    fun `next episode drops the previous subtitles and offset`() = runTest(dispatcher) {
        addFile("Show.S01E01.srt")
        val player = player("Show.S01E01.mkv", "Show.S01E02.mkv")
        advanceUntilIdle()
        player.adjustSubtitleOffset(500L)
        assertEquals(500L, player.uiState.value.subtitleOffsetMs)

        player.playNextVideo()
        advanceUntilIdle()

        assertEquals("Show.S01E02.mkv", player.uiState.value.currentVideo?.name)
        assertTrue(player.uiState.value.subtitleTracks.isEmpty())
        assertNull(player.uiState.value.selectedSubtitleTrackId)
        assertEquals(0L, player.uiState.value.subtitleOffsetMs)
    }

    @Test
    fun `imported subtitles are converted to UTF-8 and copied once`() {
        val source = addFile("Film.srt", "Déjà vu".toByteArray(charset("windows-1252")))
        val uri = "file://${source.path}"

        val copy = File(URI(importer.importFile(uri, "Film.srt")!!))
        assertEquals("Déjà vu", copy.readText())
        assertEquals(copy, File(URI(importer.importFile(uri, "Film.srt")!!)))
        assertEquals("ass", File(URI(importer.importFile(uri, "Film.ASS")!!)).extension)
        assertNull(importer.importFile("file://${folder.root}/absent.srt", "absent.srt"))
    }

    private fun addFile(name: String, content: ByteArray = "sub".toByteArray()) =
        File(folder.root, name).apply { writeBytes(content) }

    private fun player(vararg videos: String): PlayerViewModel {
        videos.forEach { addFile(it) }
        val container = AppContainer(
            overrideVideoRepository = VideoRepository(MediaStoreScanner(customDirectories = listOf(folder.root))),
            overrideSubtitleImporter = importer,
        )
        return PlayerViewModel(videos.first(), container)
    }
}
