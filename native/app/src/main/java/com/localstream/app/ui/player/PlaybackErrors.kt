package com.localstream.app.ui.player

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks

/** Cause d'un échec de lecture, dite clairement. Le code technique est affiché à part. */
internal fun playbackErrorMessage(errorCode: Int): String = when (errorCode) {
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
    PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> PlayerViewModel.MISSING_FILE_MESSAGE
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
        "Connexion impossible. Vérifiez votre réseau et l'adresse de la vidéo."
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE ->
        "Ce lien n'est pas accessible ou ne mène pas à une vidéo."
    in PARSING_ERRORS -> "Le fichier est endommagé, ou son format n'est pas pris en charge."
    in DECODING_ERRORS -> "Cet appareil ne sait pas décoder cette vidéo. Un lecteur externe y arrivera peut-être."
    in AUDIO_ERRORS -> "Le son de cette vidéo n'a pas pu être lu."
    else -> "La lecture a échoué."
}

private val PARSING_ERRORS = 3000..3999
private val DECODING_ERRORS = 4000..4999
private val AUDIO_ERRORS = 5000..5999

/** Prévient si le son ou l'image manque faute de décodeur : ExoPlayer lit alors le reste sans erreur. */
internal fun unsupportedTrackNotice(tracks: Tracks): PlayerNotice? {
    val isAudioMissing = tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)
    val isVideoMissing = tracks.containsType(C.TRACK_TYPE_VIDEO) && !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO)
    val missingType = when {
        isVideoMissing -> C.TRACK_TYPE_VIDEO
        isAudioMissing -> C.TRACK_TYPE_AUDIO
        else -> return null
    }
    val codec = tracks.groups.first { it.type == missingType }.getTrackFormat(0).sampleMimeType
        ?.substringAfterLast('/')?.removePrefix("vnd.")?.uppercase()
    val subject = if (missingType == C.TRACK_TYPE_AUDIO) "Le son" else "L'image"
    val format = codec?.let { " (format $it)" }.orEmpty()
    return PlayerNotice(
        text = "$subject de cette vidéo$format ne peut pas être décodé par cet appareil.",
        offersExternalPlayer = true,
    )
}
