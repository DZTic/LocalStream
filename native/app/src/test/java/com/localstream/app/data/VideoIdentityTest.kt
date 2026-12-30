package com.localstream.app.data

import com.localstream.app.data.db.dao.PlaybackStateDao
import com.localstream.app.data.db.dao.WatchedItemDao
import com.localstream.app.data.db.entity.PlaybackStateEntity
import com.localstream.app.data.db.entity.WatchedItemEntity
import com.localstream.app.data.repository.VideoRepository
import com.localstream.app.data.repository.WatchStateRepository
import com.localstream.app.data.scanner.MediaScanner
import com.localstream.app.di.NoOpPlaybackStateDao
import com.localstream.app.di.NoOpWatchedItemDao
import com.localstream.app.domain.TitleCleaner
import com.localstream.app.domain.VideoGrouper
import com.localstream.app.domain.VideoNameParser
import com.localstream.app.domain.model.MovieCollection
import com.localstream.app.domain.model.VideoItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Deux fichiers de même nom doivent garder chacun leur état (issue #267). */
class VideoIdentityTest {

    @Test
    fun `episodes named by number are identified with their series`() {
        val id = VideoNameParser.videoId("01 - Pilot.mkv", "$ROOT/Series/ShowA/Saison 1/01 - Pilot.mkv")
        assertEquals("ShowA/Saison 1/01 - Pilot.mkv", id)
        assertEquals("01 - Pilot.mkv", VideoNameParser.fileName(id))
        assertEquals("01   Pilot", TitleCleaner.getCleanTitle(id))
    }

    @Test
    fun `self-explanatory names stay the identifier wherever the file is`() {
        listOf("Dark/Saison 1/Dark.S01E01.mkv", "Movies/Dune.mkv").forEach { path ->
            val name = path.substringAfterLast('/')
            assertEquals(name, VideoNameParser.videoId(name, "$ROOT/$path"))
        }
    }

    @Test
    fun `the oldest file keeps a shared name and the others use their path`() {
        val repository = VideoRepository(
            FixedScanner(listOf(video("Movies/B/Dune.mkv", id = 9), video("Movies/A/Dune.mkv", id = 2), video("Movies/Up.mkv", id = 3))),
        )
        repository.scanAndLoad()
        assertEquals(
            listOf("storage/emulated/0/Movies/B/Dune.mkv", "Dune.mkv", "Up.mkv"),
            repository.getRawVideos().map { it.name },
        )
        assertTrue(repository.getGroupedVideos().filter { it.fileName == "Dune.mkv" }.all { it.cleanTitle == "Dune" })
    }

    @Test
    fun `an episode present twice is grouped under distinct names`() {
        val repository = VideoRepository(
            FixedScanner(listOf(video("A/Dark.S01E01.mkv", id = 1), video("B/Dark.S01E01.mkv", id = 2))),
        )
        val episodes = repository.scanAndLoad().single().episodes.orEmpty()
        assertEquals(2, episodes.distinctBy { it.name }.size)
        assertTrue(episodes.all { it.season == 1 && it.episode == 1 })
    }

    @Test
    fun `former history is copied once to every matching episode`() = runBlocking {
        val watched = mutableMapOf("01.mkv" to WatchedItemEntity("01.mkv", watchedAt = 5L), "Up.mkv" to WatchedItemEntity("Up.mkv"))
        val playback = mutableMapOf("01.mkv" to PlaybackStateEntity("01.mkv", progressPct = 40.0, positionMs = 7L))
        val repository = WatchStateRepository(
            object : WatchedItemDao by NoOpWatchedItemDao() {
                override suspend fun getAllWatchedItems() = watched.values.toList()
                override suspend fun upsertAll(items: List<WatchedItemEntity>) = items.forEach { watched[it.name] = it }
                override suspend fun deleteByName(name: String) { watched.remove(name) }
            },
            object : PlaybackStateDao by NoOpPlaybackStateDao() {
                override suspend fun getAll() = playback.values.toList()
                override suspend fun upsertAll(states: List<PlaybackStateEntity>) = states.forEach { playback[it.name] = it }
                override suspend fun deleteByName(name: String) { playback.remove(name) }
            },
        )
        repository.adoptLegacyNames(
            listOf("ShowA", "ShowB").map { VideoItem(name = "$it/Saison 1/01.mkv", path = "$ROOT/$it/Saison 1/01.mkv") } +
                video("Movies/Up.mkv", id = 3),
        )
        assertEquals(setOf("ShowA/Saison 1/01.mkv", "ShowB/Saison 1/01.mkv", "Up.mkv"), watched.keys)
        assertEquals(5L, watched.getValue("ShowB/Saison 1/01.mkv").watchedAt)
        assertEquals(setOf("ShowA/Saison 1/01.mkv", "ShowB/Saison 1/01.mkv"), playback.keys)
    }

    private class FixedScanner(private val files: List<VideoItem>) : MediaScanner {
        override fun scanVideoFiles(): List<VideoItem> = files
        override fun scanAndGroup(
            whitelistedVideos: Set<String>,
            movieCollections: Map<String, MovieCollection>,
            releaseDates: Map<String, String>,
            rawVideos: List<VideoItem>?,
        ) = VideoGrouper.groupVideos(rawVideos.orEmpty(), movieCollections, releaseDates, whitelistedVideos)
    }

    private companion object {
        const val ROOT = "/storage/emulated/0"
        fun video(path: String, id: Long) =
            VideoItem(name = path.substringAfterLast('/'), path = "$ROOT/$path", mediaStoreId = id)
    }
}
