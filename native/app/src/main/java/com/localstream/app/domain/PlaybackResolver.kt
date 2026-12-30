package com.localstream.app.domain

import com.localstream.app.data.db.entity.PlaybackStateEntity
import com.localstream.app.domain.model.VideoItem

/** Quelle vidéo lancer, et à partir d'où. Commun au lecteur intégré et aux lecteurs externes. */
object PlaybackResolver {
    private const val FINISHED_PCT = 90.0
    private const val END_MARGIN_MS = 5_000L

    fun isStreamUrl(name: String): Boolean = name.startsWith("http://") || name.startsWith("https://")

    /** [name] désigne une vidéo, une série ou une saga (épisode en cours, sinon premier non vu), ou une adresse. */
    fun resolveVideo(
        name: String,
        grouped: List<VideoItem>,
        raw: List<VideoItem>,
        watched: Set<String>,
        playbackStates: Map<String, PlaybackStateEntity>,
    ): VideoItem {
        val episodes = grouped.find { it.name == name && it.isSeriesGroup }?.episodes.orEmpty()
        return episodes.firstOrNull { it.name !in watched && (playbackStates[it.name]?.positionMs ?: 0L) > 0L }
            ?: episodes.firstOrNull { it.name !in watched }
            ?: episodes.firstOrNull()
            ?: raw.find { it.name == name }
            ?: grouped.firstNotNullOfOrNull { group -> group.episodes?.find { it.name == name } }
            ?: addressOrMissingVideo(name)
    }

    private fun addressOrMissingVideo(name: String): VideoItem {
        val isLocalUri = name.startsWith("content://") || name.startsWith("file://")
        return VideoItem(
            name = name,
            url = if (isLocalUri || isStreamUrl(name)) name else "",
            nativeUri = if (isLocalUri) name else null,
        )
    }

    /** Adresse à lire, null si la vidéo n'est plus sur l'appareil. */
    fun sourceOf(video: VideoItem): String? =
        listOfNotNull(video.url, video.path, video.nativeUri).firstOrNull { it.isNotBlank() }

    /** Position de reprise, 0 si la vidéo est finie. Une vidéo vue puis relancée reprend là où elle en est. */
    fun resumePositionMs(state: PlaybackStateEntity?, watchedAt: Long?, durationMs: Long): Long {
        if (state == null) return 0L
        val isFinished = state.progressPct >= FINISHED_PCT ||
            (durationMs > 0L && state.positionMs >= durationMs - END_MARGIN_MS)
        val isRewatching = watchedAt == null || state.lastPlayedAt > watchedAt
        return if (isFinished || !isRewatching) 0L else state.positionMs
    }
}
