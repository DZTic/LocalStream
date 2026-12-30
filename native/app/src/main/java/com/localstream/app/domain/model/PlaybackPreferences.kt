package com.localstream.app.domain.model

import kotlinx.serialization.Serializable

/** Choix faits dans le lecteur et conservés d'une lecture à l'autre. */
@Serializable
data class PlaybackPreferences(
    /** Dernier choix par série ; [GENERAL] pour les films et les séries sans choix propre. */
    val trackChoices: Map<String, TrackChoice> = emptyMap(),
    /** Sous-titre ajouté par l'utilisateur, par vidéo. */
    val attachedSubtitles: Map<String, AttachedSubtitle> = emptyMap(),
    val subtitleScale: Float = 1f,
) {
    fun choiceFor(video: VideoItem): TrackChoice =
        trackChoices[choiceKey(video)] ?: trackChoices[GENERAL] ?: TrackChoice()

    fun withChoice(video: VideoItem, change: (TrackChoice) -> TrackChoice): PlaybackPreferences =
        copy(trackChoices = trackChoices + (choiceKey(video) to change(choiceFor(video))))

    private fun choiceKey(video: VideoItem): String = video.seriesName ?: GENERAL

    private companion object {
        const val GENERAL = "*"
    }
}

/** Langues choisies, null tant que l'utilisateur n'a rien choisi. */
@Serializable
data class TrackChoice(
    val audioLanguage: String? = null,
    val subtitleLanguage: String? = null,
) {
    companion object {
        const val SUBTITLES_OFF = "off"

        /** Sous-titres refusés alors qu'une piste forcée était affichée : ne plus l'afficher non plus. */
        const val SUBTITLES_NEVER = "never"

        /** Sous-titres voulus, dans une langue que le fichier n'indique pas. */
        const val UNKNOWN_LANGUAGE = "und"
    }
}

@Serializable
data class AttachedSubtitle(
    val label: String,
    val uri: String,
    val language: String? = null,
    /** False si l'utilisateur a ensuite choisi une autre piste : il reste proposé, sans être affiché. */
    val isActive: Boolean = true,
)
