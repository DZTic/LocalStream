package com.localstream.app.ui

import androidx.annotation.StringRes
import com.localstream.app.R
import com.localstream.app.data.ServiceError
import com.localstream.app.data.ServiceException
import java.io.IOException
import retrofit2.HttpException

/** Explique un échec de TMDB ou d'OpenSubtitles ; [fallback] pour les causes inconnues. */
internal fun Throwable?.toUiText(@StringRes fallback: Int): UiText = when (this) {
    is ServiceException -> uiText(error.messageId)
    is HttpException -> uiText(R.string.error_http, code())
    is IOException -> uiText(R.string.error_network)
    else -> uiText(fallback)
}

@get:StringRes
private val ServiceError.messageId: Int
    get() = when (this) {
        ServiceError.TMDB_KEY_MISSING -> R.string.error_tmdb_key_missing
        ServiceError.TMDB_KEY_INVALID -> R.string.settings_tmdb_key_invalid
        ServiceError.SUBTITLES_KEY_MISSING -> R.string.error_subtitles_key_missing
        ServiceError.SUBTITLES_CREDENTIALS_MISSING -> R.string.error_subtitles_credentials_missing
        ServiceError.SUBTITLES_CREDENTIALS_INVALID -> R.string.error_subtitles_credentials_invalid
        ServiceError.SUBTITLES_LOGIN_REFUSED -> R.string.error_subtitles_login_refused
        ServiceError.SUBTITLES_SESSION_EXPIRED -> R.string.error_subtitles_session
        ServiceError.SUBTITLES_FILE_UNAVAILABLE -> R.string.error_subtitles_unavailable
    }
