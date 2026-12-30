package com.localstream.app.ui.player

import com.localstream.app.domain.model.TrackChoice

/** Piste audio dans la langue choisie, sinon celle retenue par ExoPlayer. */
internal fun preferredAudioTrack(tracks: List<AudioTrackUiState>, choice: TrackChoice): AudioTrackUiState? =
    tracks.firstOrNull { it.isSupported && it.language != null && it.language == choice.audioLanguage }
        ?: tracks.firstOrNull { it.isSelected }

/**
 * Sous-titres à afficher au démarrage : ceux de la langue choisie, sinon la piste forcée qui
 * accompagne la langue audio. Null si aucun ne convient.
 */
internal fun preferredSubtitleTrack(
    tracks: List<SubtitleTrackUiState>,
    choice: TrackChoice,
    audioLanguage: String?,
): SubtitleTrackUiState? {
    if (choice.subtitleLanguage == TrackChoice.SUBTITLES_NEVER) return null
    val complete = tracks.filterNot { it.isForced }
    val chosen = when (choice.subtitleLanguage) {
        null, TrackChoice.SUBTITLES_OFF -> null
        TrackChoice.UNKNOWN_LANGUAGE -> complete.firstOrNull()
        else -> complete.firstOrNull { it.language == choice.subtitleLanguage }
    }
    return chosen ?: tracks.firstOrNull {
        it.isForced && (it.language == null || audioLanguage == null || it.language == audioLanguage)
    }
}

internal fun areSubtitlesRefused(choice: TrackChoice): Boolean =
    choice.subtitleLanguage == TrackChoice.SUBTITLES_OFF || choice.subtitleLanguage == TrackChoice.SUBTITLES_NEVER
