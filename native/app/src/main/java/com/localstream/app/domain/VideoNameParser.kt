package com.localstream.app.domain

import com.localstream.app.domain.model.SeriesInfo

object VideoNameParser {
    /** Conteneurs lus par ExoPlayer. */
    val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "avi", "mov", "m4v", "ts", "mpg", "mpeg", "3gp", "flv")
    val VIDEO_EXT_REGEX = Regex("\\.(${VIDEO_EXTENSIONS.joinToString("|")})$", RegexOption.IGNORE_CASE)
    val SUBTITLE_EXT_REGEX = Regex("\\.(srt|vtt|ass|ssa)$", RegexOption.IGNORE_CASE)

    /** Suffixes entre le nom de la vidéo et l'extension : « .fr », « .fr.forced »… */
    private val SUBTITLE_SUFFIX_REGEX = Regex("(\\.[a-z][a-z_-]*)*")

    val SEASON_EPISODE_REGEX = Regex("[sS](\\d+)(\\s*)[eE](\\d+)|(\\d+)(\\s*)x(\\d+)")
    private val SEASON_FOLDER_REGEX = Regex("Saison\\s*(\\d+)|Season\\s*(\\d+)|S(\\d+)", RegexOption.IGNORE_CASE)
    private val EXTENSION_DOT_WORD_REGEX = Regex("\\.\\w+$")
    private val SERIES_SEPARATORS_REGEX = Regex("[\\.\\-_/\\\\\\[\\]\\(\\)]")
    private val SERIES_TRAILING_DASH_SPACE_REGEX = Regex("[\\s\\-]+$")
    private val LEADING_DIGITS_REGEX = Regex("^(\\d+)")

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
            if (seriesName.isEmpty()) seriesName = "Série Inconnue"
            return SeriesInfo(seriesName = seriesName, season = sStr.toIntOrNull(), episode = eStr.toIntOrNull())
        }
        return parseFolderSeriesInfo(fileName, fullPath)
    }

    private fun parseFolderSeriesInfo(fileName: String, fullPath: String?): SeriesInfo {
        val pathParts = (fullPath ?: "").split('/').filter { it.isNotEmpty() }
        if (pathParts.size >= 2) {
            val lastFolder = pathParts[pathParts.size - 2]
            val sMatch = SEASON_FOLDER_REGEX.find(lastFolder)
            if (sMatch != null) {
                val sVal = sMatch.groupValues[1].ifEmpty {
                    sMatch.groupValues[2].ifEmpty { sMatch.groupValues[3] }
                }
                val seriesName = if (pathParts.size >= 3) pathParts[pathParts.size - 3] else "Série Inconnue"
                val epMatch = LEADING_DIGITS_REGEX.find(fileName)
                return SeriesInfo(
                    seriesName = seriesName,
                    season = sVal.toIntOrNull(),
                    episode = epMatch?.groupValues?.get(1)?.toIntOrNull()
                )
            }
        }
        return SeriesInfo()
    }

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
