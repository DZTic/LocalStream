package com.localstream.app.domain.model

/** Choix manuels de l'utilisateur, prioritaires sur le filtre automatique des vidéos personnelles. */
data class VisibilityRules(
    /** Écartées par le filtre automatique, mais réaffichées par l'utilisateur. */
    val included: Set<String> = emptySet(),
    /** Masquées par l'utilisateur. */
    val hidden: Set<String> = emptySet(),
)
