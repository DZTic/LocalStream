package com.localstream.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormattersTest {

    @Test
    fun getCleanTitle_removesExtensionYearQualityAndSeriesMarkers() {
        assertEquals("Inception", TitleCleaner.getCleanTitle("Inception.2010.1080p.BluRay.x264.mkv"))
        assertEquals("Breaking Bad", TitleCleaner.getCleanTitle("Breaking.Bad.S01E01.720p.mkv"))
        assertEquals("The Office", TitleCleaner.getCleanTitle("The Office 1x05.mp4"))
        assertEquals("Running Man", TitleCleaner.getCleanTitle("Running Man (2025).mp4"))
    }

    @Test
    fun extractYear_correctlyExtractsYearFromFilename() {
        assertEquals(2025, TitleCleaner.extractYear("Running Man (2025).mp4"))
        assertEquals(2010, TitleCleaner.extractYear("Inception.2010.1080p.mkv"))
        assertEquals(1999, TitleCleaner.extractYear("Fight.Club.1999.mp4"))
        assertNull(TitleCleaner.extractYear("Breaking.Bad.S01E01.mp4"))
    }

    @Test
    fun isInPersonalFolder_checksOnlyThePath() {
        assertTrue(Formatters.isInPersonalFolder("/storage/emulated/0/DCIM/Camera/clip.mp4"))
        assertTrue(
            Formatters.isInPersonalFolder(
                "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-1.mp4",
            ),
        )
        // Nom typique de caméra mais dossier de films : seul isPersonalVideo le détecte.
        assertFalse(Formatters.isInPersonalFolder("/storage/emulated/0/Movies/VID_20240315_143022.mp4"))
        assertFalse(Formatters.isInPersonalFolder("/storage/emulated/0/Download/Show/Saison 1/Show.S01E01.mkv"))
    }

    @Test
    fun isPersonalVideo_detectsCameraAndAppMedia() {
        assertTrue(Formatters.isPersonalVideo("VID_20240315_143022.mp4", "/Movies/VID_20240315_143022.mp4"))
        assertTrue(Formatters.isPersonalVideo("clip.mp4", "/storage/emulated/0/DCIM/Camera/clip.mp4"))
        assertTrue(Formatters.isPersonalVideo("movie.mp4", "/WhatsApp/Media/movie.mp4"))
        assertFalse(Formatters.isPersonalVideo("Inception.2010.1080p.mkv", "/Movies/Inception.2010.1080p.mkv"))
        assertFalse(Formatters.isPersonalVideo("The.Matrix.1999.mkv", "/storage/emulated/0/Movies/The.Matrix.1999.mkv"))
        assertFalse(Formatters.isPersonalVideo("Fight.Club.1999.mkv", "/storage/emulated/0/Movies/Fight.Club.1999.mkv"))
    }

    @Test
    fun isPersonalVideo_hidesShortClipsWhateverTheirNameOrFolder() {
        assertTrue(Formatters.isPersonalVideo("Anniversaire de Léa.mp4", "/storage/emulated/0/Movies/Anniversaire de Léa.mp4", 95L))
        assertTrue(Formatters.isPersonalVideo("Vacances 2023.mp4", "/storage/emulated/0/Download/Vacances 2023.mp4", 14 * 60L))
        assertTrue(Formatters.isPersonalVideo("clip 1920x1080.mp4", "/storage/emulated/0/Download/clip 1920x1080.mp4", 60L))
        assertTrue(Formatters.isPersonalVideo("clip.mp4", "/storage/emulated/0/Backup/Galaxy S23/clip.mp4", 60L))
        // Durée d'un film, ou durée inconnue : pas d'exclusion.
        assertFalse(Formatters.isPersonalVideo("Inception.mkv", "/storage/emulated/0/Download/Inception.mkv", 8880L))
        assertFalse(Formatters.isPersonalVideo("Inception.mkv", "/storage/emulated/0/Download/Inception.mkv", 0L))
        assertFalse(Formatters.isPersonalVideo("Film.mkv", "/storage/emulated/0/Movies/Film.mkv", 15 * 60L))
    }

    @Test
    fun isPersonalVideo_keepsShortEpisodesAndReleases() {
        listOf(
            "Bluey.S01E03.mkv" to "/storage/emulated/0/Movies/Bluey.S01E03.mkv",
            "Pingu 1x04.mp4" to "/storage/emulated/0/Movies/Pingu 1x04.mp4",
            "Kaamelott épisode 12.mp4" to "/storage/emulated/0/Movies/Kaamelott épisode 12.mp4",
            "Pilote.mkv" to "/storage/emulated/0/Series/Kaamelott/Saison 1/Pilote.mkv",
            "Pilote.mkv" to "/storage/emulated/0/Series/Kaamelott/S01/Pilote.mkv",
            "Court.Metrage.2019.WEB-DL.x264.mkv" to "/storage/emulated/0/Download/Court.Metrage.2019.WEB-DL.x264.mkv",
        ).forEach { (name, path) -> assertFalse(path, Formatters.isPersonalVideo(name, path, 300L)) }
    }

    @Test
    fun isPersonalVideo_keepsNumericTitlesAndTelegramFilms() {
        val root = "/storage/emulated/0"
        assertFalse(Formatters.isPersonalVideo("01.mkv", "$root/Series/Breaking Bad/Saison 1/01.mkv", 600L))
        listOf("300.mkv", "1917.mp4", "2012.mkv").forEach {
            assertFalse(it, Formatters.isPersonalVideo(it, "$root/Movies/$it", 7000L))
            assertFalse(it, Formatters.isPersonalVideo(it, "$root/Movies/$it"))
            assertTrue(it, Formatters.isPersonalVideo(it, "$root/Movies/$it", 60L))
        }
        assertTrue(Formatters.isPersonalVideo("1699999999999.mp4", "$root/Download/1699999999999.mp4", 3600L))

        assertFalse(Formatters.isPersonalVideo("Film.mkv", "$root/Download/Telegram/Film.mkv", 7000L))
        assertFalse(Formatters.isPersonalVideo("Dark.S01E01.mkv", "$root/Download/Telegram/Dark.S01E01.mkv", 600L))
        assertTrue(Formatters.isPersonalVideo("clip.mp4", "$root/Telegram/Telegram Video/clip.mp4", 16 * 60L))
        assertTrue(Formatters.isPersonalVideo("VID_20240315_143022.mp4", "$root/Telegram/VID_20240315_143022.mp4", 7000L))
    }

    @Test
    fun isPersonalVideo_detectsPhoneFilesMovedOutOfTheirFolder() {
        listOf(
            "VID-20240101-WA0001.mp4", "PXL_20240101_120000000.mp4", "video_2024-01-01_12-00-00.mp4",
            "received_1234567890.mp4", "lv_0_20240101120000.mp4", "RPReplay_Final1700000000.mp4",
            "signal-2024-01-01-120000.mp4", "snaptik_7300000000.mp4",
        ).forEach { assertTrue(it, Formatters.isPersonalVideo(it, "/storage/emulated/0/Download/$it", 3600L)) }
        assertTrue(Formatters.isPersonalVideo("a.mp4", "/storage/emulated/0/WhatsApp Business/Media/a.mp4", 3600L))
        assertTrue(Formatters.isPersonalVideo("a.mp4", "/storage/emulated/0/Movies/CapCut/a.mp4", 3600L))
    }

    @Test
    fun getResolution_matchesWholeWordsOnly() {
        listOf("Wednesday.S01E01.mkv", "Doomsday.2008.mkv", "Show.HDTV.mkv", "Thursday.mkv").forEach {
            assertEquals(it, "", Formatters.getResolution(it))
        }
        assertEquals("SD", Formatters.getResolution("Film.SD.mkv"))
        assertEquals("720p", Formatters.getResolution("Film [HD].mkv"))
        assertEquals("4K", Formatters.getResolution("Film_4K_HDR.mkv"))
    }

    @Test
    fun getResolution_usesImageSize() {
        assertEquals("4K", Formatters.getResolution(3840, 1600))
        assertEquals("1080p", Formatters.getResolution(1920, 800))
        assertEquals("1080p", Formatters.getResolution(1080, 1920))
        assertEquals("720p", Formatters.getResolution(1280, 534))
        assertEquals("SD", Formatters.getResolution(720, 576))
        assertEquals("", Formatters.getResolution(0, 0))
    }

    @Test
    fun getResolution_recognizesFormats() {
        assertEquals("4K", Formatters.getResolution("Film.2160p.mkv"))
        assertEquals("1080p", Formatters.getResolution("Film.1080p.mkv"))
        assertEquals("720p", Formatters.getResolution("Film.720p.mkv"))
        assertEquals("", Formatters.getResolution("Film.mkv"))
    }

    @Test
    fun formatSize_formatsBytes() {
        assertEquals("0 B", Formatters.formatSize(0L))
        assertEquals("1 KB", Formatters.formatSize(1024L))
        assertEquals("1 GB", Formatters.formatSize(1024L * 1024L * 1024L))
    }

    @Test
    fun formatDuration_formatsHoursAndMinutes() {
        assertEquals("Inconnue", Formatters.formatDuration(0L))
        assertEquals("1m", Formatters.formatDuration(90L))
        assertEquals("1h 1m", Formatters.formatDuration(3660L))
    }

    @Test
    fun tmdbUrls_buildsCorrectImageUrls() {
        assertEquals("https://image.tmdb.org/t/p/w342/abc.jpg", TmdbUrls.posterUrl("/abc.jpg"))
        assertEquals("https://image.tmdb.org/t/p/w1280/abc.jpg", TmdbUrls.backdropUrl("/abc.jpg"))
        assertEquals("https://image.tmdb.org/t/p/w300/abc.jpg", TmdbUrls.stillUrl("/abc.jpg"))
        assertNull(TmdbUrls.posterUrl(null))
    }
}
