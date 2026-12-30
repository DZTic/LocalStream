package com.localstream.app.domain

import java.text.Normalizer

/**
 * Comparaison d'une recherche avec un titre ou un nom de fichier, sans tenir compte de la casse,
 * des accents ni des séparateurs : « The Matrix » trouve `The.Matrix.1999.1080p.mkv`.
 */
class SearchMatcher(query: String) {

    private val words = normalize(query).split(' ').filter { it.isNotEmpty() }
    private val compactQuery = words.joinToString("")

    val isBlank: Boolean get() = words.isEmpty()

    fun matches(text: String): Boolean {
        val normalized = normalize(text)
        return words.all { it in normalized } || compactQuery in normalized.replace(" ", "")
    }

    companion object {
        private val DIACRITICS_REGEX = Regex("\\p{Mn}+")
        private val SEPARATORS_REGEX = Regex("[^\\p{L}\\p{N}]+")

        fun normalize(text: String): String {
            val lower = text.lowercase().replace("œ", "oe").replace("æ", "ae")
            val unaccented = if (lower.all { it.code < ASCII_LIMIT }) {
                lower
            } else {
                Normalizer.normalize(lower, Normalizer.Form.NFD).replace(DIACRITICS_REGEX, "")
            }
            return unaccented.replace(SEPARATORS_REGEX, " ").trim()
        }

        private const val ASCII_LIMIT = 128
    }
}
