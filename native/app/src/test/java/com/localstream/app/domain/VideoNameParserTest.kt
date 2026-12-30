package com.localstream.app.domain

import com.localstream.app.domain.model.SeriesInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoNameParserTest {

    @Test
    fun parseSeriesInfo_detectsSxxExx() {
        assertEquals(
            SeriesInfo(seriesName = "Breaking Bad", season = 1, episode = 5),
            VideoNameParser.parseSeriesInfo("Breaking.Bad.S01E05.1080p.mkv")
        )
    }

    @Test
    fun parseSeriesInfo_detectsNxM() {
        assertEquals(
            SeriesInfo(seriesName = "The Office", season = 3, episode = 12),
            VideoNameParser.parseSeriesInfo("The Office 3x12.mp4")
        )
    }

    @Test
    fun parseSeriesInfo_cleansNameSeparators() {
        val info = VideoNameParser.parseSeriesInfo("[Team]_Dark-S02E01.mkv")
        assertEquals("Team  Dark", info.seriesName)
        assertEquals(2, info.season)
        assertEquals(1, info.episode)
    }

    @Test
    fun parseSeriesInfo_fallsBackToUnknownSeriesIfNameEmpty() {
        assertEquals("Série Inconnue", VideoNameParser.parseSeriesInfo("S01E01.mkv").seriesName)
    }

    @Test
    fun parseSeriesInfo_detectsSeriesFromFolderStructure() {
        assertEquals(
            SeriesInfo(seriesName = "Dark", season = 2, episode = 1),
            VideoNameParser.parseSeriesInfo("01.mp4", "Series/Dark/Saison 2/01.mp4")
        )
        assertEquals(
            SeriesInfo(seriesName = "Lost", season = 1, episode = null),
            VideoNameParser.parseSeriesInfo("pilot.mp4", "Shows/Lost/Season 1/pilot.mp4")
        )
    }

    @Test
    fun parseSeriesInfo_ignoresDefinitionsCodecsAndYearFolders() {
        listOf(
            "Movie 1920x1080.mkv", "Movie 2021 1080p WEB DD5 1 x264.mkv", "Movie.DD5.1x265.mkv", "Movie 3840x2160.mkv",
        ).forEach { assertEquals(it, SeriesInfo(), VideoNameParser.parseSeriesInfo(it, "Download/$it")) }
        listOf("Films2023", "PS5", "S2023", "Demi-saison", "Saisons").forEach {
            assertEquals(it, SeriesInfo(), VideoNameParser.parseSeriesInfo("Inception.mkv", "Download/$it/Inception.mkv"))
        }
    }

    @Test
    fun parseSeriesInfo_acceptsUsualSeasonFolders() {
        mapOf(
            "Dark/Saison 1" to 1, "Dark/S02" to 2, "Dark/season_03" to 3, "Dark/Saison 4 VOSTFR" to 4,
            "Series/Dark - Saison 5" to 5,
        ).forEach { (folder, season) ->
            assertEquals(
                folder,
                SeriesInfo(seriesName = "Dark", season = season, episode = 1),
                VideoNameParser.parseSeriesInfo("01 - Pilot.mkv", "Movies/$folder/01 - Pilot.mkv"),
            )
        }
    }

    @Test
    fun parseSeriesInfo_returnsEmptyForSimpleMovie() {
        assertEquals(SeriesInfo(), VideoNameParser.parseSeriesInfo("Inception.2010.1080p.mkv", "Movies/Inception.2010.1080p.mkv"))
    }

    @Test
    fun baseNameFunctions_stripExtensionsAndLanguageSuffixes() {
        assertEquals("film.test", VideoNameParser.videoBaseName("Film.Test.MKV"))
    }

    @Test
    fun parentFolder_extractsParent() {
        assertEquals("Movies/Sub", VideoNameParser.parentFolder("Movies/Sub/film.mp4"))
        assertEquals("", VideoNameParser.parentFolder("film.mp4"))
        assertEquals("Movies", VideoNameParser.parentFolder("Movies\\film.mp4"))
    }

    @Test
    fun subtitleSuffix_readsLanguage() {
        assertEquals("", VideoNameParser.subtitleSuffix("Film.srt", "Film.mkv"))
        assertEquals("fr", VideoNameParser.subtitleSuffix("FILM.FR.srt", "Film.mkv"))
        assertEquals("fr.forced", VideoNameParser.subtitleSuffix("Film.fr.forced.ass", "Film.mkv"))
        assertNull(VideoNameParser.subtitleSuffix("Film.2.srt", "Film.mkv"))
        assertNull(VideoNameParser.subtitleSuffix("Autre.srt", "Film.mkv"))
        assertNull(VideoNameParser.subtitleSuffix("Film.txt", "Film.mkv"))
    }

    @Test
    fun regexes_matchSupportedExtensions() {
        for (f in listOf("a.mp4", "b.MKV", "c.webm", "d.avi", "e.mov", "f.ts", "g.M4V", "h.mpg", "i.3gp")) {
            assertTrue(VideoNameParser.VIDEO_EXT_REGEX.containsMatchIn(f))
        }
        assertFalse(VideoNameParser.VIDEO_EXT_REGEX.containsMatchIn("a.txt"))

        for (f in listOf("a.srt", "b.VTT", "c.ass", "d.ssa")) {
            assertTrue(VideoNameParser.SUBTITLE_EXT_REGEX.containsMatchIn(f))
        }
        assertFalse(VideoNameParser.SUBTITLE_EXT_REGEX.containsMatchIn("a.sub"))
    }
}

