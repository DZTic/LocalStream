package com.localstream.app.data

/** Problèmes de TMDB et d'OpenSubtitles que l'utilisateur peut corriger. Leur texte est dans l'interface. */
enum class ServiceError {
    TMDB_KEY_MISSING,
    TMDB_KEY_INVALID,
    SUBTITLES_KEY_MISSING,
    SUBTITLES_CREDENTIALS_MISSING,
    SUBTITLES_CREDENTIALS_INVALID,
    SUBTITLES_LOGIN_REFUSED,
    SUBTITLES_SESSION_EXPIRED,
    SUBTITLES_FILE_UNAVAILABLE,
}

open class ServiceException(val error: ServiceError) : IllegalStateException(error.name)
