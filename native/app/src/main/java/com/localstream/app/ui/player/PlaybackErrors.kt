package com.localstream.app.ui.player

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import com.localstream.app.R
import com.localstream.app.ui.UiText
import com.localstream.app.ui.uiText

/** Cause d'un échec de lecture, dite clairement. Le code technique est affiché à part. */
internal fun playbackErrorMessage(errorCode: Int): UiText = when (errorCode) {
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
    PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> PlayerViewModel.MISSING_FILE_MESSAGE
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
        uiText(R.string.error_connection)
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE ->
        uiText(R.string.error_bad_link)
    in PARSING_ERRORS -> uiText(R.string.error_damaged)
    in DECODING_ERRORS -> uiText(R.string.error_decoding)
    in AUDIO_ERRORS -> uiText(R.string.error_audio)
    else -> uiText(R.string.error_playback)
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
    val message = if (missingType == C.TRACK_TYPE_AUDIO) R.string.notice_no_sound else R.string.notice_no_image
    return PlayerNotice(
        text = uiText(message, codec?.let(UiText::Raw) ?: uiText(R.string.format_unknown)),
        offersExternalPlayer = true,
    )
}
