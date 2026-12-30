package com.localstream.app.data.repository

import com.localstream.app.data.db.dao.PlaybackStateDao
import com.localstream.app.data.db.dao.WatchedItemDao
import com.localstream.app.data.db.entity.PlaybackStateEntity
import com.localstream.app.data.db.entity.WatchedItemEntity
import com.localstream.app.domain.VideoNameParser
import com.localstream.app.domain.model.VideoItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

private const val RECENTLY_WATCHED_LIMIT = 30

/** SQLite limite le nombre de paramètres d'une requête. */
private const val MAX_QUERY_NAMES = 500

/**
 * Repository de l'état de visionnage : "vu/non vu" et progression de lecture.
 *
 * Toutes les écritures sont suspendues (coroutine-friendly).
 * Les lectures observables retournent des [Flow] pour l'UI Compose.
 */
@Suppress("TooManyFunctions")
class WatchStateRepository(
    private val watchedItemDao: WatchedItemDao,
    private val playbackStateDao: PlaybackStateDao,
    /** Regroupe des écritures : tout est enregistré ou rien, et les écrans ne sont prévenus qu'une fois. */
    private val transaction: suspend (block: suspend () -> Unit) -> Unit = { block -> block() },
) {

    // -------- Watched --------

    /** Flow des items marqués "vu". */
    val watchedItems: Flow<Map<String, Boolean>> =
        watchedItemDao.observeWatchedItems().map { list ->
            list.associate { it.name to it.watched }
        }

    val observeWatched: Flow<Set<String>> =
        watchedItemDao.observeWatchedItems().map { list ->
            list.filter { it.watched }.map { it.name }.toSet()
        }

    val observeWatchedEntities: Flow<Map<String, WatchedItemEntity>> =
        watchedItemDao.observeWatchedItems().map { list ->
            list.filter { it.watched }.associateBy { it.name }
        }

    suspend fun getWatchedMap(): Map<String, Boolean> =
        watchedItemDao.getAllWatchedItems().associate { it.name to it.watched }

    /** Date de visionnage de chaque vidéo vue. */
    suspend fun getWatchedDates(): Map<String, Long> =
        watchedItemDao.getAllWatchedItems().filter { it.watched }.associate { it.name to it.watchedAt }

    suspend fun getWatched(name: String): Boolean =
        watchedItemDao.findByName(name)?.watched ?: false

    suspend fun setWatched(videoName: String, watched: Boolean, mediaStoreId: Long? = null) {
        if (watched) {
            watchedItemDao.upsert(
                WatchedItemEntity(name = videoName, watched = true, mediaStoreId = mediaStoreId)
            )
        } else {
            watchedItemDao.deleteByName(videoName)
        }
    }

    suspend fun toggleWatched(videoName: String): Boolean {
        val current = watchedItemDao.findByName(videoName)?.watched ?: false
        val next = !current
        setWatched(videoName, next)
        return next
    }

    /** Marque une série ou une saga et tous ses épisodes comme vus / non vus. */
    suspend fun markSeriesWatched(series: VideoItem, watched: Boolean) = transaction {
        val videos = listOf(series) + series.episodes.orEmpty()
        if (watched) {
            watchedItemDao.upsertAll(
                videos.map { WatchedItemEntity(name = it.name, watched = true, mediaStoreId = it.mediaStoreId) },
            )
        } else {
            deleteWatched(videos.map { it.name })
        }
    }

    /** Inverse l'état d'un épisode ; [series] est vue quand tous ses épisodes le sont. */
    suspend fun toggleEpisodeWatched(series: VideoItem, episode: VideoItem) = transaction {
        val watchedMap = getWatchedMap()
        val isWatched = watchedMap[episode.name] != true
        setWatched(episode.name, isWatched, episode.mediaStoreId)
        val isSeriesWatched = isWatched &&
            series.episodes.orEmpty().all { it.name == episode.name || watchedMap[it.name] == true }
        setWatched(series.name, isSeriesWatched)
    }

    private suspend fun deleteWatched(names: Collection<String>) =
        names.chunked(MAX_QUERY_NAMES).forEach { watchedItemDao.deleteByNames(it) }

    // -------- Progression --------

    /**
     * Flow des progressions en cours (pct > 0), hors éléments marqués vus :
     * un épisode terminé garde une position résiduelle (générique) qui ne doit
     * ni afficher de barre ni bloquer "Continuer la lecture".
     */
    val activePlaybackStates: Flow<Map<String, Double>> =
        combine(playbackStateDao.observeActivePlaybackStates(), observeWatched) { list, watched ->
            list.filter { it.name !in watched }.associate { it.name to it.progressPct }
        }

    val observePlaybackStates: Flow<Map<String, PlaybackStateEntity>> =
        playbackStateDao.observeActivePlaybackStates().map { list ->
            list.associateBy { it.name }
        }

    /** Comme [observePlaybackStates], sans les éléments marqués vus. */
    val observeUnwatchedPlaybackStates: Flow<Map<String, PlaybackStateEntity>> =
        combine(playbackStateDao.observeActivePlaybackStates(), observeWatched) { list, watched ->
            list.filter { it.name !in watched }.associateBy { it.name }
        }

    suspend fun getProgressMap(): Map<String, Double> =
        playbackStateDao.getAll().associate { it.name to it.progressPct }

    suspend fun getPositionsMap(): Map<String, Long> =
        playbackStateDao.getAll().associate { it.name to it.positionMs }

    suspend fun getPlaybackStatesMap(): Map<String, PlaybackStateEntity> =
        playbackStateDao.getAll().associateBy { it.name }

    suspend fun getPlaybackState(name: String): PlaybackStateEntity? =
        playbackStateDao.findByName(name)

    suspend fun savePlaybackState(
        videoName: String,
        positionMs: Long,
        durationMs: Long = 0L,
        progressPercent: Int = 0,
        mediaStoreId: Long? = null,
    ) {
        if (positionMs <= 0L && progressPercent <= 0) {
            playbackStateDao.deleteByName(videoName)
            return
        }
        val calculatedPct = calculateProgressPct(positionMs, durationMs, progressPercent.toDouble())
        playbackStateDao.upsert(
            PlaybackStateEntity(
                name = videoName,
                progressPct = calculatedPct,
                positionMs = positionMs,
                lastPlayedAt = System.currentTimeMillis(),
                mediaStoreId = mediaStoreId,
            )
        )
    }

    suspend fun updateProgress(
        videoName: String,
        progressPct: Double,
        positionMs: Long,
        mediaStoreId: Long? = null,
    ) {
        if (progressPct <= 0.0 && positionMs <= 0L) {
            playbackStateDao.deleteByName(videoName)
            return
        }
        playbackStateDao.upsert(
            PlaybackStateEntity(
                name = videoName,
                progressPct = progressPct,
                positionMs = positionMs,
                lastPlayedAt = System.currentTimeMillis(),
                mediaStoreId = mediaStoreId,
            )
        )
    }

    suspend fun clearProgress(videoName: String) {
        playbackStateDao.deleteByName(videoName)
    }

    suspend fun clearProgress(names: Collection<String>) = transaction { deleteProgress(names) }

    private suspend fun deleteProgress(names: Collection<String>) =
        names.chunked(MAX_QUERY_NAMES).forEach { playbackStateDao.deleteByNames(it) }

    /**
     * L'état des épisodes « 01 - Pilot.mkv » était enregistré sous ce seul nom, commun à toutes les
     * séries. Il est recopié une fois sous leur nouvel identifiant (voir VideoNameParser.videoId).
     */
    suspend fun adoptLegacyNames(videos: List<VideoItem>) {
        val currentNames = videos.mapTo(HashSet()) { it.name }
        val episodesByLegacyName = videos
            .filter { it.name == VideoNameParser.videoId(it.fileName, it.path) && it.fileName !in currentNames }
            .groupBy({ it.fileName }, { it.name })
        if (episodesByLegacyName.isEmpty()) return

        transaction {
            for (item in watchedItemDao.getAllWatchedItems()) {
                val names = episodesByLegacyName[item.name] ?: continue
                watchedItemDao.upsertAll(names.map { item.copy(name = it) })
                watchedItemDao.deleteByName(item.name)
            }
            for (state in playbackStateDao.getAll()) {
                val names = episodesByLegacyName[state.name] ?: continue
                playbackStateDao.upsertAll(names.map { state.copy(name = it) })
                playbackStateDao.deleteByName(state.name)
            }
        }
    }

    /** Efface l'état « vu » et la progression de [names]. Le résultat permet d'annuler avec [restore]. */
    suspend fun forget(names: Set<String>): WatchStateSnapshot {
        val snapshot = WatchStateSnapshot(
            watched = watchedItemDao.getAllWatchedItems().filter { it.name in names },
            playback = playbackStateDao.getAll().filter { it.name in names },
        )
        transaction {
            deleteWatched(snapshot.watched.map { it.name })
            deleteProgress(snapshot.playback.map { it.name })
        }
        return snapshot
    }

    suspend fun restore(snapshot: WatchStateSnapshot) = transaction {
        watchedItemDao.upsertAll(snapshot.watched)
        playbackStateDao.upsertAll(snapshot.playback)
    }

    suspend fun clearHistory() = transaction {
        watchedItemDao.deleteAll()
        playbackStateDao.deleteAll()
    }

    /** Retourne les 30 derniers fichiers lus, triés par date décroissante. */
    suspend fun getRecentlyWatched(): List<String> =
        playbackStateDao.getRecentlyPlayed(RECENTLY_WATCHED_LIMIT).map { it.name }

    companion object {
        private const val PERCENT_MAX = 100.0

        fun calculateProgressPct(
            positionMs: Long,
            durationMs: Long,
            fallbackPct: Double = 0.0,
        ): Double = if (durationMs > 0L) {
            (positionMs.toDouble() / durationMs.toDouble() * PERCENT_MAX).coerceIn(0.0, PERCENT_MAX)
        } else {
            fallbackPct
        }
    }
}

data class WatchStateSnapshot(
    val watched: List<WatchedItemEntity>,
    val playback: List<PlaybackStateEntity>,
)
