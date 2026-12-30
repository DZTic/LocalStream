package com.localstream.app.domain

import com.localstream.app.data.db.entity.PlaybackStateEntity
import com.localstream.app.domain.model.VideoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackResolverTest {
    private val episodes = (1..3).map { VideoItem(name = "Show.S01E0$it.mkv", path = "/tv/$it.mkv") }
    private val show = VideoItem(name = "Show", isSeriesGroup = true, episodes = episodes)

    private fun resolve(name: String, watched: Set<String> = emptySet(), started: List<String> = emptyList()) =
        PlaybackResolver.resolveVideo(
            name = name,
            grouped = listOf(show),
            raw = episodes,
            watched = watched,
            playbackStates = started.associateWith { PlaybackStateEntity(it, progressPct = 10.0, positionMs = 60_000L) },
        )

    @Test
    fun `a series starts at the episode in progress, else the first unwatched one`() {
        assertEquals(episodes[0], resolve("Show"))
        assertEquals(episodes[1], resolve("Show", watched = setOf(episodes[0].name)))
        assertEquals(episodes[2], resolve("Show", started = listOf(episodes[2].name)))
        assertEquals(episodes[0], resolve("Show", watched = episodes.map { it.name }.toSet()))
        assertEquals(episodes[1], resolve(episodes[1].name))
    }

    @Test
    fun `an address is playable and a missing file has no source`() {
        val url = "https://nas.local/a%20b.mkv?token=x%2By"
        assertEquals(url, PlaybackResolver.sourceOf(resolve(url)))
        assertEquals("content://media/1", PlaybackResolver.sourceOf(resolve("content://media/1")))
        assertNull(PlaybackResolver.sourceOf(resolve("Supprime.mkv")))
    }

    @Test
    fun `a rewatched video resumes, a finished one restarts`() {
        val state = PlaybackStateEntity("a", progressPct = 40.0, positionMs = 400_000L, lastPlayedAt = 2_000L)
        fun resume(state: PlaybackStateEntity?, watchedAt: Long?) =
            PlaybackResolver.resumePositionMs(state, watchedAt, durationMs = 1_000_000L)

        assertEquals(400_000L, resume(state, null))
        assertEquals(400_000L, resume(state, 1_000L))
        assertEquals(0L, resume(state, 3_000L))
        assertEquals(0L, resume(state.copy(progressPct = 95.0), null))
        assertEquals(0L, resume(null, null))
    }
}
