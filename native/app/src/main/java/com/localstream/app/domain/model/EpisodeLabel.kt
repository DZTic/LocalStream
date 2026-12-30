package com.localstream.app.domain.model

/** Épisode à lire dans une série, ou avancement dans une saga ; mis en phrase par l'interface. */
data class EpisodeLabel(val state: State, val code: String) {

    enum class State { NOT_STARTED, IN_PROGRESS, NEXT, WATCHED_COUNT }
}
