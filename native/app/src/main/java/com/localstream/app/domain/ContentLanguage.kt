package com.localstream.app.domain

import java.util.Locale

/** Langue des affiches, des résumés et des sous-titres : choisie dans les Paramètres, sinon celle du téléphone. */
object ContentLanguage {

    /** Choix « langue du téléphone ». */
    const val SYSTEM = ""

    /** Langues proposées. La première de chaque langue sert pour les pays absents de la liste. */
    val OPTIONS = listOf(
        "de-DE", "en-US", "es-ES", "es-MX", "fr-FR", "fr-CA", "it-IT", "ja-JP", "ko-KR",
        "nl-NL", "pl-PL", "pt-PT", "pt-BR", "ru-RU", "tr-TR", "zh-CN", "zh-TW",
    )

    /** Langue demandée à TMDB, par exemple « fr-FR ». */
    fun resolve(choice: String, system: Locale): String {
        if (choice.isNotEmpty()) return choice
        val language = system.toLanguageTag().substringBefore('-')
        val exact = "$language-${system.country}"
        return OPTIONS.find { it == exact } ?: OPTIONS.find { it.startsWith("$language-") } ?: language
    }

    /** Langues demandées à OpenSubtitles : celle de [tag], et l'anglais en secours. */
    fun subtitleCodes(tag: String): String {
        val language = tag.substringBefore('-')
        // OpenSubtitles distingue les pays pour ces deux langues seulement.
        val code = if (language == "pt" || language == "zh") tag.lowercase(Locale.ROOT) else language
        return listOf(code, "en").distinct().sorted().joinToString(",")
    }

    /** Nom de la langue dans cette langue, par exemple « Français (France) ». */
    fun displayName(tag: String): String {
        val locale = Locale.forLanguageTag(tag)
        return locale.getDisplayName(locale).replaceFirstChar { it.uppercase(locale) }
    }
}
