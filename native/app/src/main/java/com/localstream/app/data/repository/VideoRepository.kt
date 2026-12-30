package com.localstream.app.data.repository

import com.localstream.app.data.scanner.MediaScanner
import com.localstream.app.domain.HeroSelector
import com.localstream.app.domain.VideoFilterSorter
import com.localstream.app.domain.VideoGrouper
import com.localstream.app.domain.model.FilterSortOptions
import com.localstream.app.domain.model.MovieCollection
import com.localstream.app.domain.model.VideoItem
import com.localstream.app.domain.model.VisibilityRules
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Repository principal coordinateur du scan, du regroupement et du filtrage.
 */
class VideoRepository(
    private val mediaScanner: MediaScanner,
) {
    private var rawVideos: List<VideoItem> = emptyList()
    private var groupedVideos: List<VideoItem> = emptyList()

    /** Paramètres du dernier regroupement, réutilisés quand les sous-titres sont associés. */
    private var lastCollections: Map<String, MovieCollection> = emptyMap()
    private var lastReleaseDates: Map<String, String> = emptyMap()

    @Volatile
    private var rules = VisibilityRules()

    private val _videosFlow = MutableStateFlow<List<VideoItem>>(emptyList())
    val observeVideos: Flow<List<VideoItem>> = _videosFlow.asStateFlow()

    fun scanAndLoad(
        movieCollections: Map<String, MovieCollection> = emptyMap(),
        releaseDates: Map<String, String> = emptyMap(),
        rules: VisibilityRules = VisibilityRules(),
        forceRefresh: Boolean = false,
        onInitialContent: ((List<VideoItem>, List<VideoItem>) -> Unit)? = null,
    ): List<VideoItem> {
        if (!forceRefresh && groupedVideos.isNotEmpty()) {
            // Catalogue chargé par le lecteur seul, sans les choix de l'utilisateur : on les applique.
            return if (rules == this.rules) groupedVideos else regroup(lastCollections, lastReleaseDates, rules)
        }
        this.rules = rules
        if (forceRefresh) {
            mediaScanner.clearSubtitleCache()
        }
        // Keep the committed catalogue intact until the scan succeeds. Only the
        // first visible batch is previewed, avoiding repeated grouping of all pages.
        var previewPublished = groupedVideos.isNotEmpty() || onInitialContent == null
        val scanned = mediaScanner.scanVideoFiles { batch ->
            if (!previewPublished) {
                val preview = VideoGrouper.groupVideos(batch.withoutHidden(), movieCollections, releaseDates, rules.included)
                if (preview.isNotEmpty()) {
                    previewPublished = true
                    onInitialContent?.invoke(preview, batch)
                }
            }
        }
        val grouped = mediaScanner.scanAndGroup(
            whitelistedVideos = rules.included,
            movieCollections = movieCollections,
            releaseDates = releaseDates,
            rawVideos = scanned.withoutHidden(),
        )
        rawVideos = scanned
        groupedVideos = grouped
        rememberGrouping(movieCollections, releaseDates)
        _videosFlow.value = groupedVideos
        return groupedVideos
    }

    /** True si des vidéos ont été ajoutées, supprimées ou déplacées depuis le dernier scan. */
    fun hasLibraryChanged(): Boolean {
        val current = mediaScanner.listVideoSizes() ?: return false
        return current != rawVideos.associate { it.path to it.size }
    }

    /**
     * Associe les sous-titres locaux au catalogue déjà publié. La requête MediaStore.Files
     * coûte ~40 ms : elle est faite après la publication, hors du chemin critique du démarrage.
     * Retourne le catalogue regroupé mis à jour, ou null si aucun sous-titre n'a été associé.
     */
    @Synchronized
    fun attachSubtitles(): List<VideoItem>? {
        val scanned = rawVideos
        val matched = mediaScanner.matchSubtitles(scanned)
        if (matched == scanned) return null
        rawVideos = matched
        groupedVideos = VideoGrouper.groupVideos(
            videos = matched.withoutHidden(),
            movieCollections = lastCollections,
            releaseDates = lastReleaseDates,
            whitelistedVideos = rules.included,
        )
        _videosFlow.value = groupedVideos
        return groupedVideos
    }

    private fun rememberGrouping(
        movieCollections: Map<String, MovieCollection>,
        releaseDates: Map<String, String>,
    ) {
        lastCollections = movieCollections
        lastReleaseDates = releaseDates
    }

    private fun List<VideoItem>.withoutHidden(): List<VideoItem> =
        if (rules.hidden.isEmpty()) this else filterNot { it.name in rules.hidden }

    fun isHiddenByUser(name: String): Boolean = name in rules.hidden

    fun getGroupedVideos(): List<VideoItem> = groupedVideos
    fun getRawVideos(): List<VideoItem> = rawVideos

    fun refreshVideos() {
        _videosFlow.value = groupedVideos
    }

    @Synchronized
    fun regroup(
        movieCollections: Map<String, MovieCollection> = emptyMap(),
        releaseDates: Map<String, String> = emptyMap(),
        rules: VisibilityRules = VisibilityRules(),
    ): List<VideoItem> {
        this.rules = rules
        groupedVideos = VideoGrouper.groupVideos(
            videos = rawVideos.withoutHidden(),
            movieCollections = movieCollections,
            releaseDates = releaseDates,
            whitelistedVideos = rules.included,
        )
        rememberGrouping(movieCollections, releaseDates)
        _videosFlow.value = groupedVideos
        return groupedVideos
    }

    fun getFilteredAndSortedVideos(
        opts: FilterSortOptions,
        watchedMap: Map<String, Boolean> = emptyMap(),
    ): List<VideoItem> {
        val optsWithWatched = opts.copy(watchedVideos = watchedMap)
        return VideoFilterSorter.filterAndSortVideos(groupedVideos, optsWithWatched)
    }

    fun getHeroCandidates(
        watchedMap: Map<String, Boolean> = emptyMap(),
        progressMap: Map<String, Double> = emptyMap(),
    ): List<VideoItem> = HeroSelector.getHeroCandidates(groupedVideos, watchedMap, progressMap)
}
