package com.localstream.app.data

import com.localstream.app.data.scanner.MediaScanner
import com.localstream.app.data.scanner.MediaStoreScanner
import com.localstream.app.domain.model.MovieCollection
import com.localstream.app.domain.model.SubtitleEntry
import com.localstream.app.domain.model.VideoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Test unitaire du scanner sur le syst\u00e8me de fichiers (sans Android Context).
 * [MediaStoreScanner] sans context repli sur [customDirectories].
 */
class MediaStoreScannerTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("localstream_test").toFile()
    }

    @Test
    fun scanVideoFiles_findsVideosByExtension() {
        File(tempDir, "Film.mkv").createNewFile()
        File(tempDir, "Serie.S01E01.mp4").createNewFile()
        File(tempDir, "notes.txt").createNewFile()

        val scanner = MediaStoreScanner(context = null, customDirectories = listOf(tempDir))
        val result = scanner.scanVideoFiles()

        assertEquals(2, result.size)
        assertTrue(result.any { it.name == "Film.mkv" })
        assertTrue(result.any { it.name == "Serie.S01E01.mp4" })
    }

    @Test
    fun scanVideoFiles_returnsEmptyWhenNoVideos() {
        File(tempDir, "doc.pdf").createNewFile()
        val scanner = MediaStoreScanner(context = null, customDirectories = listOf(tempDir))
        assertTrue(scanner.scanVideoFiles().isEmpty())
    }

    @Test
    fun scanVideoFilesPaged_fileSystemEmitsImmutableBatches() {
        repeat(5) { File(tempDir, "Film$it.mkv").createNewFile() }
        val scanner = MediaStoreScanner(customDirectories = listOf(tempDir))
        val batches = mutableListOf<List<VideoItem>>()
        val result = scanner.scanVideoFilesPaged(pageSize = 2, onBatchScanned = { batches.add(it) })
        assertEquals(listOf(2, 2, 1), batches.map { it.size })
        assertEquals(result, batches.flatten())
    }

    @Test(expected = IllegalArgumentException::class)
    fun scanVideoFilesPaged_rejectsZeroPageSize() {
        MediaStoreScanner(customDirectories = listOf(tempDir)).scanVideoFilesPaged(pageSize = 0)
    }

    @Test
    fun scanAndGroup_groupsSeriesEpisodes() {
        File(tempDir, "Dark.S01E01.mkv").createNewFile()
        File(tempDir, "Dark.S01E02.mkv").createNewFile()
        File(tempDir, "Inception.mkv").createNewFile()

        val scanner = MediaStoreScanner(context = null, customDirectories = listOf(tempDir))
        val result = scanner.scanAndGroup()

        // Dark regroup\u00e9 (1 groupe) + Inception (1 film) = 2 \u00e9l\u00e9ments
        assertEquals(2, result.size)
        val dark = result.firstOrNull { it.isSeriesGroup }
        assertTrue(dark != null)
        assertEquals(2, dark?.episodes?.size)
    }

    @Test
    fun scanVideoFilesPaged_returnsAllVideosWithCallback() {
        File(tempDir, "Vid1.mkv").createNewFile()
        File(tempDir, "Vid2.mp4").createNewFile()
        val scanner = MediaStoreScanner(context = null, customDirectories = listOf(tempDir))
        var batchCalls = 0
        val result = scanner.scanVideoFilesPaged(pageSize = 1) {
            batchCalls++
        }
        assertEquals(2, result.size)
    }

    @Test
    fun scanAndGroup_withRawVideos_reusesPassedVideos() {
        val preScanned = listOf(
            VideoItem(url = "file://custom/Item1.mkv", name = "Item1.mkv"),
            VideoItem(url = "file://custom/Item2.mkv", name = "Item2.mkv"),
        )
        val scanner = MediaStoreScanner(context = null, customDirectories = listOf(tempDir))
        val result = scanner.scanAndGroup(rawVideos = preScanned)

        assertEquals(2, result.size)
        assertTrue(result.any { it.name == "Item1.mkv" })
        assertTrue(result.any { it.name == "Item2.mkv" })
    }

    @Test
    fun findSubtitles_returnsEveryLanguageOfTheVideoOnly() {
        listOf(
            "Film.srt", "Film.fr.srt", "film.EN.ass", "Film.fr.forced.vtt",
            "Film.2.srt", "Filmographie.srt", "Autre.srt", "Film.txt", "Film.mkv",
        ).forEach { File(tempDir, it).createNewFile() }
        File(tempDir, "Autre dossier").mkdir()
        File(tempDir, "Autre dossier/Film.de.srt").createNewFile()

        val scanner = MediaStoreScanner(context = null, customDirectories = listOf(tempDir))
        val film = scanner.scanVideoFiles().single()

        assertEquals(
            setOf("Film.srt", "Film.fr.srt", "film.EN.ass", "Film.fr.forced.vtt"),
            scanner.findSubtitles(film).map { it.name }.toSet(),
        )
        assertTrue(scanner.findSubtitles(VideoItem(name = "https://exemple.fr/a.mp4")).isEmpty())
    }
}
