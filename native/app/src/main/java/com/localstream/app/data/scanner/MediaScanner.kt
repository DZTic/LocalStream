package com.localstream.app.data.scanner

import com.localstream.app.domain.model.MovieCollection
import com.localstream.app.domain.model.SubtitleEntry
import com.localstream.app.domain.model.VideoItem

/**
 * Interface d'abstraction pour le scan de fichiers multim\u00e9dias locaux (vid\u00e9os + sous-titres).
 */
interface MediaScanner {
    fun scanVideoFiles(): List<VideoItem>

    /** Emits immutable batches on the calling thread as files become available. */
    fun scanVideoFiles(onBatchScanned: (List<VideoItem>) -> Unit): List<VideoItem> =
        scanVideoFiles().also { if (it.isNotEmpty()) onBatchScanned(it) }

    /**
     * Taille des fichiers vidéo par chemin, bien moins coûteux qu'un scan : sert à savoir s'il
     * faut en relancer un. Null si l'information n'est pas disponible.
     */
    fun listVideoSizes(): Map<String, Long>? = null

    /** Sous-titres placés à côté de [video] et portant son nom, toutes langues confondues. */
    fun findSubtitles(video: VideoItem): List<SubtitleEntry> = emptyList()

    fun scanAndGroup(
        whitelistedVideos: Set<String> = emptySet(),
        movieCollections: Map<String, MovieCollection> = emptyMap(),
        releaseDates: Map<String, String> = emptyMap(),
        rawVideos: List<VideoItem>? = null,
    ): List<VideoItem>
}
