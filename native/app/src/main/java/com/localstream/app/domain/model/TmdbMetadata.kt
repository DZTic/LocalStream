package com.localstream.app.domain.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Immutable
@Serializable
data class TmdbMetadata(
    val queryKey: String = "",
    val tmdbId: Long? = null,
    val title: String? = null,
    val overview: String? = null,
    val posterPath: String? = null,
    val backdropPath: String? = null,
    val genreIds: List<Int> = emptyList(),
    val releaseDate: String? = null,
    val mediaType: String? = null,
    val collectionId: Long? = null,
    val collectionName: String? = null,
    /** Choisi par l'utilisateur (« Corriger la correspondance ») : jamais remplacé par une recherche. */
    val isManual: Boolean = false,
    /** Langue des textes. Absente des données d'avant la version 1.2.8, toutes en français. */
    val language: String = "fr-FR",
) {
    fun posterUrl(): String? = posterPath?.let {
        if (it.startsWith("http")) it else "https://image.tmdb.org/t/p/w342$it"
    }

    fun backdropUrl(): String? = backdropPath?.let {
        if (it.startsWith("http")) it else "https://image.tmdb.org/t/p/w1280$it"
    }
}
