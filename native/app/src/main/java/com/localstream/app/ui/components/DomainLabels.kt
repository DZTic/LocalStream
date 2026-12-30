package com.localstream.app.ui.components

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.localstream.app.R
import com.localstream.app.domain.VideoNameParser
import com.localstream.app.domain.model.EpisodeLabel
import com.localstream.app.domain.model.TmdbGenre

@Composable
fun EpisodeLabel.asString(): String = when (state) {
    EpisodeLabel.State.NOT_STARTED -> code
    EpisodeLabel.State.IN_PROGRESS -> stringResource(R.string.episode_in_progress, code)
    EpisodeLabel.State.NEXT -> stringResource(R.string.episode_next, code)
    EpisodeLabel.State.WATCHED_COUNT -> stringResource(R.string.episode_count_watched, code)
}

/** Le nom interne des séries sans titre sert d'identifiant : seul son affichage est traduit. */
@Composable
fun localizedTitle(title: String): String =
    if (title == VideoNameParser.UNKNOWN_SERIES) stringResource(R.string.unknown_series) else title

@Composable
fun genreLabel(genreId: Int?): String =
    stringResource(genreId?.let(TmdbGenre::fromId)?.labelId ?: R.string.filter_all_genres)

@get:StringRes
private val TmdbGenre.labelId: Int
    get() = when (this) {
        TmdbGenre.ACTION -> R.string.genre_action
        TmdbGenre.ADVENTURE -> R.string.genre_adventure
        TmdbGenre.ANIMATION -> R.string.genre_animation
        TmdbGenre.COMEDY -> R.string.genre_comedy
        TmdbGenre.CRIME -> R.string.genre_crime
        TmdbGenre.DOCUMENTARY -> R.string.genre_documentary
        TmdbGenre.DRAMA -> R.string.genre_drama
        TmdbGenre.FAMILY -> R.string.genre_family
        TmdbGenre.FANTASY -> R.string.genre_fantasy
        TmdbGenre.HISTORY -> R.string.genre_history
        TmdbGenre.HORROR -> R.string.genre_horror
        TmdbGenre.MUSIC -> R.string.genre_music
        TmdbGenre.MYSTERY -> R.string.genre_mystery
        TmdbGenre.ROMANCE -> R.string.genre_romance
        TmdbGenre.SCIENCE_FICTION -> R.string.genre_science_fiction
        TmdbGenre.TV_MOVIE -> R.string.genre_tv_movie
        TmdbGenre.THRILLER -> R.string.genre_thriller
        TmdbGenre.WAR -> R.string.genre_war
        TmdbGenre.WESTERN -> R.string.genre_western
        TmdbGenre.ACTION_ADVENTURE -> R.string.genre_action_adventure
        TmdbGenre.KIDS -> R.string.genre_kids
        TmdbGenre.NEWS -> R.string.genre_news
        TmdbGenre.REALITY -> R.string.genre_reality
        TmdbGenre.SCI_FI_FANTASY -> R.string.genre_sci_fi_fantasy
        TmdbGenre.SOAP -> R.string.genre_soap
        TmdbGenre.TALK -> R.string.genre_talk
        TmdbGenre.WAR_POLITICS -> R.string.genre_war_politics
    }
