package com.localstream.app.domain

import com.localstream.app.domain.model.SeriesInfo

object VideoNameParser {

    /** Identifiant des séries sans titre reconnaissable, enregistré dans l'historique et les listes. */
    const val UNKNOWN_SERIES = "Série Inconnue"
    /** Conteneurs lus par ExoPlayer. */
    val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "avi", "mov", "m4v", "ts", "mpg", "mpeg", "3gp", "flv")
    val VIDEO_EXT_REGEX = Regex("\\.(${VIDEO_EXTENSIONS.joinToString("|")})$", RegexOption.IGNORE_CASE)
    val SUBTITLE_EXT_REGEX = Regex("\\.(srt|vtt|ass|ssa)$", RegexOption.IGNORE_CASE)

    /** Suffixes entre le nom de la vidéo et l'extension : « .fr », « .fr.forced »… */
    private val SUBTITLE_SUFFIX_REGEX = Regex("(\\.[a-z][a-z_-]*)*")

    /** `S01E05` ou `1x05`, mais ni une définition (`1920x1080`) ni un codec (`5.1x264`). */
    val SEASON_EPISODE_REGEX = Regex(
        "[sS](\\d+)(\\s*)[eE](\\d+)|(?<![\\p{L}\\d])(\\d{1,2})()[xX](?!26[45])(\\d{2,3})(?![\\p{L}\\d])",
    )

    /** « Saison 1 », « S01 », « Breaking Bad - Season 2 », mais pas « Films2023 ». */
    private val SEASON_FOLDER_REGEX = Regex(
        "^(?:(.*?)[\\s._-]*(?<!\\p{L})(?:Saison|Season)[\\s._-]*|S)(\\d{1,2})(?!\\d)(?:[\\s._-].*)?$",
        RegexOption.IGNORE_CASE,
    )
    private val EXTENSION_DOT_WORD_REGEX = Regex("\\.\\w+$")
    private val SERIES_SEPARATORS_REGEX = Regex("[\\.\\-_/\\\\\\[\\]\\(\\)]")
    private val SERIES_TRAILING_DASH_SPACE_REGEX = Regex("[\\s\\-]+$")
    private val LEADING_DIGITS_REGEX = Regex("^(\\d+)")

    /**
     * Identifiant d'une vidéo : son nom de fichier, qui survit à un déplacement. Un épisode nommé
     * d'après son seul numéro (« 01 - Pilot.mkv ») y ajoute les dossiers de sa série et de sa saison.
     */
    fun videoId(fileName: String, path: String): String {
        if (SEASON_EPISODE_REGEX.containsMatchIn(fileName) || !isInSeasonFolder(path)) return fileName
        return parentFolder(path).split('/').takeLast(2).joinToString("/") + "/$fileName"
    }

    /** Nom de fichier contenu dans un identifiant de vidéo (voir [videoId]). */
    fun fileName(videoId: String): String =
        if ('/' in videoId && VIDEO_EXT_REGEX.containsMatchIn(videoId)) videoId.substringAfterLast('/') else videoId

    fun videoBaseName(fileName: String): String =
        fileName.replace(EXTENSION_DOT_WORD_REGEX, "").lowercase()

    fun parentFolder(relativePath: String): String {
        val normalized = relativePath.replace('\\', '/').trimEnd('/')
        val idx = normalized.lastIndexOf('/')
        return if (idx == -1) "" else normalized.substring(0, idx)
    }

    fun parseSeriesInfo(fileName: String, fullPath: String? = null): SeriesInfo {
        val match = SEASON_EPISODE_REGEX.find(fileName)
        if (match != null) {
            val groupValues = match.groupValues
            val sStr = if (groupValues[1].isNotEmpty()) groupValues[1] else groupValues[4]
            val eStr = if (groupValues[3].isNotEmpty()) groupValues[3] else groupValues[6]
            var seriesName = fileName.substring(0, match.range.first)
                .replace(SERIES_SEPARATORS_REGEX, " ")
                .trim()
                .replace(SERIES_TRAILING_DASH_SPACE_REGEX, "")
            if (seriesName.isEmpty()) seriesName = UNKNOWN_SERIES
            return SeriesInfo(seriesName = seriesName, season = sStr.toIntOrNull(), episode = eStr.toIntOrNull())
        }
        return parseFolderSeriesInfo(fileName, fullPath)
    }

    private fun parseFolderSeriesInfo(fileName: String, fullPath: String?): SeriesInfo {
        val folders = parentFolder(fullPath.orEmpty()).split('/').filter { it.isNotEmpty() }
        val match = folders.lastOrNull()?.let(SEASON_FOLDER_REGEX::find) ?: return SeriesInfo()
        val seriesName = match.groupValues[1].ifEmpty { folders.getOrNull(folders.size - 2) ?: UNKNOWN_SERIES }
        return SeriesInfo(
            seriesName = seriesName,
            season = match.groupValues[2].toIntOrNull(),
            episode = LEADING_DIGITS_REGEX.find(fileName)?.groupValues?.get(1)?.toIntOrNull(),
        )
    }

    /** True si le dossier de [path] est celui d'une saison. */
    fun isInSeasonFolder(path: String): Boolean =
        SEASON_FOLDER_REGEX.containsMatchIn(parentFolder(path).substringAfterLast('/'))

    /**
     * Suffixe de langue d'un sous-titre portant le même nom que la vidéo : « fr » pour
     * `Film.fr.srt`, vide pour `Film.srt`, null si le fichier ne correspond pas à la vidéo.
     */
    fun subtitleSuffix(subtitleName: String, videoName: String): String? {
        if (!SUBTITLE_EXT_REGEX.containsMatchIn(subtitleName)) return null
        val videoBase = videoBaseName(videoName)
        return videoBaseName(subtitleName)
            .takeIf { it.startsWith(videoBase) }
            ?.removePrefix(videoBase)
            ?.takeIf(SUBTITLE_SUFFIX_REGEX::matches)
            ?.removePrefix(".")
    }
}
