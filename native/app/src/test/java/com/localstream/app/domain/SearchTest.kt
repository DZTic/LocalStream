package com.localstream.app.domain

import com.localstream.app.domain.model.TmdbMetadata
import com.localstream.app.domain.model.VideoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {

    private val matrix = VideoItem(name = "The.Matrix.1999.1080p.mkv", cleanTitle = "The Matrix")
    private val amelie = VideoItem(name = "Amélie.mkv", cleanTitle = "Amélie")
    private val towers = VideoItem(name = "LOTR.2.2002.mkv", cleanTitle = "LOTR 2")
    private val saga = VideoItem(
        name = "Le Seigneur des anneaux - Saga",
        seriesName = "Le Seigneur des anneaux - Saga",
        isSeriesGroup = true,
        episodes = listOf(towers),
    )
    private val library = listOf(saga, matrix, amelie)
    private val metadata = mapOf(
        towers.name to TmdbMetadata(title = "Le Seigneur des anneaux : Les Deux Tours"),
        matrix.name to TmdbMetadata(title = "Matrix"),
    )

    private fun search(query: String) = VideoUiSelectors.filterByQuery(library, query, metadata)

    @Test
    fun `titles are found whatever the separators, case and accents`() {
        assertEquals(listOf(matrix), search("The Matrix"))
        assertEquals(listOf(matrix), search("matrix 1999"))
        assertEquals(listOf(matrix), search("the.matrix"))
        assertEquals(listOf(amelie), search("amelie"))
        assertEquals(listOf(amelie), search("AMÉLIE"))
        assertTrue(search("Inception").isEmpty())
        assertTrue(search(" - ").isEmpty())
    }

    @Test
    fun `a film in a saga is found by its TMDB title`() {
        assertEquals(listOf(saga), search("deux tours"))
        assertEquals(listOf(saga), search("lotr"))
    }

    @Test
    fun `results are sorted by title`() {
        assertEquals(listOf(amelie, saga, matrix), search("a"))
    }

    @Test
    fun `joined or hyphenated words match`() {
        assertTrue(SearchMatcher("spiderman").matches("Spider-Man.2002.mkv"))
        assertTrue(SearchMatcher("coeur").matches("Le Cœur a ses raisons"))
        assertFalse(SearchMatcher("spider woman").matches("Spider-Man.2002.mkv"))
    }
}
