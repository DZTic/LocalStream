package com.localstream.app.data.repository

import com.localstream.app.data.db.dao.PlaybackStateDao
import com.localstream.app.data.db.dao.WatchedItemDao
import com.localstream.app.data.db.entity.PlaybackStateEntity
import com.localstream.app.data.db.entity.WatchedItemEntity
import com.localstream.app.di.NoOpPlaybackStateDao
import com.localstream.app.di.NoOpWatchedItemDao
import com.localstream.app.domain.model.VideoItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Une action sur une série de 200 épisodes ne doit pas lancer 200 écritures (#285). */
class GroupedWritesTest {

    private val watched = CountingWatchedDao()
    private val playback = CountingPlaybackDao()
    private var transactions = 0
    private val repository = WatchStateRepository(watched, playback) { block ->
        transactions++
        block()
    }
    private val episodes = (1..200).map { VideoItem(name = "Lost S01E$it.mkv", season = 1, episode = it) }
    private val series = VideoItem(name = "Lost", isSeriesGroup = true, isTvSeries = true, episodes = episodes)

    @Test
    fun `marquer une serie vue puis non vue fait une ecriture a chaque fois`() = runTest {
        repository.markSeriesWatched(series, true)
        assertEquals(1, transactions)
        assertEquals(1, watched.writes)
        assertEquals(201, watched.items.size)

        repository.markSeriesWatched(series, false)
        assertEquals(2, transactions)
        assertEquals(2, watched.writes)
        assertTrue(watched.items.isEmpty())
    }

    @Test
    fun `le dernier episode vu marque la serie, et le decocher la demarque`() = runTest {
        episodes.dropLast(1).forEach { repository.setWatched(it.name, true) }
        watched.reads = 0

        repository.toggleEpisodeWatched(series, episodes.last())
        assertTrue("Lost" in watched.items)
        assertEquals(1, watched.reads)
        assertEquals(1, transactions)

        repository.toggleEpisodeWatched(series, episodes.first())
        assertTrue("Lost" !in watched.items)
        assertEquals(199, watched.items.size)
    }

    @Test
    fun `retirer de l'historique puis annuler rend le meme etat`() = runTest {
        repository.markSeriesWatched(series, true)
        repository.savePlaybackState(episodes[3].name, positionMs = 5_000L, durationMs = 10_000L)
        repository.setWatched("Autre.mkv", true)
        val before = watched.items.toMap() to playback.items.toMap()
        transactions = 0

        val snapshot = repository.forget(episodes.mapTo(hashSetOf("Lost")) { it.name })
        assertEquals(setOf("Autre.mkv"), watched.items.keys)
        assertTrue(playback.items.isEmpty())
        assertEquals(1, transactions)

        repository.restore(snapshot)
        assertEquals(before, watched.items.toMap() to playback.items.toMap())
    }

    @Test
    fun `effacer la progression d'une grande serie respecte la limite de SQLite`() = runTest {
        repository.clearProgress((1..1200).map { "e$it" })
        assertEquals(listOf(500, 500, 200), playback.deletedSizes)
        assertEquals(1, transactions)
    }

    private class CountingWatchedDao : WatchedItemDao by NoOpWatchedItemDao() {
        val items = sortedMapOf<String, WatchedItemEntity>()
        var writes = 0
        var reads = 0
        override suspend fun getAllWatchedItems() = items.values.toList().also { reads++ }
        override suspend fun findByName(name: String) = items[name].also { reads++ }
        override suspend fun upsert(item: WatchedItemEntity) = upsertAll(listOf(item))
        override suspend fun upsertAll(items: List<WatchedItemEntity>) {
            writes++
            items.forEach { this.items[it.name] = it }
        }
        override suspend fun deleteByName(name: String) = deleteByNames(listOf(name))
        override suspend fun deleteByNames(names: List<String>) {
            writes++
            names.forEach(items::remove)
        }
    }

    private class CountingPlaybackDao : PlaybackStateDao by NoOpPlaybackStateDao() {
        val items = sortedMapOf<String, PlaybackStateEntity>()
        val deletedSizes = mutableListOf<Int>()
        override suspend fun getAll() = items.values.toList()
        override suspend fun upsert(state: PlaybackStateEntity) {
            items[state.name] = state
        }
        override suspend fun upsertAll(states: List<PlaybackStateEntity>) = states.forEach { items[it.name] = it }
        override suspend fun deleteByNames(names: List<String>) {
            deletedSizes += names.size
            names.forEach(items::remove)
        }
    }
}
