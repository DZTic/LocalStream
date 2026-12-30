package com.localstream.app.domain

import java.util.Locale
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow

object TitleCleaner {
    private val YEAR_IN_PAREN_REGEX = Regex("[\\(\\[]((?:19|20)\\d{2})[\\)\\]]")
    private val YEAR_REGEX = Regex("(?:^|[\\s\\._\\-\\(\\[])((?:19|20)\\d{2})(?=[\\s\\._\\-\\)\\]]|$)")
    private val EXTENSION_REGEX = Regex("\\.[^/.]+$")
    private val SEASON_EPISODE_CLEAN_REGEX = Regex("[sS]\\d+(\\s*)?([eE]\\d+)?|(\\d+)(\\s*)?x(\\d+).*", RegexOption.IGNORE_CASE)
    private val YEAR_SUFFIX_REGEX = Regex("(?<=\\w|\\s|\\.|\\-|_|\\()\\s*[\\(\\.\\[\\-_]?(19|20)\\d{2}.*")
    private val SEPARATORS_REGEX = Regex("[\\.\\-_]")
    private val TAGS_REGEX = Regex("1080p|720p|2160p|4k|bluray|webrip|hdtv|x264|x265|hevc|vostfr|french|truefrench", RegexOption.IGNORE_CASE)
    private val OPEN_BRACKET_END_REGEX = Regex("[\\(\\[\\{]\\s*$")
    private val TRAILING_SYMBOLS_REGEX = Regex("[\\s\\-\\.\\(\\)\\[\\]\\{\\}]+$")

    @Suppress("ReturnCount")
    fun extractYear(filename: String): Int? {
        val nameWithoutExt = VideoNameParser.fileName(filename).replace(EXTENSION_REGEX, "")
        val parenMatch = YEAR_IN_PAREN_REGEX.find(nameWithoutExt)
        if (parenMatch != null) {
            return parenMatch.groupValues[1].toIntOrNull()
        }
        val matches = YEAR_REGEX.findAll(nameWithoutExt).toList()
        return matches.lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
    }

    fun getCleanTitle(filename: String): String {
        var title = VideoNameParser.fileName(filename).replace(EXTENSION_REGEX, "")
        title = title.replace(SEASON_EPISODE_CLEAN_REGEX, "")
        title = title.replace(YEAR_SUFFIX_REGEX, "")
        title = title.replace(SEPARATORS_REGEX, " ")
        title = title.replace(TAGS_REGEX, "")
        return title.trim()
            .replace(OPEN_BRACKET_END_REGEX, "")
            .replace(TRAILING_SYMBOLS_REGEX, "")
            .trim()
    }
}

object Formatters {

    private const val UNKNOWN_DURATION = "–"
    private val TRAILING_ZEROS_REGEX = Regex("\\.?0+$")

    private val suspectPaths = listOf(
        "/dcim/", "/camera/", "/whatsapp", "/snapchat/", "/instagram/",
        "/signal/", "/viber/", "/messenger/", "/tiktok",
        "/recordings/", "/screenrecord", "/screen_record", "/voicememos/",
        "/screen record", "/facebook/", "/twitter/", "/reddit/", "/discord/", "/bereal/",
        "/snaptik", "/capcut", "/inshot", "/gopro", "/insta360", "/dji",
    )

    private val personalPatterns = listOf(
        Regex("^vid_\\d{8}_\\d{6}"),
        Regex("^\\d{8}_\\d{6}"),
        Regex("^\\d{4}-\\d{2}-\\d{2}-\\d{2}-\\d{2}-\\d{2}"),
        Regex("^(img|mov|dsc|dscn|dscf|mvc|sdc|vlc)_?\\d{4,}", RegexOption.IGNORE_CASE),
        Regex("^(c|m2u|avchd|mts|m2ts)\\d{4,}", RegexOption.IGNORE_CASE),
        Regex("^(gh|gx|gopr|gp)\\d{4,}", RegexOption.IGNORE_CASE),
        Regex("^dji_\\d{4}", RegexOption.IGNORE_CASE),
        Regex("^whatsapp.*(video|vidéo|audio)", RegexOption.IGNORE_CASE),
        Regex("^snapchat-\\d+"),
        // Horodatage ou identifiant de messagerie. « 300.mkv », « 1917.mp4 » ou « 01.mkv » sont de vrais titres.
        Regex("^\\d{5,}\\.\\w+$"),
        Regex("^\\d{4}[-_.\\s]\\d{2}[-_.\\s]\\d{2}[\\s_-]\\d{2}[.:_]\\d{2}"),
        Regex("^screen.?record", RegexOption.IGNORE_CASE),
        // Appareil photo, messageries et réseaux sociaux, une fois le fichier déplacé (Download, Movies…).
        Regex("^(vid|video|pxl|signal)[-_ ]?\\d{4}-?\\d{2}-?\\d{2}"),
        Regex("^(received|lv|inshot|fb_vid)_\\d+"),
        Regex("^(rpreplay|snaptik|ssstik|capcut)"),
    )

    /** Premières lettres possibles des motifs ci-dessus : évite les regex sur les autres noms. */
    private const val PERSONAL_PATTERN_INITIALS = "0123456789vimdscagwplrf"

    /** En dessous de cette durée, une vidéo sans indice de film ou de série est un clip personnel. */
    const val PERSONAL_CLIP_MAX_DURATION_SEC = 15 * 60L

    /** Telegram sert aussi à recevoir des films : au-delà de cette durée, la vidéo est affichée. */
    private const val TELEGRAM_FILM_MIN_DURATION_SEC = 20 * 60L

    /** Indices d'un vrai épisode ou d'une release, qui peuvent être courts. */
    private val episodeOrReleaseRegex = Regex(
        "(?<![a-z0-9])s\\d{1,2}[ ._-]*e\\d{1,3}(?!\\d)" +
            "|(?<![a-z0-9])\\d{1,2}x\\d{2,3}(?![a-z0-9])" +
            "|(?<![a-z])[eé]pisode[ ._-]*\\d{1,3}(?!\\d)" +
            "|(?<![a-z0-9])(blu-?ray|bdrip|brrip|web-?rip|web-?dl|dvdrip|hdrip|hdtv|x26[45]|vostfr|truefrench|remux)(?![a-z0-9])",
    )

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val k = 1024.0
        val sizes = arrayOf("B", "KB", "MB", "GB", "TB")
        val i = floor(ln(bytes.toDouble()) / ln(k)).toInt()
        val value = bytes / k.pow(i.toDouble())
        val formatted = String.format(Locale.US, "%.2f", value).replace(TRAILING_ZEROS_REGEX, "")
        return "$formatted ${sizes[i]}"
    }

    fun formatDuration(seconds: Long): String {
        if (seconds <= 0L) return UNKNOWN_DURATION
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    /** Qualité indiquée dans le nom de fichier, vide si aucune. */
    fun getResolution(name: String): String =
        resolutionTags.firstOrNull { (regex, _) -> regex.containsMatchIn(name) }?.second.orEmpty()

    /** Qualité réelle, d'après les dimensions de l'image. Vide si elles sont inconnues. */
    fun getResolution(width: Int, height: Int): String {
        // Un film en 2,39:1 a la largeur d'un 1080p mais seulement 800 lignes : la largeur prime.
        val longSide = maxOf(width, height)
        val shortSide = minOf(width, height)
        return when {
            shortSide <= 0 -> ""
            longSide >= 3200 || shortSide >= 1800 -> "4K"
            longSide >= 2300 || shortSide >= 1300 -> "2K"
            longSide >= 1700 || shortSide >= 950 -> "1080p"
            longSide >= 1150 || shortSide >= 650 -> "720p"
            else -> "SD"
        }
    }

    /** Mots entiers seulement : « Wednesday » ne contient pas « SD », ni « HDTV » « HD ». */
    private val resolutionTags = listOf(
        "2160p|4k|uhd" to "4K",
        "1440p" to "2K",
        "1080[pi]|fhd" to "1080p",
        "720p|hd" to "720p",
        "480p|576p|sd" to "SD",
    ).map { (tags, label) -> Regex("(?<![a-z0-9])(?:$tags)(?![a-z0-9])", RegexOption.IGNORE_CASE) to label }

    private fun mayMatchPersonalPattern(name: String): Boolean {
        if (name.isEmpty()) return false
        return name[0] in PERSONAL_PATTERN_INITIALS
    }

    /** Test bon marché (sans regex) : dossier caméra, messagerie, enregistrement d'écran… */
    fun isInPersonalFolder(path: String): Boolean {
        val p = path.lowercase().replace('\\', '/')
        return suspectPaths.any { p.contains(it) }
    }

    /** [durationSec] vaut 0 si la durée est inconnue : elle n'est alors pas prise en compte. */
    fun isPersonalVideo(name: String, path: String, durationSec: Long = 0L): Boolean {
        if (isInPersonalFolder(path)) return true

        val n = name.lowercase()
        val hasPersonalName = mayMatchPersonalPattern(n) && personalPatterns.any { it.containsMatchIn(n) }
        val minDurationSec = if (path.contains("/telegram/", ignoreCase = true)) {
            TELEGRAM_FILM_MIN_DURATION_SEC
        } else {
            PERSONAL_CLIP_MAX_DURATION_SEC
        }
        val isShort = durationSec in 1 until minDurationSec
        return hasPersonalName || (isShort && !looksLikeEpisodeOrRelease(n, path))
    }

    private fun looksLikeEpisodeOrRelease(lowercaseName: String, path: String): Boolean =
        episodeOrReleaseRegex.containsMatchIn(lowercaseName) || VideoNameParser.isInSeasonFolder(path)
}

object TmdbUrls {
    fun posterUrl(path: String?): String? = path?.let {
        if (it.startsWith("http")) it else "https://image.tmdb.org/t/p/w342$it"
    }
    fun backdropUrl(path: String?): String? = path?.let {
        if (it.startsWith("http")) it else "https://image.tmdb.org/t/p/w1280$it"
    }
    fun stillUrl(path: String?): String? = path?.let {
        if (it.startsWith("http")) it else "https://image.tmdb.org/t/p/w300$it"
    }
}
